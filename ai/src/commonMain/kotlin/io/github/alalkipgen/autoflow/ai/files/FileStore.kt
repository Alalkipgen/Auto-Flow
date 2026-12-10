package io.github.alalkipgen.autoflow.ai.files

import io.github.alalkipgen.autoflow.ai.AiResult
import kotlinx.serialization.Serializable

/**
 * A file the AI service keeps for a while (Gemini File API) so requests can name it instead of carrying
 * it: [name] is the service's id (`files/abc`), [uri] what a request sends ([io.github.alalkipgen.autoflow.ai.retry.WirePart.FileRef]).
 */
@Serializable
data class RemoteFile(
    val name: String,
    val uri: String,
    val mime: String,
    val sizeBytes: Long,
    val state: FileState,
    /** When the service deletes it (Gemini: 48 h after the upload); null = not told. */
    val expiresAtMs: Long? = null,
    /** Why processing failed, when [state] is [FileState.FAILED]. */
    val error: String? = null,
)

/** A video must be [ACTIVE] (processed) before a request may name it. */
enum class FileState { PROCESSING, ACTIVE, FAILED }

/** Where a resumable upload stands, as the service tells it. */
sealed interface UploadStatus {
    /** Still open; the service has the first [receivedBytes]. */
    data class Open(val receivedBytes: Long) : UploadStatus

    /** Already finished: the uploaded [file]. */
    data class Done(val file: RemoteFile) : UploadStatus

    /** The session expired or is unknown: the upload starts again. */
    data object Gone : UploadStatus
}

/**
 * An AI service's file store, spoken one request at a time ([GeminiFiles][io.github.alalkipgen.autoflow.ai.gemini.GeminiFiles],
 * [FakeFiles][io.github.alalkipgen.autoflow.ai.fake.FakeFiles]). [FileUploader] drives it. Failures are classified as
 * [AiResult]s; nothing throws except cancellation.
 */
interface FileStore {
    /** Opens a resumable upload of [sizeBytes] of [mime]; Ok = the session address. */
    suspend fun start(sizeBytes: Long, mime: String, displayName: String): AiResult<String>

    /** How much of the upload at [url] the service has. */
    suspend fun query(url: String): AiResult<UploadStatus>

    /** Sends [bytes] at [offset]; with [last] the upload is finished and Ok carries the file (null before that). */
    suspend fun send(url: String, offset: Long, bytes: ByteArray, last: Boolean): AiResult<RemoteFile?>

    /** The file as the service has it now; Ok(null) = it no longer has it (expired or deleted). */
    suspend fun get(name: String): AiResult<RemoteFile?>

    /** Deletes the file; one that is already gone counts as deleted. */
    suspend fun delete(name: String): AiResult<Unit>

    /**
     * Whether [url] is an upload address this service hands out. A saved upload ([UploadState.sessionUrl], read back
     * from a project folder that may come from anyone) is used only when it is: the key goes with every call to it.
     */
    fun isUploadUrl(url: String): Boolean = true

    /** Whether [name] is a file name this service hands out (a saved [RemoteFile.name] is used only when it is). */
    fun isFileName(name: String): Boolean = true
}
