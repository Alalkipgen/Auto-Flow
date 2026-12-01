package io.github.alalkipgen.autoflow.ai.fake

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.files.FileState
import io.github.alalkipgen.autoflow.ai.files.FileStore
import io.github.alalkipgen.autoflow.ai.files.RemoteFile
import io.github.alalkipgen.autoflow.ai.files.UploadStatus

/**
 * Offline [FileStore] (P13-2): keeps what it is sent in memory. A file is PROCESSING for [processingChecks] `get`s,
 * then ACTIVE (or FAILED with [failProcessing]); it expires [lifetimeMs] after its upload by [now]. [failSends] makes
 * that many chunk sends fail (a lost connection) after [failAfterChunks] good ones, to test a resumed upload.
 */
class FakeFiles(
    private val now: () -> Long = { 0L },
    var processingChecks: Int = 0,
    var failProcessing: Boolean = false,
    var failSends: Int = 0,
    var failAfterChunks: Int = 0,
    private val lifetimeMs: Long = 48 * 3_600_000L,
) : FileStore {
    private class Session(val size: Long, val mime: String, val bytes: MutableList<Byte> = mutableListOf(), var file: RemoteFile? = null)

    private val sessions = mutableMapOf<String, Session>()
    private val files = mutableMapOf<String, Pair<RemoteFile, Int>>()

    /** Every call by name ("start", "query", "send@<offset>", "get", "delete"), for tests. */
    val calls = mutableListOf<String>()

    /** The bytes the file [name] was uploaded with. */
    val contents = mutableMapOf<String, ByteArray>()

    /** Forgets the open upload sessions (one that expired on the service). */
    fun dropSessions() = sessions.clear()

    /** Forgets the file [name] (the service deleted it). */
    fun drop(name: String) {
        files.remove(name)
    }

    override suspend fun start(sizeBytes: Long, mime: String, displayName: String): AiResult<String> {
        calls += "start"
        val url = "fake://upload/${sessions.size + files.size + 1}"
        sessions[url] = Session(sizeBytes, mime)
        return AiResult.Ok(url)
    }

    override suspend fun query(url: String): AiResult<UploadStatus> {
        calls += "query"
        val s = sessions[url] ?: return AiResult.Ok(UploadStatus.Gone)
        return AiResult.Ok(s.file?.let { UploadStatus.Done(it) } ?: UploadStatus.Open(s.bytes.size.toLong()))
    }

    override suspend fun send(url: String, offset: Long, bytes: ByteArray, last: Boolean): AiResult<RemoteFile?> {
        calls += "send@$offset"
        val s = sessions[url] ?: return AiResult.Failed("http_404", "No such upload")
        if (failSends > 0 && calls.count { it.startsWith("send@") } > failAfterChunks) {
            failSends--
            return AiResult.Failed("network", "Connection reset")
        }
        if (offset != s.bytes.size.toLong()) return AiResult.Failed("bad_request", "Offset $offset, have ${s.bytes.size}")
        s.bytes += bytes.toList()
        if (!last) return AiResult.Ok(null)
        val name = "files/fake${files.size + 1}"
        val file = RemoteFile(name, "https://fake.files/$name", s.mime, s.bytes.size.toLong(), FileState.PROCESSING, now() + lifetimeMs)
        s.file = file
        files[name] = file to 0
        contents[name] = s.bytes.toByteArray()
        return AiResult.Ok(file)
    }

    override suspend fun get(name: String): AiResult<RemoteFile?> {
        calls += "get"
        val (file, checks) = files[name] ?: return AiResult.Ok(null)
        val next = when {
            checks < processingChecks -> file
            failProcessing -> file.copy(state = FileState.FAILED, error = "Unsupported video")
            else -> file.copy(state = FileState.ACTIVE)
        }
        files[name] = next to checks + 1
        return AiResult.Ok(next)
    }

    override suspend fun delete(name: String): AiResult<Unit> {
        calls += "delete"
        files.remove(name)
        return AiResult.Ok(Unit)
    }
}
