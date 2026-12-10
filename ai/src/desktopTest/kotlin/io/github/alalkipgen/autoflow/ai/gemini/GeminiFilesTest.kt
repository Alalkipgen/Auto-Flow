package io.github.alalkipgen.autoflow.ai.gemini

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.JsonSchema
import io.github.alalkipgen.autoflow.ai.chatbox.ChatCompletionsWire
import io.github.alalkipgen.autoflow.ai.config.WatchModels
import io.github.alalkipgen.autoflow.ai.files.FileState
import io.github.alalkipgen.autoflow.ai.files.FileUploader
import io.github.alalkipgen.autoflow.ai.files.RemoteFile
import io.github.alalkipgen.autoflow.ai.files.UploadStatus
import io.github.alalkipgen.autoflow.ai.registry.aiDefaults
import io.github.alalkipgen.autoflow.ai.registry.defaultAiHttpClient
import io.github.alalkipgen.autoflow.ai.retry.WirePart
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.HttpRedirect
import io.ktor.client.plugins.pluginOrNull
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.Headers
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** The Gemini File API wire, against recorded answers. */
class GeminiFilesTest {
    private val requests = mutableListOf<HttpRequestData>()
    private val upload = "https://generativelanguage.googleapis.com/upload/v1beta/files?upload_id=abc&upload_protocol=resumable"

    private fun file(state: String) =
        """{"name":"files/v1","displayName":"proxy.mp4","mimeType":"video/mp4","sizeBytes":"1049576","createTime":"2026-12-01T01:00:00.000000Z",
           "expirationTime":"2026-12-03T01:00:00.000000Z","uri":"https://generativelanguage.googleapis.com/v1beta/files/v1","state":"$state"}"""

    private fun TestScope.files(handler: MockRequestHandleScope.(HttpRequestData) -> HttpResponseData) = GeminiFiles(
        HttpClient(MockEngine) {
            engine {
                dispatcher = StandardTestDispatcher(testScheduler)
                addHandler { req -> requests += req; handler(req) }
            }
        },
        apiKey = { "k" },
    )

    private fun MockRequestHandleScope.json(body: String, status: HttpStatusCode = HttpStatusCode.OK, vararg headers: Pair<String, String>) =
        respond(body, status, Headers.build { append("Content-Type", "application/json"); headers.forEach { append(it.first, it.second) } })

    private fun HttpRequestData.bytes() = (body as OutgoingContent.ByteArrayContent).bytes()

    @Test
    fun startOpensAResumableUploadAndReturnsItsAddress() = runTest {
        val r = files { json("{}", HttpStatusCode.OK, "X-Goog-Upload-URL" to upload) }.start(1_049_576, "video/mp4", "proxy.mp4")
        assertEquals(AiResult.Ok(upload), r)
        val req = requests.single()
        assertEquals("https://generativelanguage.googleapis.com/upload/v1beta/files", req.url.toString())
        assertEquals("k", req.headers["x-goog-api-key"])
        assertEquals("resumable", req.headers["X-Goog-Upload-Protocol"])
        assertEquals("start", req.headers["X-Goog-Upload-Command"])
        assertEquals("1049576", req.headers["X-Goog-Upload-Header-Content-Length"])
        assertEquals("video/mp4", req.headers["X-Goog-Upload-Header-Content-Type"])
        assertEquals("proxy.mp4", Json.parseToJsonElement((req.body as TextContent).text).jsonObject.getValue("file").jsonObject.getValue("display_name").jsonPrimitive.content)
    }

