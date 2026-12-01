package io.github.alalkipgen.autoflow.ai.files

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.config.WatchModels
import io.github.alalkipgen.autoflow.core.io.FileSystem
import kotlinx.coroutines.delay
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * What [FileUploader] keeps in its state file between runs, saved after every chunk: the open upload ([sessionUrl],
 * [sentBytes]) or the uploaded [file]. It belongs to one source ([sourceKey], [sizeBytes], [mime]); another source
 * ignores it.
 */
@Serializable
data class UploadState(
    val sourceKey: String,
    val sizeBytes: Long,
    val mime: String,
    val sessionUrl: String? = null,
    val sentBytes: Long = 0,
    val file: RemoteFile? = null,
)

/**
 * Puts a local file (Watch Mode's proxy) on the AI service and keeps it usable (P13-2, D-172): a resumable upload in
 * [WatchModels.chunkBytes] chunks read one at a time ([FileSystem.readRange]), the state saved after each, so an
 * upload cut off by a lost connection or a killed app goes on from the last chunk the service has; then waits until
 * the file is ACTIVE. A file near its expiry ([WatchModels.expiryMarginMinutes] before Gemini's 48 h) or gone from the
 * service is uploaded again. [release] deletes it after the run.
 */
class FileUploader(
    private val store: FileStore,
    private val fs: FileSystem,
    settings: WatchModels = WatchModels(),
    private val now: () -> Long = { kotlin.time.Clock.System.now().toEpochMilliseconds() },
) {
    private val settings = settings.safe()

    /**
     * The ACTIVE remote copy of [path] ([mime], identity [sourceKey]): the one [statePath] names when it is still
     * there and not near its expiry, else uploaded now (resumed when [statePath] holds an open upload of the same
     * source). [onProgress] gets 0…1 as chunks are sent.
     */
    suspend fun ensure(path: String, sourceKey: String, mime: String, statePath: String, onProgress: (Double) -> Unit = {}): AiResult<RemoteFile> {
        val size = fs.size(path)
        val blank = UploadState(sourceKey, size, mime)
        var state = load(statePath)?.takeIf { it.sourceKey == sourceKey && it.sizeBytes == size && it.mime == mime } ?: blank
        val old = state.file
        if (old != null) {
            if (usable(old)) {
                when (val r = store.get(old.name)) {
                    is AiResult.Ok -> r.value?.takeIf { it.state != FileState.FAILED && usable(it) }?.let { return waitActive(it, state, statePath) }
                    else -> return r.notOk()
                }
            }
            state = blank
            save(statePath, state)
        }
        return when (val r = upload(path, state, statePath, onProgress)) {
            is AiResult.Ok -> waitActive(r.value, blank, statePath)
            else -> r
        }
    }

    /** Deletes the remote copy [statePath] names (after the run) and forgets it; nothing named = nothing to do. */
    suspend fun release(statePath: String): AiResult<Unit> {
        val state = load(statePath) ?: return AiResult.Ok(Unit)
        val file = state.file ?: return AiResult.Ok(Unit)
        val r = store.delete(file.name)
        if (r is AiResult.Ok) save(statePath, state.copy(sessionUrl = null, sentBytes = 0, file = null))
        return r
    }

    private suspend fun upload(path: String, start: UploadState, statePath: String, onProgress: (Double) -> Unit): AiResult<RemoteFile> {
        var state = start
        var offset = 0L
        var url = state.sessionUrl
        if (url != null) when (val q = store.query(url)) {
            is AiResult.Ok -> when (val st = q.value) {
                is UploadStatus.Open -> offset = st.receivedBytes.coerceIn(0, state.sizeBytes)
                is UploadStatus.Done -> return AiResult.Ok(st.file)
                UploadStatus.Gone -> url = null
            }
            else -> return q.notOk()
        }
        if (url == null) {
            url = when (val s = store.start(state.sizeBytes, state.mime, path.substringAfterLast('/'))) {
                is AiResult.Ok -> s.value
                else -> return s.notOk()
            }
            state = state.copy(sessionUrl = url, sentBytes = 0, file = null)
            save(statePath, state)
        }
        var failures = 0
        while (true) {
            val n = minOf(settings.chunkBytes, state.sizeBytes - offset).toInt()
            val last = offset + n >= state.sizeBytes
            when (val r = store.send(url, offset, fs.readRange(path, offset, n), last)) {
                is AiResult.Ok -> {
                    offset += n
                    state = state.copy(sentBytes = offset)
                    save(statePath, state)
                    onProgress(if (state.sizeBytes == 0L) 1.0 else offset.toDouble() / state.sizeBytes)
                    if (last) return r.value?.let { AiResult.Ok(it) } ?: AiResult.Failed("invalid_response", "The upload finished without a file")
                    failures = 0
                }
                is AiResult.Failed -> {
                    if (++failures > CHUNK_RETRIES) return r
                    delay(RETRY_DELAY_MS * failures)
                    // The chunk may have arrived before the connection broke: ask before sending again.
                    when (val q = store.query(url)) {
                        is AiResult.Ok -> when (val st = q.value) {
                            is UploadStatus.Open -> offset = st.receivedBytes.coerceIn(0, state.sizeBytes)
                            is UploadStatus.Done -> return AiResult.Ok(st.file)
                            UploadStatus.Gone -> {
                                save(statePath, state.copy(sessionUrl = null, sentBytes = 0))
                                return r
                            }
                        }
                        else -> return q.notOk()
                    }
                }
                else -> return r.notOk()
            }
        }
    }

    /** Polls until [first] is ACTIVE; the state names the file first, so a killed app goes on waiting, not uploading. */
    private suspend fun waitActive(first: RemoteFile, state: UploadState, statePath: String): AiResult<RemoteFile> {
        var file = first
        var polls = 0
        while (true) {
            when (file.state) {
                FileState.FAILED -> {
                    save(statePath, state.copy(sessionUrl = null, sentBytes = 0, file = null))
                    return AiResult.Failed("file_failed", "The AI service could not read the video" + (file.error?.let { ": $it" } ?: ""))
                }
                FileState.ACTIVE -> {
                    save(statePath, state.copy(sessionUrl = null, file = file))
                    return AiResult.Ok(file)
                }
                FileState.PROCESSING -> if (polls == 0) save(statePath, state.copy(sessionUrl = null, file = file))
            }
            if (polls++ >= settings.activeTimeoutSeconds / settings.pollSeconds) {
                return AiResult.Failed("file_not_ready", "The AI service is still preparing the video; try again in a few minutes")
            }
            delay(settings.pollSeconds * 1000L)
            file = when (val r = store.get(file.name)) {
                is AiResult.Ok -> r.value ?: run {
                    save(statePath, state.copy(sessionUrl = null, sentBytes = 0, file = null))
                    return AiResult.Failed("file_gone", "The AI service lost the video; it will be uploaded again")
                }
                else -> return r.notOk()
            }
        }
    }

    private fun usable(f: RemoteFile) = f.expiresAtMs == null || now() < f.expiresAtMs - settings.expiryMarginMinutes * 60_000L

    private fun load(path: String): UploadState? =
        if (!fs.exists(path)) null else runCatching { JSON.decodeFromString(UploadState.serializer(), fs.read(path).decodeToString()) }.getOrNull()

    private fun save(path: String, state: UploadState) {
        val dir = path.substringBeforeLast('/', "")
        if (dir.isNotEmpty()) fs.createDirectories(dir)
        val tmp = "$path.tmp"
        fs.writeDurably(tmp, JSON.encodeToString(UploadState.serializer(), state).encodeToByteArray())
        fs.atomicMove(tmp, path)
    }

    private companion object {
        /** A chunk is sent again at most this many times in a row (after asking the service what it has). */
        const val CHUNK_RETRIES = 3
        const val RETRY_DELAY_MS = 2_000L
        val JSON = Json { ignoreUnknownKeys = true }

        /** A result that is not Ok, as any result type. */
        fun AiResult<*>.notOk(): AiResult<Nothing> = when (this) {
            is AiResult.Ok -> AiResult.Failed("internal", "not a failure")
            is AiResult.RateLimited -> this
            is AiResult.Failed -> this
            is AiResult.Deferred -> this
        }
    }
}
