package io.github.alalkipgen.autoflow.ai.chatbox

import io.github.alalkipgen.autoflow.ai.AiCodes
import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.JsonSchema
import io.github.alalkipgen.autoflow.ai.SceneSpan
import io.github.alalkipgen.autoflow.ai.config.ChatboxConfig
import io.github.alalkipgen.autoflow.ai.config.ModelConfig
import io.github.alalkipgen.autoflow.ai.config.TextModels
import io.github.alalkipgen.autoflow.ai.gemini.GeminiTextProvider
import io.github.alalkipgen.autoflow.ai.gemini.GeminiTranscribeProvider
import io.github.alalkipgen.autoflow.ai.registry.AiHost
import io.github.alalkipgen.autoflow.ai.registry.AiService
import io.github.alalkipgen.autoflow.ai.registry.ProviderRegistry
import io.github.alalkipgen.autoflow.ai.retry.Attempt
import io.github.alalkipgen.autoflow.ai.retry.ModelChain
import io.github.alalkipgen.autoflow.ai.retry.RetryPolicy
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Chatbox AI answers text and Transcribe calls as OpenAI-compatible chat completions with the license key. */
@OptIn(ExperimentalCoroutinesApi::class)
class ChatboxProviderTest {
    private val schema = JsonSchema(Json.parseToJsonElement("""{"type":"object","properties":{"themeMy":{"type":"string"}}}""").jsonObject)
    private val sent = mutableListOf<Pair<String, String>>()
    private val auth = mutableListOf<String?>()

    private fun answer(content: String) =
        """{"choices":[{"message":{"role":"assistant","content":${JsonPrimitive(content)}},"finish_reason":"stop"}],"usage":{"prompt_tokens":12,"completion_tokens":3}}"""

    private fun TestScope.http(vararg replies: Pair<Int, String>) = HttpClient(MockEngine) {
        engine {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler { req ->
                sent += req.url.toString() to (req.body as TextContent).text
                auth += req.headers[HttpHeaders.Authorization]
                val (status, body) = replies[minOf(sent.size - 1, replies.lastIndex)]
                respond(body, HttpStatusCode.fromValue(status), headersOf(HttpHeaders.ContentType, "application/json"))
            }
        }
    }

    private fun TestScope.text(vararg replies: Pair<Int, String>, key: String? = "LIC-1234"): GeminiTextProvider {
        val client = http(*replies)
        return GeminiTextProvider(client, { key }, listOf("gemini-2.5-flash", "gpt-5-mini"), ModelChain(RetryPolicy(baseDelayMs = 1)),
            wire = ChatCompletionsWire(client, "https://ai.chatboxai.app/v1"))
    }

