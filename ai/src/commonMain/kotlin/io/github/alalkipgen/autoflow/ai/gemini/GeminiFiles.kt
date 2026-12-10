package io.github.alalkipgen.autoflow.ai.gemini

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.files.FileState
import io.github.alalkipgen.autoflow.ai.files.FileStore
import io.github.alalkipgen.autoflow.ai.files.RemoteFile
import io.github.alalkipgen.autoflow.ai.files.UploadStatus
import io.github.alalkipgen.autoflow.ai.retry.Attempt
import io.ktor.client.HttpClient
import io.ktor.client.network.sockets.SocketTimeoutException
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.URLProtocol
import io.ktor.http.Url
import io.ktor.http.contentType
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/**
 * Gemini File API as a [FileStore]: the resumable upload protocol (`X-Goog-Upload-*` headers: start →
 * upload chunks at offsets → `upload, finalize`; `query` tells how much arrived), `files.get` and `files.delete`. The key
 * is fetched per call and sent only as `x-goog-api-key`. A file Gemini no longer has (404, or 403 that is not a key
 * error) is reported as gone, not as a failure.
 */
class GeminiFiles(
    private val http: HttpClient,
    private val apiKey: suspend () -> String?,
    private val baseUrl: String = GeminiTextProvider.DEFAULT_BASE_URL,
) : FileStore {
    private val base = baseUrl.trimEnd('/')
    private val uploadUrl = base.replace("/v1beta", "/upload/v1beta") + "/files"
    private val uploadHost = runCatching { Url(uploadUrl).host.lowercase() }.getOrDefault("")

    /**
     * An upload address Gemini gives: https to the API's own host on its default port, under `/upload/`, with no user
     * name, password, backslash, space or control character. The key goes with every call to it, so an address read
     * from a project folder (`upload.json`) that is anything else is never called; that upload starts again.
     */
    override fun isUploadUrl(url: String): Boolean {
        if (url.any { it == '@' || it == '\\' || it.isWhitespace() || it.isISOControl() }) return false
        val u = try { Url(url) } catch (e: Exception) { return false }
        return u.protocol == URLProtocol.HTTPS && u.user == null && u.password == null && u.port == URLProtocol.HTTPS.defaultPort &&
            u.host.lowercase() == uploadHost && uploadHost.isNotEmpty() && u.encodedPath.startsWith("/upload/") &&
            url.substringAfter("://").startsWith(u.host, ignoreCase = true)
    }

    /** A Gemini file name: `files/` and a short id. It goes after the API's own address, never anywhere else. */
    override fun isFileName(name: String): Boolean = FILE_NAME.matches(name)

    override suspend fun start(sizeBytes: Long, mime: String, displayName: String): AiResult<String> = call { key ->
        val r = http.post(uploadUrl) {
            auth(key, "start")
            header("X-Goog-Upload-Header-Content-Length", sizeBytes.toString())
            header("X-Goog-Upload-Header-Content-Type", mime)
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject { putJsonObject("file") { put("display_name", displayName) } }.toString())
        }
        val text = r.bodyAsText()
        if (r.status.value != 200) return@call failure(r.status.value, text)
        r.headers["X-Goog-Upload-URL"]?.let { if (isUploadUrl(it)) AiResult.Ok(it) else null }
            ?: AiResult.Failed("invalid_response", "Gemini gave no upload address")
    }

    override suspend fun query(url: String): AiResult<UploadStatus> {
        if (!isUploadUrl(url)) return AiResult.Ok(UploadStatus.Gone)
        return call { key -> queryOn(url, key) }
    }

    private suspend fun queryOn(url: String, key: String): AiResult<UploadStatus> {
        val r = http.post(url) { auth(key, "query") }
        val text = r.bodyAsText()
        return when {
            r.status.value == 404 || r.status.value == 410 -> AiResult.Ok(UploadStatus.Gone)
            r.status.value != 200 -> failure(r.status.value, text)
            else -> when (r.uploadStatus()) {
                "active" -> AiResult.Ok(UploadStatus.Open(r.headers["X-Goog-Upload-Size-Received"]?.toLongOrNull() ?: 0))
                "final" -> fileOf(text)?.let { AiResult.Ok(UploadStatus.Done(it)) } ?: AiResult.Ok(UploadStatus.Gone)
                else -> AiResult.Ok(UploadStatus.Gone)
            }
        }
    }

    override suspend fun send(url: String, offset: Long, bytes: ByteArray, last: Boolean): AiResult<RemoteFile?> = if (!isUploadUrl(url))
        AiResult.Failed("invalid_upload_url", "The saved upload address is not Gemini's; the upload starts again")
    else call { key ->
        val r = http.post(url) {
            auth(key, if (last) "upload, finalize" else "upload")
            header("X-Goog-Upload-Offset", offset.toString())
            setBody(bytes)
        }
        val text = r.bodyAsText()
        when {
            r.status.value != 200 -> failure(r.status.value, text)
            !last -> AiResult.Ok(null)
            else -> fileOf(text)?.let { AiResult.Ok(it) } ?: AiResult.Failed("invalid_response", "Gemini finished the upload without a file")
        }
    }

    override suspend fun get(name: String): AiResult<RemoteFile?> = if (!isFileName(name)) AiResult.Ok(null) else call { key ->
        val r = http.get("$base/$name") { header("x-goog-api-key", key) }
        val text = r.bodyAsText()
        when {
            r.status.value == 200 -> parse(text)?.let(::remoteFile)?.let { AiResult.Ok(it) } ?: AiResult.Failed("invalid_response", "Gemini's file answer is not a file")
            gone(r.status.value, text) -> AiResult.Ok(null)
            else -> failure(r.status.value, text)
        }
    }

    override suspend fun delete(name: String): AiResult<Unit> = if (!isFileName(name)) AiResult.Ok(Unit) else call { key ->
        val r = http.delete("$base/$name") { header("x-goog-api-key", key) }
        val text = r.bodyAsText()
        if (r.status.value == 200 || gone(r.status.value, text)) AiResult.Ok(Unit) else failure(r.status.value, text)
    }

    private fun HttpRequestBuilder.auth(key: String, command: String) {
        header("x-goog-api-key", key)
        header("X-Goog-Upload-Protocol", "resumable")
        header("X-Goog-Upload-Command", command)
    }

    private fun HttpResponse.uploadStatus() = headers["X-Goog-Upload-Status"]?.trim()?.lowercase()

    /** The key, the request and the network failures in one place: nothing escapes but cancellation. */
    private suspend fun <T> call(block: suspend (String) -> AiResult<T>): AiResult<T> {
        val key = apiKey()?.trim().orEmpty()
        if (key.isEmpty()) return AiResult.Failed("no_api_key", "Add a Gemini API key in Settings")
        return try {
            block(key)
        } catch (e: CancellationException) {
            throw e
        } catch (e: HttpRequestTimeoutException) {
            AiResult.Failed("timeout", "The upload timed out")
        } catch (e: SocketTimeoutException) {
            AiResult.Failed("timeout", "The upload timed out")
        } catch (e: Exception) {
            AiResult.Failed("network", "Cannot reach the Gemini API: ${e.message ?: e::class.simpleName}")
        }
    }

    /** An HTTP error, classified like a `generateContent` one (429 = wait, key errors, server errors). */
    private fun failure(status: Int, text: String): AiResult<Nothing> = when (val a = GeminiWire.classify(status, text)) {
        is Attempt.Limited -> AiResult.RateLimited(a.retryAfterMs, a.msg)
        is Attempt.Transient -> AiResult.Failed(a.code, a.msg)
        is Attempt.Unavailable -> AiResult.Failed(a.code, a.msg)
        is Attempt.Fatal -> AiResult.Failed(a.code, a.msg)
        is Attempt.Success -> AiResult.Failed("http_$status", "HTTP $status from Gemini")
    }

    private fun gone(status: Int, text: String): Boolean =
        status == 404 || (status == 403 && (GeminiWire.classify(status, text) as? Attempt.Fatal)?.code != "invalid_api_key")

    private fun fileOf(text: String): RemoteFile? = (parse(text)?.get("file") as? JsonObject)?.let(::remoteFile)

    internal companion object {
        private val LENIENT = Json { ignoreUnknownKeys = true }

        /** `files/` and Gemini's short id (letters, digits, `.`, `_`, `-`; never `..` alone). */
        private val FILE_NAME = Regex("files/[A-Za-z0-9][A-Za-z0-9._-]{0,63}")

        fun parse(text: String): JsonObject? = runCatching { LENIENT.parseToJsonElement(text) as? JsonObject }.getOrNull()

        /** A Gemini `File` resource; null without a name or uri. `sizeBytes` is an int64 sent as text. */
        fun remoteFile(o: JsonObject): RemoteFile? {
            fun str(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull
            val name = str("name") ?: return null
            val uri = str("uri") ?: return null
            return RemoteFile(
                name = name,
                uri = uri,
                mime = str("mimeType").orEmpty(),
                sizeBytes = str("sizeBytes")?.toLongOrNull() ?: 0,
                state = when (str("state")) {
                    "ACTIVE" -> FileState.ACTIVE
                    "FAILED" -> FileState.FAILED
                    else -> FileState.PROCESSING
                },
                expiresAtMs = str("expirationTime")?.let { runCatching { Instant.parse(it).toEpochMilliseconds() }.getOrNull() },
                error = ((o["error"] as? JsonObject)?.get("message") as? JsonPrimitive)?.contentOrNull,
            )
        }
    }
}
