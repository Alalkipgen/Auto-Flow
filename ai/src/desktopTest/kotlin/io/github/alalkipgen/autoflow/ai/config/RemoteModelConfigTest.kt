package io.github.alalkipgen.autoflow.ai.config

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

/** A downloaded models.json is used only when it is small, valid, keyless and links to known hosts. */
class RemoteModelConfigTest {
    private val repo = File("../config/models.json").readText()

    private fun problem(text: String) = RemoteModelConfig.problem(text)

    @Test
    fun theShippedFilePasses() {
        assertNull(problem(repo))
    }

    @Test
    fun unknownHostsAndInsecureLinksAreRefused() {
        assertTrue(problem(repo.replace("https://ai.chatboxai.app/v1", "https://evil.example.com/v1"))!!.contains("unknown host (evil.example.com)"))
        assertTrue(problem(repo.replace("wss://speech.platform.bing.com", "wss://speech.platform.bing.com.evil.io"))!!.contains("unknown host"))
        assertTrue(problem(repo.replace("https://labs.google", "http://labs.google"))!!.contains("insecure"))
        assertTrue(problem(repo.replace("wss://speech", "ws://speech"))!!.contains("insecure"))
        // On-device model files: this repository's releases only.
        assertTrue(problem(repo.replace("https://github.com/Alalkipgen/Auto-Flow/releases/download/models-1/silero-vad.onnx",
            "https://github.com/someone-else/x/releases/download/models-1/silero-vad.onnx"))!!.contains("outside this repository's releases"))
        assertTrue(problem(repo.replace("Auto-Flow/releases/download/models-1/silero-vad.onnx", "Auto-Flow/releases/download/../../x/silero-vad.onnx"))!!.contains("outside"))
        // A mirror: the Model mirror's releases only.
        assertTrue(problem(repo.replace("https://github.com/Alalkipgen/autoflow-models/releases/download/models-1/silero-vad.onnx",
            "https://github.com/someone-else/x/releases/download/models-1/silero-vad.onnx"))!!.contains("outside the Model mirror's releases"))
        // Hugging Face is allowed for a model's source page, never for the file the app downloads.
        assertTrue(problem(repo.replace("https://github.com/Alalkipgen/Auto-Flow/releases/download/models-1/silero-vad.onnx",
            "https://huggingface.co/x/y/resolve/main/silero-vad.onnx"))!!.contains("outside this repository's releases"))
    }

    /** The license key and the Edge token go only to their own service, not to another host the file may link to. */
    @Test
    fun theKeyedEndpointsStayOnTheirOwnHost() {
        assertEquals("chatbox.baseUrl must point to ai.chatboxai.app", problem(repo.replace("https://ai.chatboxai.app/v1", "https://github.com/v1")))
        assertEquals("chatbox.baseUrl must point to ai.chatboxai.app", problem(repo.replace("https://ai.chatboxai.app/v1", "https://chatboxai.app/v1")))
        assertEquals("tts.edge.endpoint must point to speech.platform.bing.com",
            problem(repo.replace("wss://speech.platform.bing.com/consumer", "wss://ai.chatboxai.app/consumer")))
    }

    /**
     * The host is read the way the HTTP client reads it: `https://ai.chatboxai.app:443@evil.example/v1` goes to
     * `evil.example` with `ai.chatboxai.app` as a user name, so it, and every link that is not one plain address, is refused.
     */
    @Test
    fun aLinkThatHidesItsRealHostIsRefused() {
        val chatbox = "https://ai.chatboxai.app/v1"
        for (bad in listOf("https://ai.chatboxai.app:443@evil.example/v1", "https://ai.chatboxai.app@evil.example/v1",
            "https://ai.chatboxai.app\\@evil.example/v1", "https://ai.chatboxai.app%40evil.example/v1", "https://ai.chatboxai.app./v1",
            "https://ai.chatboxai.app.evil.example/v1", "https://ai.chatboxai.app:8443/v1", "https://ai.chatboxai.app /v1",
            "https://user:pass@ai.chatboxai.app/v1", "https://ai.chatboxai.app\t/v1")) {
            assertTrue(problem(repo.replace(chatbox, bad)) != null, bad)
        }
        val edge = "wss://speech.platform.bing.com/consumer"
        for (bad in listOf("wss://speech.platform.bing.com:443@evil.example/consumer", "wss://speech.platform.bing.com@evil.example/consumer",
            "wss://speech.platform.bing.com:444/consumer")) {
            assertTrue(problem(repo.replace(edge, bad)) != null, bad)
        }
        // A link elsewhere in the file is read the same way.
        assertTrue(problem(repo.replace("https://labs.google/fx", "https://labs.google:443@evil.example/fx")) != null)
        // The same host in capitals is the same host; the default port written out is the same address.
        assertNull(problem(repo.replace(chatbox, "https://AI.ChatboxAI.app/v1")))
        assertNull(problem(repo.replace(chatbox, "https://ai.chatboxai.app:443/v1")))
        assertEquals("ai.chatboxai.app", RemoteModelConfig.host(chatbox))
        assertEquals("speech.platform.bing.com", RemoteModelConfig.host("wss://speech.platform.bing.com/consumer/speech"))
        assertNull(RemoteModelConfig.host("https://ai.chatboxai.app:443@evil.example/v1"))
    }

    @Test
    fun aFileWithAKeyIsRefused() {
        assertTrue(problem(repo.replaceFirst("\"text\":", "\"apiKey\": \"x\", \"text\":"))!!.contains("key field (apiKey)"))
        assertTrue(problem(repo.replaceFirst("\"text\":", "\"chatbox_license_key\": \"x\", \"text\":"))!!.contains("key field"))
        assertTrue(problem(repo.replace("gemini-3.5-flash-lite", "AIzaSyA12345678901234567890123456789012"))!!.contains("holds a key"))
    }

    @Test
    fun brokenOrEmptyFilesAreRefused() {
        assertEquals("not JSON", problem("{"))
        assertEquals("not a JSON object", problem("[]"))
        assertEquals("no text models", problem("""{"tts": {"candidates": [{"id": "t", "langs": ["my"]}]}}"""))
        assertEquals("no voice models", problem("""{"text": {"candidates": ["a"]}}"""))
        assertTrue(problem(repo + " ".repeat(RemoteModelConfig.MAX_BYTES))!!.startsWith("larger than"))
    }

    @Test
    fun webGetSendsNoHeaderOfOursAndStopsAtTheCap() = runTest {
        val seen = mutableListOf<Set<String>>()
        var body = "{\"ok\":1}"
        var status = HttpStatusCode.OK
        val http = HttpClient(MockEngine) {
            engine {
                addHandler { request ->
                    seen += request.headers.names().map { it.lowercase() }.toSet()
                    respond(body, status)
                }
            }
        }
        val web = KtorWebGet(lazy { http })
        assertEquals("{\"ok\":1}", web.text(RemoteModelConfig.URL, 100))
        assertTrue(seen.single().none { it == HttpHeaders.Authorization.lowercase() || it.contains("key") || it == "cookie" }, "${seen.single()}")
        body = "x".repeat(101)
        assertNull(web.text(RemoteModelConfig.URL, 100), "past the cap")
        status = HttpStatusCode.NotFound
        body = "{}"
        assertNull(web.text(RemoteModelConfig.URL, 100))
        val failing = KtorWebGet(lazy { HttpClient(MockEngine) { engine { addHandler { error("offline") } } } })
        assertNull(failing.text(RemoteModelConfig.URL, 100))
    }
}