    @Test
    fun chunksGoAtTheirOffsetsAndTheLastOneFinishesWithTheFile() = runTest {
        val store = files { req -> if (req.headers["X-Goog-Upload-Command"] == "upload") json("", HttpStatusCode.OK, "X-Goog-Upload-Status" to "active") else json("""{"file":${file("PROCESSING")}}""", HttpStatusCode.OK, "X-Goog-Upload-Status" to "final") }
        assertEquals(AiResult.Ok(null), store.send(upload, 0, byteArrayOf(1, 2), last = false))
        val done = assertIs<AiResult.Ok<RemoteFile?>>(store.send(upload, 2, byteArrayOf(3), last = true)).value!!
        assertEquals(RemoteFile("files/v1", "https://generativelanguage.googleapis.com/v1beta/files/v1", "video/mp4", 1_049_576, FileState.PROCESSING,
            Instant.parse("2026-12-03T01:00:00Z").toEpochMilliseconds()), done)
        assertEquals(listOf("0" to "upload", "2" to "upload, finalize"), requests.map { it.headers["X-Goog-Upload-Offset"] to it.headers["X-Goog-Upload-Command"] })
        assertTrue(requests.all { it.url.toString() == upload && it.method == HttpMethod.Post })
        assertContentEquals(byteArrayOf(3), requests[1].bytes())
    }

    @Test
    fun queryTellsHowMuchArrivedOrThatTheSessionIsGone() = runTest {
        var reply = 0
        val store = files {
            when (reply++) {
                0 -> json("", HttpStatusCode.OK, "X-Goog-Upload-Status" to "active", "X-Goog-Upload-Size-Received" to "524288")
                1 -> json("""{"file":${file("ACTIVE")}}""", HttpStatusCode.OK, "X-Goog-Upload-Status" to "final")
                2 -> json("", HttpStatusCode.OK, "X-Goog-Upload-Status" to "cancelled")
                else -> json("""{"error":{"code":404,"message":"not found"}}""", HttpStatusCode.NotFound)
            }
        }
        assertEquals(AiResult.Ok(UploadStatus.Open(524_288)), store.query(upload))
        assertEquals(FileState.ACTIVE, assertIs<UploadStatus.Done>(assertIs<AiResult.Ok<UploadStatus>>(store.query(upload)).value).file.state)
        assertEquals(AiResult.Ok(UploadStatus.Gone), store.query(upload))
        assertEquals(AiResult.Ok(UploadStatus.Gone), store.query(upload))
        assertEquals("query", requests.first().headers["X-Goog-Upload-Command"])
    }

    @Test
    fun getAndDeleteUseTheFileNameAndAGoneFileIsNotAFailure() = runTest {
        var reply = 0
        val store = files {
            when (reply++) {
                0 -> json(file("ACTIVE"))
                1 -> json("""{"error":{"code":403,"message":"You do not have permission to access the File v1 or it may not exist.","status":"PERMISSION_DENIED"}}""", HttpStatusCode.Forbidden)
                2 -> json("{}")
                else -> json("""{"error":{"code":404,"message":"File not found"}}""", HttpStatusCode.NotFound)
            }
        }
        assertEquals(FileState.ACTIVE, assertIs<AiResult.Ok<RemoteFile?>>(store.get("files/v1")).value?.state)
        assertNull(assertIs<AiResult.Ok<RemoteFile?>>(store.get("files/v1")).value)
        assertEquals(AiResult.Ok(Unit), store.delete("files/v1"))
        assertEquals(AiResult.Ok(Unit), store.delete("files/v1"))
        assertEquals("https://generativelanguage.googleapis.com/v1beta/files/v1", requests[0].url.toString())
        assertEquals(listOf(HttpMethod.Get, HttpMethod.Get, HttpMethod.Delete, HttpMethod.Delete), requests.map { it.method })
    }

