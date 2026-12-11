package io.github.alalkipgen.autoflow.ai.registry

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.Availability
import io.github.alalkipgen.autoflow.ai.ImageProvider
import io.github.alalkipgen.autoflow.ai.JsonSchema
import io.github.alalkipgen.autoflow.ai.TextProvider
import io.github.alalkipgen.autoflow.ai.TtsProvider
import io.github.alalkipgen.autoflow.ai.VoiceRef
import io.github.alalkipgen.autoflow.ai.config.ImageMode
import io.github.alalkipgen.autoflow.ai.config.ModelConfig
import io.github.alalkipgen.autoflow.ai.config.TextModels
import io.github.alalkipgen.autoflow.ai.manual.ManualImageProvider
import io.github.alalkipgen.autoflow.core.model.Ratio
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.koin.dsl.koinApplication
import org.koin.dsl.module

@OptIn(ExperimentalCoroutinesApi::class)
class ProviderRegistryTest {
    private class Host(var service: String = AiService.GEMINI) : AiHost {
        val clipboard = mutableListOf<String>()
        val opened = mutableListOf<String>()
        override fun textService() = service
        override suspend fun apiKey() = "k"
        override fun copyToClipboard(text: String) { clipboard += text }
        override fun openUrl(url: String) { opened += url }
    }

    private val schema = JsonSchema(Json.parseToJsonElement("""{"type":"object","properties":{"themeMy":{"type":"string"}}}""").jsonObject)
    private val config = ModelConfig(text = TextModels(candidates = listOf("gemini-3.5-flash")))
    private var httpCalls = 0
    private val bodies = mutableListOf<String>()

    /** Mock Gemini on the test scheduler (virtual time, so the 180 s attempt timeout cannot fire early). */
    private fun TestScope.http() = lazy {
        HttpClient(MockEngine) {
            engine {
                dispatcher = StandardTestDispatcher(testScheduler)
                addHandler {
                    httpCalls++
                    bodies += it.body.toByteArray().decodeToString()
                    respond("""{"candidates":[{"content":{"parts":[{"text":"{\"themeMy\":\"x\"}"}]}}]}""", headers = headersOf(HttpHeaders.ContentType, "application/json"))
                }
            }
        }
    }

    /** A fresh registry has no offline mode: text goes to Gemini, and the text service is read on every call. */
    @Test
    fun textGoesToTheServiceInSettingsOnEveryCall() = runTest {
        val host = Host()
        val http = http()
        val registry = ProviderRegistry(host, config, http = http)
        assertEquals("gemini-3.5-flash", assertIs<AiResult.Ok<*>>(registry.text.json("p", schema)).usage!!.model)
        assertEquals(1, httpCalls)
        host.service = AiService.MANUAL
        assertIs<AiResult.Deferred>(registry.text.json("p", schema))
        assertEquals(1, httpCalls)
        registry.close()
    }

    /** Every saved key is read from secure storage once a request (the key check and the key order share it), never kept. */
    @Test
    fun aGeminiRequestReadsTheSavedKeysOnce() = runTest {
        var reads = 0
        var saved = listOf<String?>("k1", "k2")
        val host = object : AiHost by Host() {
            override suspend fun apiKeys(): List<String?> { reads++; return saved }
        }
        val registry = ProviderRegistry(host, config, http = http())
        assertIs<AiResult.Ok<*>>(registry.text.json("p", schema))
        assertEquals(1, reads, "one read for the provider's key check and the chain's key order")
        saved = listOf(null, "k3")
        assertIs<AiResult.Ok<*>>(registry.text.json("p", schema))
        assertEquals(2, reads, "the next request reads again, so a key saved meanwhile counts")
        assertEquals(listOf(2), registry.geminiKeys.saved().map { it.slot }, "outside a request the keys are read now")
        registry.close()
    }

    /** A subtitle sheet that has no answer in 90 s pauses the job; a text answer may take up to 180 s (a Write script part). */
    @Test
    fun aSheetWaitsNinetySecondsAndTextKeepsItsLongerWait() = runTest {
        var answerAfterMs = 100_000L
        val slow = lazy {
            HttpClient(MockEngine) {
                engine {
                    dispatcher = StandardTestDispatcher(testScheduler)
                    addHandler {
                        kotlinx.coroutines.delay(answerAfterMs)
                        respond("""{"candidates":[{"content":{"parts":[{"text":"{\"themeMy\":\"x\",\"strips\":[]}"}]}}]}""",
                            headers = headersOf(HttpHeaders.ContentType, "application/json"))
                    }
                }
            }
        }
        val registry = ProviderRegistry(Host(), config, http = slow)
        val started = currentTime
        val sheet = assertIs<AiResult.Failed>(registry.ocr.readStrips(byteArrayOf(1, 2), "image/jpeg", 4, listOf(1), null))
        assertEquals("timeout", sheet.code, sheet.toString())
        assertEquals(io.github.alalkipgen.autoflow.ai.retry.RetryPolicy.SMALL_ATTEMPT_MS, currentTime - started)
        assertIs<AiResult.Ok<*>>(registry.text.json("p", schema), "100 s is inside the text wait")
        answerAfterMs = 200_000
        assertEquals("timeout", assertIs<AiResult.Failed>(registry.text.json("p", schema)).code)
        registry.close()
    }