    @Test fun textGoesAsAChatCompletionWithTheLicenseKeyAndTheSchemaInThePrompt() = runTest {
        val client = http(200 to answer("""{"themeMy":"ချစ်ခြင်း"}"""))
        val provider = GeminiTextProvider(client, { " LIC-1234 " }, listOf("gemini-2.5-flash"), wire = ChatCompletionsWire(client, "https://ai.chatboxai.app/v1/"))
        val r = assertIs<AiResult.Ok<*>>(provider.json("Write a theme", schema, system = "You are a recap writer"))
        assertEquals("ချစ်ခြင်း", (r.value as JsonObject)["themeMy"]!!.jsonPrimitive.content)
        assertEquals("gemini-2.5-flash", r.usage!!.model)
        assertEquals("https://ai.chatboxai.app/v1/chat/completions", sent.single().first)
        assertEquals("Bearer LIC-1234", auth.single())
        val body = Json.parseToJsonElement(sent.single().second).jsonObject
        assertEquals("gemini-2.5-flash", body["model"]!!.jsonPrimitive.content)
        assertEquals("json_object", body["response_format"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        assertFalse("temperature" in body, "GPT-5 models take only their own temperature")
        val messages = body["messages"]!!.jsonArray
        assertEquals("system", messages[0].jsonObject["role"]!!.jsonPrimitive.content)
        val prompt = messages[1].jsonObject["content"]!!.jsonPrimitive.content
        assertTrue(prompt.startsWith("Write a theme") && "\"themeMy\"" in prompt, "the schema is in the prompt")
    }

    @Test fun noKeyAsksForTheChatboxKeyWithoutARequest() = runTest {
        val r = assertIs<AiResult.Failed>(text(200 to answer("{}"), key = " ").json("p", schema))
        assertEquals("no_api_key", r.code)
        assertEquals("Add a Chatbox AI license key in Settings", r.msg)
        assertTrue(sent.isEmpty())
    }

    @Test fun fencedJsonIsReadAndARefusedResponseFormatIsSentOnceMoreWithoutIt() = runTest {
        val r = text(
            400 to """{"error":{"message":"Unsupported parameter: response_format"}}""",
            200 to answer("Here it is:\n```json\n{\"themeMy\":\"x\"}\n```"),
        ).json("p", schema)
        assertEquals("x", ((assertIs<AiResult.Ok<*>>(r).value) as JsonObject)["themeMy"]!!.jsonPrimitive.content)
        assertEquals(2, sent.size)
        assertTrue("response_format" in sent[0].second)
        assertFalse("response_format" in sent[1].second)
        assertEquals("gemini-2.5-flash", Json.parseToJsonElement(sent[1].second).jsonObject["model"]!!.jsonPrimitive.content)
    }

    @Test fun errorsAreClassifiedForTheModelChain() = runTest {
        val wire = ChatCompletionsWire(http(), "https://x/v1")
        fun c(status: Int, msg: String) = wire.classifyNow(status, """{"error":{"message":"$msg"}}""", null, "m")
        assertEquals("invalid_api_key", assertIs<Attempt.Fatal>(c(401, "Invalid license")).code)
        assertEquals("no_points", assertIs<Attempt.Fatal>(c(402, "Payment required")).code)
        assertEquals("no_points", assertIs<Attempt.Fatal>(c(429, "Insufficient points")).code)
        assertIs<Attempt.Limited>(c(429, "Too many requests"))
        assertEquals("model_unavailable", assertIs<Attempt.Unavailable>(c(400, "The model gpt-5 is not in your plan")).code)
        assertEquals("model_unavailable", assertIs<Attempt.Unavailable>(c(404, "Not found")).code)
        assertIs<Attempt.Transient>(c(503, "Overloaded"))
        assertEquals("bad_request", assertIs<Attempt.Fatal>(c(400, "messages is required")).code)
        // Only a missing or refused model goes to the next one; an error that merely names "model" does not.
        assertEquals("bad_request", assertIs<Attempt.Fatal>(c(400, "Invalid value for temperature: this model takes 0 to 2")).code)
        // A text model that cannot hear audio is not missing: no_audio puts it last in the Transcribe chain only.
        assertEquals("no_audio", assertIs<Attempt.Unavailable>(c(400, "This model does not support audio input")).code)
        assertEquals("no_audio", assertIs<Attempt.Unavailable>(c(422, "Invalid content type: input_audio is not supported by this model")).code)
        assertEquals("no_audio", assertIs<Attempt.Unavailable>(c(400, "This model doesn't accept the audio modality")).code)
        assertEquals("model_unavailable", assertIs<Attempt.Unavailable>(c(400, "The model gpt-9 is not supported")).code)
        // A bare "does not support" (an extra, a value) is not a missing model.
        assertEquals("bad_request", assertIs<Attempt.Fatal>(c(400, "This endpoint does not support streaming here")).code)
        // Too long for the context window: every model gets the same request, so it is not passed on.
        assertEquals("too_big", assertIs<Attempt.Fatal>(c(400, "This model's maximum context length is 128000 tokens")).code)
        assertEquals("too_big", assertIs<Attempt.Fatal>(wire.classifyNow(400, """{"error":{"code":"context_length_exceeded","message":"x"}}""", null, "m")).code)
        // A per-minute limit is waited for even when it says quota; a used-up plan is not; a 403 about permissions is not points.
        assertIs<Attempt.Limited>(c(429, "Rate limit reached: requests per minute quota"))
        assertEquals("no_points", assertIs<Attempt.Fatal>(c(429, "You exceeded your current quota, please check your plan")).code)
        assertEquals("permission_denied", assertIs<Attempt.Fatal>(c(403, "Insufficient permissions for this resource")).code)
        assertEquals("Chatbox AI: Invalid license", assertIs<Attempt.Fatal>(c(401, "Invalid license")).msg)
        assertEquals("blocked", assertIs<Attempt.Fatal>(wire.classifyNow(200, """{"choices":[{"message":{"content":""},"finish_reason":"content_filter"}]}""", null, "m")).code)
        assertIs<Attempt.Transient>(wire.classifyNow(200, answer("not json at all"), null, "m"))
        // Cut off at the output limit = Fatal output_truncated (the caller splits the request), not a retry.
        fun cut(content: String) = """{"choices":[{"message":{"content":${JsonPrimitive(content)}},"finish_reason":"length"}]}"""
        assertEquals(AiCodes.OUTPUT_TRUNCATED, assertIs<Attempt.Fatal>(wire.classifyNow(200, cut("""{"segments":[{"scene":1,"""), null, "m")).code)
        assertEquals(AiCodes.OUTPUT_TRUNCATED, assertIs<Attempt.Fatal>(wire.classifyNow(200, cut(""), null, "m")).code)
        val reasoned = """{"choices":[{"message":{"content":"{}"},"finish_reason":"stop"}],""" +
            """"usage":{"prompt_tokens":4,"completion_tokens":9,"completion_tokens_details":{"reasoning_tokens":6}}}"""
        assertEquals(6, assertIs<Attempt.Success<*>>(wire.classifyNow(200, reasoned, null, "m")).thoughtTokens)
    }

    @Test fun aBusyFirstModelFallsToTheNext() = runTest {
        val r = text(429 to """{"error":{"message":"Too many requests"}}""", 200 to answer("""{"themeMy":"y"}""")).json("p", schema)
        // A 429 without Retry-After goes to the next candidate.
        assertEquals("gpt-5-mini", assertIs<AiResult.Ok<*>>(r).usage!!.model)
    }

    @Test fun transcribeSendsTheSoundAsInputAudioWithItsFormat() = runTest {
        val reply = answer("""{"scenes":[{"scene":1,"lines":[{"start":0.5,"end":1.5,"text":"Hello"}]}]}""")
        val client = http(200 to reply)
        val provider = GeminiTranscribeProvider(client, { "LIC" }, listOf("gemini-2.5-flash"), wire = ChatCompletionsWire(client, "https://ai.chatboxai.app/v1"))
        val r = provider.transcribeScenes(byteArrayOf(1, 2, 3), "audio/mp4", listOf(SceneSpan(0, 2_000)), "en")
        assertEquals("Hello", assertIs<AiResult.Ok<List<List<io.github.alalkipgen.autoflow.ai.TranscriptSegment>>>>(r).value.single().single().text)
        val parts = Json.parseToJsonElement(sent.single().second).jsonObject["messages"]!!.jsonArray[0].jsonObject["content"]!!.jsonArray
        val audio = parts[0].jsonObject["input_audio"]!!.jsonObject
        assertEquals("AQID", audio["data"]!!.jsonPrimitive.content)
        assertEquals("m4a", audio["format"]!!.jsonPrimitive.content)
        assertEquals("text", parts[1].jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("wav", ChatCompletionsWire.audioFormat("audio/wav"))
        assertEquals("mp3", ChatCompletionsWire.audioFormat("audio/mpeg"))
    }

    @Test fun readBackSendsEveryClipBetweenItsMarkersAndTheSchemaAfterThePrompt() = runTest {
        val client = http(200 to answer("""{"clips":[{"n":1,"text":"က"},{"n":2,"text":"ခ"}]}"""))
        val provider = GeminiTranscribeProvider(client, { "LIC" }, listOf("gemini-2.5-flash"), wire = ChatCompletionsWire(client, "https://ai.chatboxai.app/v1"))
        val r = provider.readClips(listOf(io.github.alalkipgen.autoflow.ai.ReadClip(1, byteArrayOf(1, 2, 3)), io.github.alalkipgen.autoflow.ai.ReadClip(2, byteArrayOf(4), "audio/mpeg")), "my")
        assertEquals(2, assertIs<AiResult.Ok<kotlinx.serialization.json.JsonElement>>(r).value.jsonObject["clips"]!!.jsonArray.size)
        val parts = Json.parseToJsonElement(sent.single().second).jsonObject["messages"]!!.jsonArray[0].jsonObject["content"]!!.jsonArray
        assertEquals(listOf("text", "input_audio", "text", "text", "input_audio", "text", "text"), parts.map { it.jsonObject["type"]!!.jsonPrimitive.content })
        assertEquals("--- START OF CLIP 2 ---", parts[3].jsonObject["text"]!!.jsonPrimitive.content)
        assertEquals("mp3", parts[4].jsonObject["input_audio"]!!.jsonObject["format"]!!.jsonPrimitive.content)
        val prompt = parts.last().jsonObject["text"]!!.jsonPrimitive.content
        assertTrue("Burmese" in prompt && prompt.endsWith(GeminiTranscribeProvider.CLIPS_SCHEMA.json.toString()), prompt)
        assertEquals("--- END OF CLIP 1 ---", parts[2].jsonObject["text"]!!.jsonPrimitive.content, "only the last text carries the schema")
    }

    private class Host(var text: String, var transcribe: String = AiService.GEMINI) : AiHost {
        var textModel: String? = null
        var effort: String? = null
        override suspend fun apiKey() = "gemini-key"
        override suspend fun chatboxKey() = "LIC"
        override fun textService() = text
        override fun transcribeService() = transcribe
        override fun chatboxTextModel() = textModel
        override fun chatboxEffort() = effort
        override fun copyToClipboard(text: String) {}
        override fun openUrl(url: String) {}
    }

    @Test fun settingsChooseTheServicePerCall() = runTest {
        val gemini = """{"candidates":[{"content":{"parts":[{"text":"{\"themeMy\":\"g\"}"}]}}]}"""
        val client = HttpClient(MockEngine) {
            engine {
                dispatcher = StandardTestDispatcher(testScheduler)
                addHandler { req ->
                    sent += req.url.toString() to ""
                    respond(if ("chatboxai" in req.url.host) answer("""{"themeMy":"c"}""") else gemini, headers = headersOf(HttpHeaders.ContentType, "application/json"))
                }
            }
        }
        val config = ModelConfig(text = TextModels(listOf("gemini-3.5-flash")),
            chatbox = ChatboxConfig("https://ai.chatboxai.app/v1", listOf("gemini-2.5-flash"), listOf("gemini-2.5-flash")))
        val host = Host(AiService.GEMINI)
        val registry = ProviderRegistry(host, config, http = lazy { client })
        assertEquals("gemini-3.5-flash", assertIs<AiResult.Ok<*>>(registry.text.json("p", schema)).usage!!.model)
        assertEquals("Gemini", registry.text.service)
        host.text = AiService.CHATBOX
        // The job cards name who answers: text now Chatbox AI, Transcribe still Gemini.
        assertEquals("Chatbox AI", registry.text.service)
        assertEquals("Gemini", registry.transcribe.service)
        assertEquals("gemini-2.5-flash", assertIs<AiResult.Ok<*>>(registry.text.json("p", schema)).usage!!.model)
        assertTrue("chatboxai" in sent.last().first)
        assertIs<AiResult.Ok<Unit>>(registry.testChatboxKey())
        // The model picked in Settings answers first, also for Test.
        host.textModel = "gpt-6-luna"
        assertEquals("gpt-6-luna", assertIs<AiResult.Ok<*>>(registry.text.json("p", schema)).usage!!.model)
        assertEquals("gpt-6-luna", assertIs<AiResult.Ok<Unit>>(registry.testChatboxKey()).usage!!.model)
        // A model Chatbox AI does not offer goes last only in the Chatbox AI chains, never in Gemini's.
        registry.chatboxTextRetired.retire("gemini-3.5-flash")
        assertEquals(emptySet(), registry.retired.ids.value)
        assertEquals(emptySet(), registry.chatboxTranscribeRetired.ids.value)
        assertTrue(registry.retired !== registry.chatboxTextRetired)
        registry.close()
    }

    /** Check everything's Transcribe check: one second of 16 kHz silence as a WAV to the Transcribe model, with the license key. */
    @OptIn(kotlin.io.encoding.ExperimentalEncodingApi::class)
    @Test fun theTranscribeCheckSendsOneSecondOfSilenceToTheTranscribeModel() = runTest {
        val client = http(200 to answer("""{"segments":[]}"""))
        val config = ModelConfig(text = TextModels(listOf("gemini-3.5-flash")),
            chatbox = ChatboxConfig("https://ai.chatboxai.app/v1", listOf("gpt-6-luna"), listOf("gemini-2.5-flash")))
        val registry = ProviderRegistry(Host(AiService.GEMINI, AiService.CHATBOX), config, http = lazy { client })
        assertEquals("gemini-2.5-flash", assertIs<AiResult.Ok<Unit>>(registry.testChatboxTranscribe()).usage!!.model)
        val (url, body) = sent.single()
        assertTrue("ai.chatboxai.app" in url, url)
        assertEquals("Bearer LIC", auth.single())
        val audio = Json.parseToJsonElement(body).jsonObject["messages"]!!.jsonArray[0].jsonObject["content"]!!.jsonArray
            .first { it.jsonObject["type"]!!.jsonPrimitive.content == "input_audio" }.jsonObject["input_audio"]!!.jsonObject
        assertEquals("wav", audio["format"]!!.jsonPrimitive.content)
        assertEquals(44 + 2 * ProviderRegistry.TRANSCRIBE_TEST_RATE, kotlin.io.encoding.Base64.decode(audio["data"]!!.jsonPrimitive.content).size)
        registry.close()
    }

    /** "Does not support audio" moves a model last in the Transcribe chain only: the user's text model stays first. */
    @Test fun anAudioRefusalNeverReordersTheTextChain() = runTest {
        val segments = answer("""{"segments":[]}""")
        val client = http(
            400 to """{"error":{"message":"This model does not support audio input"}}""",
            200 to segments,
            200 to answer("""{"themeMy":"t"}"""),
            200 to segments,
        )
        val config = ModelConfig(text = TextModels(listOf("gemini-3.5-flash")),
            chatbox = ChatboxConfig("https://ai.chatboxai.app/v1", listOf("gpt-6-luna"), listOf("gpt-6-luna", "gemini-2.5-flash")))
        val registry = ProviderRegistry(Host(AiService.CHATBOX, AiService.CHATBOX), config, http = lazy { client })
        fun model(i: Int) = Json.parseToJsonElement(sent[i].second).jsonObject["model"]!!.jsonPrimitive.content
        assertEquals("gemini-2.5-flash", assertIs<AiResult.Ok<Unit>>(registry.testChatboxTranscribe()).usage!!.model)
        assertEquals(setOf("gpt-6-luna"), registry.chatboxTranscribeRetired.ids.value)
        assertEquals(emptySet(), registry.chatboxTextRetired.ids.value)
        assertEquals("gpt-6-luna", assertIs<AiResult.Ok<*>>(registry.text.json("p", schema)).usage!!.model)
        assertEquals("gpt-6-luna", model(2))
        // The next Transcribe call starts with the model that can hear.
        assertIs<AiResult.Ok<Unit>>(registry.testChatboxTranscribe())
        assertEquals("gemini-2.5-flash", model(3))
        registry.close()
    }

    /** Chatbox AI's own error answers (`error.detail`) are shown, and a refused model goes to the next one. */
    @Test fun chatboxErrorDetailsAreShownAndARefusedModelFallsToTheNext() = runTest {
        val wire = ChatCompletionsWire(http(), "https://x/v1")
        fun c(status: Int, error: String) = wire.classifyNow(status, """{"error":$error}""", null, "m")
        val license = assertIs<Attempt.Fatal>(c(401, """{"code":"license_not_found","detail":"The license key you entered does not exist.","status":401,"title":"License Not Found"}"""))
        assertEquals("invalid_api_key", license.code)
        assertEquals("Chatbox AI: The license key you entered does not exist.", license.msg)
        val gone = assertIs<Attempt.Unavailable>(c(400, """{"code":"model_not_found","detail":"gemini-2.5-flash is not available","title":"Bad Request"}"""))
        assertEquals("model_unavailable", gone.code)
        assertEquals("Chatbox AI: gemini-2.5-flash is not available", gone.msg)
        assertEquals("Chatbox AI: Bad Request", assertIs<Attempt.Fatal>(c(400, """{"code":"invalid_request","title":"Bad Request"}""")).msg)
        assertEquals("Chatbox AI: HTTP 400 from Chatbox AI", assertIs<Attempt.Fatal>(wire.classifyNow(400, "", null, "m")).msg)

        val r = text(400 to """{"error":{"code":"model_not_found","detail":"Unknown model"}}""", 200 to answer("""{"themeMy":"z"}""")).json("p", schema)
        assertEquals("gpt-5-mini", assertIs<AiResult.Ok<*>>(r).usage!!.model)
    }

    /** Effort goes as `reasoning_effort`; a model that refuses it gets the request once more without it. */
    @Test fun effortGoesAsReasoningEffortAndARefusedEffortIsSentOnceMoreWithoutIt() = runTest {
        val client = http(
            400 to """{"error":{"message":"Unsupported parameter: 'reasoning_effort' is not supported with this model."}}""",
            400 to """{"error":{"message":"Unsupported parameter: response_format"}}""",
            200 to answer("""{"themeMy":"e"}"""),
        )
        var effort: String? = "High"
        val provider = GeminiTextProvider(client, { "LIC" }, listOf("gemini-3.8-flash"), wire = ChatCompletionsWire(client, "https://ai.chatboxai.app/v1", effort = { effort }))
        assertEquals("e", ((assertIs<AiResult.Ok<*>>(provider.json("p", schema)).value) as JsonObject)["themeMy"]!!.jsonPrimitive.content)
        val bodies = sent.map { Json.parseToJsonElement(it.second).jsonObject }
        assertEquals(3, bodies.size)
        assertEquals("high", bodies[0]["reasoning_effort"]!!.jsonPrimitive.content)
        assertFalse("reasoning_effort" in bodies[1])
        assertTrue("response_format" in bodies[1])
        assertFalse("reasoning_effort" in bodies[2] || "response_format" in bodies[2])
        assertTrue(bodies.all { it["model"]!!.jsonPrimitive.content == "gemini-3.8-flash" })

        sent.clear()
        effort = "max"
        provider.json("p", schema)
        assertFalse("reasoning_effort" in Json.parseToJsonElement(sent.first().second).jsonObject, "only low / medium / high are sent")
    }

    /** A refused extra is asked once per session and model: the next calls leave it out from the first request. 422 = 400. */
    @Test fun refusedExtrasAreAskedOncePerSessionAndModel() = runTest {
        val client = http(
            422 to """{"error":{"message":"Unprocessable: reasoning_effort is not supported for this model"}}""",
            400 to """{"error":{"message":"Unsupported parameter: response_format"}}""",
            200 to answer("""{"themeMy":"a"}"""),
        )
        val wire = ChatCompletionsWire(client, "https://ai.chatboxai.app/v1", effort = { "medium" })
        val provider = GeminiTextProvider(client, { "LIC" }, listOf("gemini-3.8-flash"), wire = wire)
        assertIs<AiResult.Ok<*>>(provider.json("p", schema))
        assertEquals(3, sent.size)
        assertEquals(setOf(ChatCompletionsWire.EXTRA_EFFORT, ChatCompletionsWire.EXTRA_JSON), wire.refusedExtras("gemini-3.8-flash"))
        assertEquals("a", ((assertIs<AiResult.Ok<*>>(provider.json("q", schema)).value) as JsonObject)["themeMy"]!!.jsonPrimitive.content)
        val body = Json.parseToJsonElement(sent.drop(3).single().second).jsonObject
        assertFalse("reasoning_effort" in body || "response_format" in body, "refused extras are not asked again")
        // Another model has refused nothing yet.
        assertEquals(emptySet(), wire.refusedExtras("gpt-5-mini"))
    }

    /** The model picked in Settings goes first, then models.json's chain, each once. */
    @Test fun thePickedModelGoesFirstThenTheConfigChain() = runTest {
        val client = http(404 to """{"error":{"message":"Not found"}}""")
        var picked: String? = "gpt-6-luna"
        val provider = GeminiTextProvider(client, { "LIC" }, listOf("gemini-2.5-flash", "gpt-5-mini"), ModelChain(RetryPolicy(baseDelayMs = 1)),
            wire = ChatCompletionsWire(client, "https://ai.chatboxai.app/v1"), picked = { picked })
        assertIs<AiResult.Failed>(provider.json("p", schema))
        fun models() = sent.map { Json.parseToJsonElement(it.second).jsonObject["model"]!!.jsonPrimitive.content }
        assertEquals(listOf("gpt-6-luna", "gemini-2.5-flash", "gpt-5-mini"), models())
        sent.clear()
        picked = " gpt-5-mini "
        provider.json("p", schema)
        assertEquals(listOf("gpt-5-mini", "gemini-2.5-flash"), models())
    }

    /** Choose model lists the chat models Chatbox AI offers now (`GET /models`), without image or embedding models. */
    @Test fun modelsListsTheChatModelsChatboxOffersNow() = runTest {
        val got = mutableListOf<Pair<String, String?>>()
        var status = 200
        val client = HttpClient(MockEngine) {
            engine {
                dispatcher = StandardTestDispatcher(testScheduler)
                addHandler { req ->
                    got += req.url.toString() to req.headers[HttpHeaders.Authorization]
                    val body = if (status == 200) {
                        """{"object":"list","data":[""" + listOf("chatboxai-4", "gemini-3.8-flash", "text-embedding-3-small", "gpt-image-2",
                            "gemini-3.1-flash-image", "doubao-seedream-5-5", "gemini-nano-banana-2.1", "deepseek-v4-flash-vision", "gemini-3.8-flash")
                            .joinToString(",") { """{"id":"$it","object":"model","owned_by":"chatbox-ai"}""" } + "]}"
                    } else """{"error":{"code":"license_not_found","detail":"The license key you entered does not exist."}}"""
                    respond(body, HttpStatusCode.fromValue(status), headersOf(HttpHeaders.ContentType, "application/json"))
                }
            }
        }
        val wire = ChatCompletionsWire(client, "https://ai.chatboxai.app/v1/")
        val r = assertIs<AiResult.Ok<List<String>>>(wire.models(" LIC "))
        assertEquals(listOf("chatboxai-4", "gemini-3.8-flash", "deepseek-v4-flash-vision"), r.value)
        assertEquals("https://ai.chatboxai.app/v1/models" to "Bearer LIC", got.single())
        assertIs<AiResult.Ok<List<String>>>(wire.models(null))
        assertEquals(null, got.last().second, "no key, no Authorization header")
        status = 401
        val failed = assertIs<AiResult.Failed>(wire.models("bad"))
        assertEquals("Chatbox AI: The license key you entered does not exist.", failed.msg)
        assertEquals("not_set_up", assertIs<AiResult.Failed>(ChatCompletionsWire(client, " ").models("LIC")).code)
    }

    @Test fun theBundledConfigSetsUpChatbox() {
        val text = java.io.File("../config/models.json").takeIf { it.exists() }?.readText() ?: return
        val c = assertIs<AiResult.Ok<ModelConfig>>(ModelConfig.parse(text)).value.chatbox
        assertTrue(c.available)
        assertEquals("https://ai.chatboxai.app/v1", c.baseUrl)
        assertTrue(c.transcribeModels.isNotEmpty())
    }
}