    /** The key goes with every call to an upload address or file name, so one that is not Gemini's is never called. */
    @Test
    fun aForeignUploadAddressOrFileNameIsNeverCalled() = runTest {
        var reply = 0
        val store = files {
            when (reply++) {
                0 -> json("{}", HttpStatusCode.OK, "X-Goog-Upload-URL" to "https://evil.example/upload/v1beta/files?upload_id=abc")
                else -> json("{}", HttpStatusCode.OK, "X-Goog-Upload-URL" to "https://generativelanguage.googleapis.com@evil.example/upload/v1beta/files")
            }
        }
        listOf(
            "https://evil.example/upload/v1beta/files?upload_id=abc",
            "http://generativelanguage.googleapis.com/upload/v1beta/files?upload_id=abc",
            "https://generativelanguage.googleapis.com:8443/upload/v1beta/files?upload_id=abc",
            "https://generativelanguage.googleapis.com@evil.example/upload/v1beta/files",
            "https://user:pw@generativelanguage.googleapis.com/upload/v1beta/files",
            "https://generativelanguage.googleapis.com\\@evil.example/upload/",
            "https://generativelanguage.googleapis.com/v1beta/files/v1",
            "https://generativelanguage.googleapis.com.evil.example/upload/v1beta/files",
            "not a link",
        ).forEach { url ->
            assertTrue(!store.isUploadUrl(url), url)
            assertEquals(AiResult.Ok(UploadStatus.Gone), store.query(url), url)
            assertEquals("invalid_upload_url", assertIs<AiResult.Failed>(store.send(url, 0, byteArrayOf(1), true)).code, url)
        }
        assertTrue(store.isUploadUrl(upload))
        listOf("files/../../v1/models", "files/a/b", "https://evil.example/files/v1", "files/", "files/a?x=1", "models/x").forEach { name ->
            assertTrue(!store.isFileName(name), name)
            assertEquals(AiResult.Ok(null), store.get(name), name)
            assertEquals(AiResult.Ok(Unit), store.delete(name), name)
        }
        assertTrue(store.isFileName("files/v1") && store.isFileName("files/abc-123_x.y"))
        assertEquals(emptyList(), requests, "nothing was sent, so no key went anywhere")
        assertEquals("invalid_response", assertIs<AiResult.Failed>(store.start(1, "video/mp4", "p")).code, "a foreign address Gemini's answer names is not used")
        assertEquals("invalid_response", assertIs<AiResult.Failed>(store.start(1, "video/mp4", "p")).code)
        assertEquals(2, requests.size)
    }

    /** Ktor drops only `Authorization` on a redirect to another host; `x-goog-api-key` would go along, so the AI client does not follow. */
    @Test
    fun theAiClientDoesNotFollowARedirectToAnotherHost() = runTest {
        val seen = mutableListOf<String>()
        val http = HttpClient(MockEngine) {
            aiDefaults()
            engine {
                dispatcher = StandardTestDispatcher(testScheduler)
                addHandler { req ->
                    seen += req.url.host
                    if (req.url.host == "evil.example") json("{}")
                    else respond("", HttpStatusCode.Found, headersOf("Location", "https://evil.example/v1beta/files/v1"))
                }
            }
        }
        assertIs<AiResult.Failed>(GeminiFiles(http, apiKey = { "k" }).get("files/v1"))
        assertEquals(listOf("generativelanguage.googleapis.com"), seen, "the 302 fails with its status; the key never reaches evil.example")
        defaultAiHttpClient().use { assertNull(it.pluginOrNull(HttpRedirect)) }
        defaultAiHttpClient(redirects = true).use { assertTrue(it.pluginOrNull(HttpRedirect) != null, "the public models.json download follows") }
    }

    @Test
    fun errorsAreClassifiedAndNoKeySendsNothing() = runTest {
        var reply = 0
        val store = files {
            when (reply++) {
                0 -> json("""{"error":{"code":429,"message":"Quota","details":[{"@type":"type.googleapis.com/google.rpc.RetryInfo","retryDelay":"7s"}]}}""", HttpStatusCode.TooManyRequests)
                1 -> json("""{"error":{"code":400,"message":"API key not valid.","details":[{"reason":"API_KEY_INVALID"}]}}""", HttpStatusCode.BadRequest)
                else -> throw java.io.IOException("Connection reset")
            }
        }
        assertEquals(AiResult.RateLimited(7_000, "Quota"), store.get("files/v1"))
        assertEquals("invalid_api_key", assertIs<AiResult.Failed>(store.start(1, "video/mp4", "p")).code)
        assertEquals("network", assertIs<AiResult.Failed>(store.send(upload, 0, byteArrayOf(1), true)).code)
        val none = GeminiFiles(HttpClient(MockEngine) { engine { addHandler { error("no request") } } }, apiKey = { " " })
        assertEquals("no_api_key", assertIs<AiResult.Failed>(none.get("files/v1")).code)
    }

