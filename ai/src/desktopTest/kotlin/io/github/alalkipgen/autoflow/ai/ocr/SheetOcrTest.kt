package io.github.alalkipgen.autoflow.ai.ocr

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.Usage
import io.github.alalkipgen.autoflow.ai.config.WatchThinking
import io.github.alalkipgen.autoflow.ai.gemini.GeminiOcrProvider
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** One sheet → each strip's text, through the shared answer rules; the Gemini request shape. */
class SheetOcrTest {
    private class Scripted(private vararg val answers: String?) : OcrProvider {
        val asked = mutableListOf<List<Int>>()
        val notes = mutableListOf<String?>()
        override suspend fun readStrips(sheet: ByteArray, mime: String, rows: Int, ask: List<Int>, note: String?): AiResult<JsonElement> {
            asked += ask; notes += note
            val answer = answers[minOf(asked.size - 1, answers.lastIndex)] ?: return AiResult.Failed("http_503", "busy")
            return AiResult.Ok(Json.parseToJsonElement(answer), Usage("m", promptTokens = 600, outputTokens = 40))
        }
    }

    @Test
    fun everyStripOnceAnEmptyTextIsNoSubtitle() = runTest {
        val p = Scripted("""{"strips":[{"n":1,"text":""},{"n":2,"text":"You're a jerk, Thom."},{"n":3,"text":"Look Celia,\nwe have to"}]}""")
        val r = assertIs<AiResult.Ok<SheetOcr.Outcome>>(SheetOcr(p).read(byteArrayOf(1), 3)).value
        assertEquals(mapOf(1 to "", 2 to "You're a jerk, Thom.", 3 to "Look Celia,\nwe have to"), r.texts)
        assertTrue(r.unresolved.isEmpty())
        assertEquals(listOf(listOf(1, 2, 3)), p.asked)
        assertEquals(1, r.requests)
    }

    @Test
    fun aRepairAsksOnlyTheMissingStripsAndNothingIsInvented() = runTest {
        val p = Scripted("""{"strips":[{"n":1,"text":"A"},{"n":3},{"n":9,"text":"x"}]}""", """{"strips":[{"n":2,"text":""}]}""", """{"strips":[]}""")
        val r = assertIs<AiResult.Ok<SheetOcr.Outcome>>(SheetOcr(p).read(byteArrayOf(1), 3)).value
        assertEquals(listOf(listOf(1, 2, 3), listOf(2, 3), listOf(3)), p.asked)
        assertTrue("only for these ids: 2, 3" in p.notes[1]!!, p.notes[1])
        assertEquals(mapOf(1 to "A", 2 to ""), r.texts)
        assertEquals(setOf(3), r.unresolved.keys, "a strip without a text field stays unresolved")
        assertEquals(1_800, r.usage?.promptTokens)
        assertIs<AiResult.Failed>(SheetOcr(Scripted(null)).read(byteArrayOf(1), 3), "a failed first request is returned as it is")
    }

    @Test
    fun theGeminiRequestIsThePictureThenThePromptAtTemperatureZero() = runTest {
        val requests = mutableListOf<HttpRequestData>()
        val reply = buildJsonObject {
            put("candidates", buildJsonArray { add(buildJsonObject {
                put("content", buildJsonObject { put("parts", buildJsonArray { add(buildJsonObject { put("text", """{"strips":[{"n":2,"text":"Hi"}]}""") }) }) })
                put("finishReason", "STOP")
            }) })
            put("usageMetadata", buildJsonObject { put("promptTokenCount", 700); put("candidatesTokenCount", 20) })
        }.toString()
        val provider = GeminiOcrProvider(
            http = HttpClient(MockEngine) {
                engine {
                    dispatcher = StandardTestDispatcher(testScheduler)
                    addHandler { req -> requests += req; respond(reply, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json")) }
                }
            },
            apiKey = { "k" }, candidates = listOf("gemini-3.5-flash"), thinking = { WatchThinking.Level("minimal") },
        )
        val r = assertIs<AiResult.Ok<JsonElement>>(provider.readStrips(byteArrayOf(9, 8), "image/jpeg", 10, listOf(2), "again"))
        assertEquals("minimal", r.usage?.thinking)
        val body = Json.parseToJsonElement((requests.single().body as TextContent).text).jsonObject
        val parts = body.getValue("contents").jsonArray[0].jsonObject.getValue("parts").jsonArray
        assertEquals("image/jpeg", parts[0].jsonObject.getValue("inlineData").jsonObject.getValue("mimeType").jsonPrimitive.content)
        assertContentEquals(byteArrayOf(9, 8), Base64.decode(parts[0].jsonObject.getValue("inlineData").jsonObject.getValue("data").jsonPrimitive.content))
        val prompt = parts[1].jsonObject.getValue("text").jsonPrimitive.content
        assertTrue("stacks 10 strips" in prompt && "do not translate" in prompt && "Answer for strips: 2." in prompt && prompt.endsWith("again"), prompt)
        val config = body.getValue("generationConfig").jsonObject
        assertEquals(SheetOcr.SCHEMA.json, config.getValue("responseJsonSchema"))
        assertEquals("0.0", config.getValue("temperature").jsonPrimitive.content)
        assertEquals("minimal", config.getValue("thinkingConfig").jsonObject.getValue("thinkingLevel").jsonPrimitive.content)
        assertTrue("mediaResolution" !in config, "the service's own resolution for pictures")
        assertIs<AiResult.Failed>(provider.readStrips(ByteArray(0), "image/jpeg", 10, listOf(1), null))
        assertEquals(1, requests.size, "an empty picture is not sent")
    }

    /** A busy model asked again gets the same body: the sheet is base64-encoded once a thinking level, not once an attempt. */
    @Test
    fun theSheetIsEncodedOnceForEachThinkingLevel() = runTest {
        var built = 0
        var posts = 0
        val wire = object : io.github.alalkipgen.autoflow.ai.retry.JsonWire {
            override val noKey = "no key"
            override fun body(prompt: String, schema: io.github.alalkipgen.autoflow.ai.JsonSchema, system: String?, temperature: Double?,
                media: Pair<String, ByteArray>?) = error("not used")
            override fun partsBody(parts: List<io.github.alalkipgen.autoflow.ai.retry.WirePart>, schema: io.github.alalkipgen.autoflow.ai.JsonSchema,
                system: String?, temperature: Double?, mediaResolution: String?) = error("not used")
            override fun partsBody(parts: List<io.github.alalkipgen.autoflow.ai.retry.WirePart>, schema: io.github.alalkipgen.autoflow.ai.JsonSchema,
                system: String?, temperature: Double?, mediaResolution: String?, thinking: WatchThinking?): String { built++; return "body $thinking" }
            override suspend fun post(model: String, key: String, body: String): io.github.alalkipgen.autoflow.ai.retry.Attempt<JsonElement> =
                if (++posts < 3) io.github.alalkipgen.autoflow.ai.retry.Attempt.Transient("http_503", "busy")
                else io.github.alalkipgen.autoflow.ai.retry.Attempt.Success(Json.parseToJsonElement("""{"strips":[]}"""))
        }
        val provider = GeminiOcrProvider(HttpClient(MockEngine) { engine { addHandler { error("no HTTP here") } } }, apiKey = { "k" },
            candidates = listOf("gemini-3.5-flash"), wire = wire, thinking = { WatchThinking.Level("minimal") })
        assertIs<AiResult.Ok<JsonElement>>(provider.readStrips(byteArrayOf(9, 8), "image/jpeg", 10, listOf(2), null))
        assertEquals(3, posts)
        assertEquals(1, built, "three attempts, one body")
    }
}
