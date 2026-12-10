package io.github.alalkipgen.autoflow.ai.files

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.config.WatchModels
import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.ai.retry.PinnedKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * What [FileUploader] keeps in its state file between runs, saved after every chunk: the open upload ([sessionUrl],
 * [sentBytes]) or the uploaded [file]. It belongs to one source ([sourceKey], [sizeBytes], [mime]) and to the Gemini key
 * in [keySlot] (its place in Settings, never the key; null = key 1, as before several keys): another source or key ignores it.
 */
@Serializable
data class UploadState(
    val sourceKey: String,
    val sizeBytes: Long,
    val mime: String,
    val sessionUrl: String? = null,
    val sentBytes: Long = 0,
    val file: RemoteFile? = null,
    val keySlot: Int? = null,
)

/**
 * Puts a local file (Watch Mode's proxy) on the AI service and keeps it usable: a resumable upload in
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
     * source). [onProgress] gets 0…1 as chunks are sent. [keySlot] = the Gemini key the calls go with (the caller pins it,
     * [io.github.alalkipgen.autoflow.ai.retry.PinnedKey]): a file another key uploaded is not reachable with it, so it is
     * uploaded again.
     */
    suspend fun ensure(path: String, sourceKey: String, mime: String, statePath: String, keySlot: Int? = null,
        onProgress: (Double) -> Unit = {}): AiResult<RemoteFile> = local { ensureOn(path, sourceKey, mime, statePath, keySlot, onProgress) }

    private suspend fun ensureOn(path: String, sourceKey: String, mime: String, statePath: String, keySlot: Int?,
        onProgress: (Double) -> Unit): AiResult<RemoteFile> {
        val size = fs.size(path)
        val blank = UploadState(sourceKey, size, mime, keySlot = keySlot)
        val saved = load(statePath)
        // The copy another key uploaded is of no use to this one: deleted with its own key, when it still can.
        saved?.file?.takeIf { (saved.keySlot ?: 1) != (keySlot ?: 1) }?.let { old ->
            withContext(PinnedKey(saved.keySlot ?: 1)) { store.delete(old.name) }
        }
        var state = saved?.takeIf {
            it.sourceKey == sourceKey && it.sizeBytes == size && it.mime == mime && (it.keySlot ?: 1) == (keySlot ?: 1)
        } ?: blank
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

    /** The key slot that uploaded what [statePath] names; null = none saved (key 1 for an older state). */
    fun keySlot(statePath: String): Int? = load(statePath)?.let { it.keySlot ?: 1 }

    /**
     * Deletes the remote copy [statePath] names (after the run), with the key that uploaded it, and forgets it; nothing
     * named = nothing to do.
     */
    suspend fun release(statePath: String): AiResult<Unit> = local {
        val state = load(statePath) ?: return AiResult.Ok(Unit)
        val file = state.file ?: return AiResult.Ok(Unit)
        val r = withContext(PinnedKey(state.keySlot ?: 1)) { store.delete(file.name) }
        if (r is AiResult.Ok) save(statePath, state.copy(sessionUrl = null, sentBytes = 0, file = null))
        r
    }

    /**
     * [block] with what the device's files throw (the video deleted before its upload, a full disk for the upload's
     * state) as a failure, never an exception out of the AI calls.
     */
    private inline fun <T> local(block: () -> AiResult<T>): AiResult<T> = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        AiResult.Failed("file_io", "The video for the AI could not be read or its upload saved: ${e.message ?: e::class.simpleName}")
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
                    // A refused key or a key without the right stays refused: no wait, no asking again.
                    if (r.code in NEVER_AGAIN) return r
                    if (++failures > CHUNK_RETRIES) return r
                    val refused = r.code == BAD_REQUEST
                    if (!refused) delay(RETRY_DELAY_MS * failures)
                    // The chunk may have arrived before the connection broke: ask before sending again.
                    when (val q = store.query(url)) {
                        is AiResult.Ok -> when (val st = q.value) {
                            is UploadStatus.Open -> {
                                val at = st.receivedBytes.coerceIn(0, state.sizeBytes)
                                // A 400 at the offset the service has is the request itself: sending it again changes nothing.
                                // At another offset (a chunk that arrived after all) the upload goes on from there.
                                if (refused && at == offset) return r
                                offset = at
                            }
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

    /**
     * The saved state, with what the store would not hand out dropped ([FileStore.isUploadUrl], [FileStore.isFileName]):
     * the file comes from the project folder, which may come from anyone, and the key goes with every call to its address.
     */
    private fun load(path: String): UploadState? {
        if (!fs.exists(path)) return null
        val state = runCatching { JSON.decodeFromString(UploadState.serializer(), fs.read(path).decodeToString()) }.getOrNull() ?: return null
        val url = state.sessionUrl?.takeIf(store::isUploadUrl)
        val file = state.file?.takeIf { store.isFileName(it.name) }
        return if (url == state.sessionUrl && file == state.file) state
        else state.copy(sessionUrl = url, sentBytes = if (url == null) 0 else state.sentBytes, file = file)
    }

    /** Writes [state] durably, unless the file already says exactly that (every Watch window finds the same file). */
    private fun save(path: String, state: UploadState) {
        val bytes = JSON.encodeToString(UploadState.serializer(), state).encodeToByteArray()
        if (fs.exists(path) && runCatching { fs.read(path) }.getOrNull()?.contentEquals(bytes) == true) return
        val dir = path.substringBeforeLast('/', "")
        if (dir.isNotEmpty()) fs.createDirectories(dir)
        val tmp = "$path.tmp"
        fs.writeDurably(tmp, bytes)
        fs.atomicMove(tmp, path)
    }

    private companion object {
        /** A chunk is sent again at most this many times in a row (after asking the service what it has). */
        const val CHUNK_RETRIES = 3
        const val RETRY_DELAY_MS = 2_000L
        /** A chunk failure that sending again cannot change. */
        val NEVER_AGAIN = setOf("invalid_api_key", "permission_denied", "no_api_key", "invalid_upload_url")
        const val BAD_REQUEST = "bad_request"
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