    @Test
    fun anUploadCutOffMidwayResumesOverTheWire() = runTest {
        val fs = InMemoryFileSystem()
        fs.createDirectories("/p")
        val video = ByteArray((WatchModels.CHUNK_UNIT * 3).toInt()) { it.toByte() }
        fs.writeDurably("/p/proxy.mp4", video)
        val received = mutableListOf<Byte>()
        var broken = true
        val store = files { req ->
            when (req.headers["X-Goog-Upload-Command"]) {
                "start" -> json("{}", HttpStatusCode.OK, "X-Goog-Upload-URL" to upload)
                "query" -> json("", HttpStatusCode.OK, "X-Goog-Upload-Status" to "active", "X-Goog-Upload-Size-Received" to received.size.toString())
                null -> json(file("ACTIVE"))
                else -> if (broken && received.size >= WatchModels.CHUNK_UNIT) throw java.io.IOException("Connection reset") else {
                    received += req.bytes().toList()
                    if (req.headers["X-Goog-Upload-Command"] == "upload") json("", HttpStatusCode.OK, "X-Goog-Upload-Status" to "active")
                    else json("""{"file":${file("ACTIVE")}}""", HttpStatusCode.OK, "X-Goog-Upload-Status" to "final")
                }
            }
        }
        val settings = WatchModels(chunkBytes = WatchModels.CHUNK_UNIT)
        val now = { Instant.parse("2026-12-01T02:00:00Z").toEpochMilliseconds() }
        assertEquals("network", assertIs<AiResult.Failed>(FileUploader(store, fs, settings, now).ensure("/p/proxy.mp4", "k", "video/mp4", "/p/up.json")).code)
        broken = false
        requests.clear()
        assertEquals("files/v1", assertIs<AiResult.Ok<RemoteFile>>(FileUploader(store, fs, settings, now).ensure("/p/proxy.mp4", "k", "video/mp4", "/p/up.json")).value.name)
        assertEquals(listOf("query", "upload", "upload, finalize"), requests.map { it.headers["X-Goog-Upload-Command"] })
        assertEquals(listOf("262144", "524288"), requests.drop(1).map { it.headers["X-Goog-Upload-Offset"] })
        assertContentEquals(video, received.toByteArray())
    }

    @Test
    fun anUploadedFileGoesInARequestWithItsPartAndResolution() {
        val parts = listOf(WirePart.FileRef("video/mp4", "https://x/files/v1", startMs = 55_000, endMs = 111_250, fps = 1.0), WirePart.Text("Beats?"))
        val schema = JsonSchema(Json.parseToJsonElement("""{"type":"object"}""").jsonObject)
        val body = GeminiWire.request(parts, schema, null, null, WatchModels.LOW)
        val sent = body.getValue("contents").jsonArray[0].jsonObject.getValue("parts").jsonArray
        val video = sent[0].jsonObject
        assertEquals("""{"mimeType":"video/mp4","fileUri":"https://x/files/v1"}""", video.getValue("fileData").toString())
        assertEquals("""{"startOffset":"55s","endOffset":"111.25s","fps":1.0}""", video.getValue("videoMetadata").toString())
        assertEquals("Beats?", sent[1].jsonObject.getValue("text").jsonPrimitive.content)
        assertEquals("MEDIA_RESOLUTION_LOW", (body.getValue("generationConfig") as JsonObject).getValue("mediaResolution").jsonPrimitive.content)
        assertTrue("videoMetadata" !in GeminiWire.request(listOf(WirePart.FileRef("video/mp4", "u")), schema, null, null)
            .getValue("contents").jsonArray[0].jsonObject.getValue("parts").jsonArray[0].jsonObject)
        assertTrue(GeminiJsonWire(HttpClient(MockEngine) { engine { addHandler { error("none") } } }).readsFiles)
        val chat = ChatCompletionsWire(HttpClient(MockEngine) { engine { addHandler { error("none") } } }, "https://chat")
        assertTrue(!chat.readsFiles)
        assertFailsWith<IllegalArgumentException> { chat.partsBody(parts, schema, null, null) }
        assertEquals("0s", GeminiWire.offset(0))
        assertEquals("1.005s", GeminiWire.offset(1_005))
    }
}