    /** A Gemini text request asks the model's `text.thinking`; a model not listed gets nothing. */
    @Test
    fun geminiTextAsksTheModelsThinking() = runTest {
        val thinking = ModelConfig(text = TextModels(candidates = listOf("gemini-3.5-flash"), thinking = mapOf("gemini-3.5-flash" to "minimal")))
        val registry = ProviderRegistry(Host(), thinking, http = http())
        val r = assertIs<AiResult.Ok<*>>(registry.text.json("p", schema))
        assertTrue(""""thinkingConfig":{"thinkingLevel":"minimal"}""" in bodies.single(), bodies.single())
        assertEquals("minimal", r.usage?.thinking)
        registry.close()
        val plain = ProviderRegistry(Host(), config, http = http())
        assertIs<AiResult.Ok<*>>(plain.text.json("p", schema))
        assertTrue("thinkingConfig" !in bodies.last(), "no setting, nothing asked")
        plain.close()
    }

    /** Manual sends nothing — the request waits on the desk, a pasted answer is the stage's answer. */
    @Test
    fun manualTextWaitsOnTheDeskAndSendsNothing() = runTest {
        val host = Host(service = AiService.MANUAL)
        val http = http()
        val registry = ProviderRegistry(host, config, http = http)
        assertIs<AiResult.Deferred>(registry.text.json("p", schema, "sys"))
        val asked = registry.manualDesk.pending.value!!
        assertTrue(asked.startsWith("sys\n\np") && "themeMy" in asked, asked)
        registry.manualDesk.dismiss() // the dialog closed: nothing waits until the step runs again
        assertEquals(null, registry.manualDesk.pending.value)
        assertIs<AiResult.Deferred>(registry.text.json("p", schema, "sys"))
        assertEquals(asked, registry.manualDesk.pending.value)
        assertIs<io.github.alalkipgen.autoflow.ai.manual.ManualDesk.Paste.Saved>(registry.manualDesk.paste("```json\n{\"themeMy\":\"y\"}\n```"))
        val ok = assertIs<AiResult.Ok<kotlinx.serialization.json.JsonElement>>(registry.text.json("p", schema, "sys"))
        assertEquals("manual", ok.usage!!.model)
        assertEquals("y", ok.value.jsonObject["themeMy"].toString().trim('"'))
        assertEquals(false, http.isInitialized(), "no HTTP client for Manual")
        host.service = AiService.GEMINI
        assertIs<AiResult.Ok<*>>(registry.text.json("p", schema))
        assertEquals(1, httpCalls)
        registry.close()
    }

    /** Manual chosen on one confirm card — only the run inside [ManualRun] waits on the desk. */
    @Test
    fun aManualRunAsksTheDeskWhileGeminiStaysTheService() = runTest {
        val host = Host(service = AiService.GEMINI)
        val http = http()
        val registry = ProviderRegistry(host, config, http = http)
        assertIs<AiResult.Deferred>(kotlinx.coroutines.withContext(io.github.alalkipgen.autoflow.ai.manual.ManualRun()) { registry.text.json("p", schema) })
        assertTrue("themeMy" in registry.manualDesk.pending.value!!)
        assertEquals(false, http.isInitialized(), "a Manual run sends nothing")
        registry.manualDesk.paste("{\"themeMy\":\"m\"}")
        val ok = assertIs<AiResult.Ok<kotlinx.serialization.json.JsonElement>>(
            kotlinx.coroutines.withContext(io.github.alalkipgen.autoflow.ai.manual.ManualRun.of(true)) { registry.text.json("p", schema) })
        assertEquals("manual", ok.usage!!.model)
        // Any other run still goes to the service in Settings.
        assertEquals("gemini-3.5-flash", assertIs<AiResult.Ok<*>>(kotlinx.coroutines.withContext(
            io.github.alalkipgen.autoflow.ai.manual.ManualRun.of(false)) { registry.text.json("p", schema) }).usage!!.model)
        assertEquals(1, httpCalls)
        registry.close()
    }

    @Test
    fun theEdgeModelLockSpeaksWithEdgeWithoutAKeyOrGemini() = runTest {
        val edge = io.github.alalkipgen.autoflow.ai.config.EdgeTtsConfig(model = "edge-tts", endpoint = "wss://edge.test", trustedClientToken = "T", secMsGecVersion = "1-1", origin = "o", userAgent = "UA", outputFormat = "mp3",
            voices = listOf(io.github.alalkipgen.autoflow.ai.config.EdgeVoice("my-MM-ThihaNeural", "Thiha", lang = "my")))
        val withEdge = config.copy(tts = config.tts.copy(edge = edge))
        val urls = mutableListOf<String>()
        val socket = io.github.alalkipgen.autoflow.ai.edge.EdgeSocket { url, _, _ -> urls += url; AiResult.Failed("http_403", "refused") }
        val http = http()
        val registry = ProviderRegistry(Host(), withEdge, http = http, edgeSocket = lazy { socket })
        assertEquals("http_403", assertIs<AiResult.Failed>(registry.tts.speak("x", VoiceRef("my-MM-ThihaNeural"), "my", lockedModel = "edge-tts")).code)
        assertTrue(urls.single().startsWith("wss://edge.test?TrustedClientToken=T"))
        assertEquals(false, http.isInitialized(), "Edge never calls Gemini")
        assertTrue(registry.isEdge("edge-tts") && !registry.isEdge("gemini-3.8-flash-tts") && !registry.isEdge(null))
        assertTrue(!ProviderRegistry(Host(), config, http = http).isEdge(""), "no Edge config → never Edge")
        // Check everything: one Burmese sentence with the Burmese Edge voice, no key, no Gemini.
        assertEquals("http_403", assertIs<AiResult.Failed>(registry.testEdgeVoice()).code)
        assertEquals(2, urls.size)
        assertEquals("edge_not_configured", assertIs<AiResult.Failed>(ProviderRegistry(Host(), config, http = http).testEdgeVoice()).code)
        assertEquals(false, http.isInitialized())
        registry.close()
    }

    @Test
    fun keyTestCallsGeminiWhateverTheTextService() = runTest {
        val registry = ProviderRegistry(Host(service = AiService.MANUAL), config, http = http())
        assertEquals("gemini-3.5-flash", assertIs<AiResult.Ok<Unit>>(registry.testGeminiKey()).usage!!.model)
        assertEquals(1, httpCalls)
        registry.close()
    }

    /**
     * A busy key: the key test ends at the first per-minute 429 at once (the key was accepted), with no wait and no
     * second model, while a normal text call on the same registry still waits for it.
     */
    @Test
    fun keyTestEndsAtAPerMinuteLimitWithoutWaiting() = runTest {
        var calls = 0
        val limited = """{"error":{"code":429,"message":"Quota exceeded for requests per minute","status":"RESOURCE_EXHAUSTED",""" +
            """"details":[{"@type":"type.googleapis.com/google.rpc.RetryInfo","retryDelay":"59s"}]}}"""
        val http = lazy {
            HttpClient(MockEngine) {
                engine {
                    dispatcher = StandardTestDispatcher(testScheduler)
                    addHandler {
                        calls++
                        if (calls <= 1) respond(limited, HttpStatusCode.TooManyRequests, headersOf(HttpHeaders.ContentType, "application/json"))
                        else respond("""{"candidates":[{"content":{"parts":[{"text":"{\"themeMy\":\"x\"}"}]}}]}""", headers = headersOf(HttpHeaders.ContentType, "application/json"))
                    }
                }
            }
        }
        val two = ModelConfig(text = TextModels(candidates = listOf("gemini-3.5-flash", "gemini-flash-latest")))
        val registry = ProviderRegistry(Host(), two, http = http)
        assertEquals(AiResult.RateLimited(59_000, "Quota exceeded for requests per minute"), registry.testGeminiKey())
        assertEquals(1, calls, "the second model is not asked")
        assertEquals(0L, currentTime, "nothing is waited for")
        calls = 0
        assertEquals("gemini-3.5-flash", assertIs<AiResult.Ok<*>>(registry.text.json("p", schema)).usage!!.model)
        assertEquals(59_000L, currentTime, "a normal call waits on the same key and model")
        registry.close()
    }

    @Test
    fun realImagesAreManualAndRealSpeechUsesGeminiTts() = runTest {
        val host = Host()
        val registry = ProviderRegistry(host, config, http = http())
        val deferred = assertIs<AiResult.Deferred>(registry.image.image("Shot 1 prompt", Ratio.R9_16))
        assertEquals(ManualImageProvider.INSTRUCTION, deferred.instruction)
        assertEquals(listOf("Shot 1 prompt"), host.clipboard)
        assertEquals(listOf(config.image.manualUrl), host.opened)
        assertIs<AiResult.Failed>(registry.tts.speak("x", VoiceRef("v"), "my"), "real speech asks Gemini TTS (no audio in this mock answer)")
        val before = httpCalls
        assertIs<AiResult.Failed>(registry.transcribe.transcribe(byteArrayOf(1), "my"), "real transcription asks Gemini (this mock answer has no segments)")
        assertTrue(httpCalls > before)
        assertEquals(ImageMode.MANUAL, registry.capability(imageApiProbe = Availability.AVAILABLE).imageMode)
        assertEquals(ImageMode.MANUAL, registry.capability().imageMode)
    }

    @Test
    fun koinModuleResolvesStableDelegates() {
        val host = Host()
        val app = koinApplication {
            modules(module { single<AiHost> { host }; single { config } }, aiModule)
        }
        val registry = app.koin.get<ProviderRegistry>()
        assertSame(registry.text, app.koin.get<TextProvider>())
        assertSame(registry.image, app.koin.get<ImageProvider>())
        assertSame(registry.tts, app.koin.get<TtsProvider>())
        app.close()
    }
}
