package io.github.alalkipgen.autoflow.ai.gemini

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.SceneSpan
import io.github.alalkipgen.autoflow.ai.Transcript
import io.github.alalkipgen.autoflow.ai.TranscriptSegment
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
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.long
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

class GeminiTranscribeProviderTest {
    private val requests = mutableListOf<HttpRequestData>()
    private val lines = listOf("မိုးတွေရွာ", "ည", "မိုးတွေရွာ")

    /** A 200 answer whose model text is [json]. */
    private fun answer(json: String) = buildJsonObject {
        put("candidates", buildJsonArray {
            add(buildJsonObject {
                put("content", buildJsonObject { put("parts", buildJsonArray { add(buildJsonObject { put("text", json) }) }) })
                put("finishReason", "STOP")
            })
        })
        put("usageMetadata", buildJsonObject { put("promptTokenCount", 7_000); put("candidatesTokenCount", 90) })
    }.toString()

    private fun TestScope.provider(vararg replies: String, key: String? = "k",
        thinking: (String) -> io.github.alalkipgen.autoflow.ai.config.WatchThinking = { io.github.alalkipgen.autoflow.ai.config.WatchThinking.Default }) = GeminiTranscribeProvider(
        http = HttpClient(MockEngine) {
            engine {
                dispatcher = StandardTestDispatcher(testScheduler)
                addHandler { req ->
                    requests += req
                    respond(replies[minOf(requests.size - 1, replies.lastIndex)], HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
                }
            }
        },
        apiKey = { key },
        candidates = listOf("gemini-3.5-flash", "gemini-flash-latest"),
        thinking = thinking,
    )

    /** Every token count of a transcription reaches its usage, thinking and the cached part too. */
    @Test
    fun aTranscriptionKeepsItsThinkingAndCachedTokens() = runTest {
        val reply = buildJsonObject {
            put("candidates", buildJsonArray {
                add(buildJsonObject {
                    put("content", buildJsonObject { put("parts", buildJsonArray { add(buildJsonObject {
                        put("text", """{"scenes":[{"scene":1,"lines":[{"start":1,"end":2,"text":"a"}]},{"scene":2,"lines":[]}]}""") }) }) })
                    put("finishReason", "STOP")
                })
            })
            put("usageMetadata", buildJsonObject {
                put("promptTokenCount", 7_000); put("candidatesTokenCount", 90); put("thoughtsTokenCount", 1_200); put("cachedContentTokenCount", 4_000)
                put("promptTokensDetails", buildJsonArray { add(buildJsonObject { put("modality", "AUDIO"); put("tokenCount", 6_500) }) })
            })
        }.toString()
        val usage = assertNotNull(assertIs<AiResult.Ok<List<List<TranscriptSegment>>>>(provider(reply).transcribeScenes(byteArrayOf(1), "audio/mp4", spans, "my")).usage)
        assertEquals(listOf(7_000, 90, 1_200, 4_000), listOf(usage.promptTokens, usage.outputTokens, usage.thoughtTokens, usage.cachedTokens))
        assertEquals(mapOf("AUDIO" to 6_500), usage.promptByModality)
        val lyric = answer("""{"lines":[{"line":1,"start":1,"end":2},{"line":2,"start":2,"end":3},{"line":3,"start":3,"end":4}]}""")
            .replace("\"candidatesTokenCount\":90", "\"candidatesTokenCount\":90,\"thoughtsTokenCount\":300")
        assertEquals(300, assertIs<AiResult.Ok<Transcript>>(provider(lyric).transcribe(byteArrayOf(1), "my", "audio/wav", lines)).usage?.thoughtTokens)
    }

    /** Nothing is asked by default (the request as before); a set thinking goes as `thinkingConfig`, per model. */
    @Test
    fun aThinkingSettingGoesWithEachModelsRequest() = runTest {
        val good = answer("""{"scenes":[{"scene":1,"lines":[]},{"scene":2,"lines":[]}]}""")
        provider(good).transcribeScenes(byteArrayOf(1), "audio/mp4", spans, "my")
        val plain = Json.parseToJsonElement((requests.single().body as TextContent).text).jsonObject.getValue("generationConfig").jsonObject
        assertTrue("thinkingConfig" !in plain, "no setting = no thinkingConfig: $plain")
        requests.clear()
        val levels = mapOf("gemini-3.5-flash" to "minimal", "gemini-flash-latest" to "low")
        val partial = answer("""{"lines":[{"line":1,"start":1,"end":2},{"line":2,"start":3,"end":4}]}""")
        val full = answer("""{"lines":[{"line":1,"start":1,"end":2},{"line":2,"start":3,"end":4},{"line":3,"start":5,"end":6}]}""")
        val r = provider(partial, partial, partial, full, thinking = { io.github.alalkipgen.autoflow.ai.config.WatchThinking.Level(levels.getValue(it)) })
            .transcribe(byteArrayOf(1), "my", "audio/wav", lines)
        assertIs<AiResult.Ok<Transcript>>(r)
        val sent = requests.map { req ->
            val body = Json.parseToJsonElement((req.body as TextContent).text).jsonObject
            req.url.encodedPath.substringAfterLast('/').substringBefore(':') to
                body.getValue("generationConfig").jsonObject.getValue("thinkingConfig").jsonObject.getValue("thinkingLevel").jsonPrimitive.content
        }
        assertEquals(listOf("minimal", "low"), sent.map { it.second }.distinct(), "both models asked, each with its own")
        assertTrue(sent.all { (model, level) -> levels[model] == level }, "$sent")
        val parts = Json.parseToJsonElement((requests.first().body as TextContent).text).jsonObject.getValue("contents").jsonArray[0].jsonObject.getValue("parts").jsonArray
        assertTrue("inlineData" in parts[0].jsonObject && "text" in parts[1].jsonObject, "the audio first, then the prompt, as without a setting")
    }

    @Test
    fun readBackSendsEachClipInlineBetweenItsMarkersAndReturnsTheRawAnswer() = runTest {
        val reply = answer("""{"clips":[{"n":2,"text":"ခ"},{"n":1,"text":"က"}]}""")
        val clips = listOf(io.github.alalkipgen.autoflow.ai.ReadClip(1, byteArrayOf(1)), io.github.alalkipgen.autoflow.ai.ReadClip(2, byteArrayOf(2, 2)))
        val r = provider(reply).readClips(clips, "my", note = "Answer again only for these ids: 2.")
        val value = assertIs<AiResult.Ok<kotlinx.serialization.json.JsonElement>>(r).value
        assertEquals("ခ", value.jsonObject.getValue("clips").jsonArray[0].jsonObject.getValue("text").jsonPrimitive.content)
        val body = Json.parseToJsonElement((requests.single().body as TextContent).text).jsonObject
        val parts = body.getValue("contents").jsonArray[0].jsonObject.getValue("parts").jsonArray
        assertEquals("--- START OF CLIP 1 ---", parts[0].jsonObject.getValue("text").jsonPrimitive.content)
        assertContentEquals(byteArrayOf(1), Base64.decode(parts[1].jsonObject.getValue("inlineData").jsonObject.getValue("data").jsonPrimitive.content))
        assertEquals("--- END OF CLIP 1 ---", parts[2].jsonObject.getValue("text").jsonPrimitive.content)
        assertEquals("--- START OF CLIP 2 ---", parts[3].jsonObject.getValue("text").jsonPrimitive.content)
        assertEquals("--- END OF CLIP 2 ---", parts[5].jsonObject.getValue("text").jsonPrimitive.content)
        val prompt = parts[6].jsonObject.getValue("text").jsonPrimitive.content
        assertTrue("Burmese" in prompt && "1, 2." in prompt && prompt.endsWith("Answer again only for these ids: 2."), prompt)
        assertEquals(GeminiTranscribeProvider.CLIPS_SCHEMA.json, body.getValue("generationConfig").jsonObject.getValue("responseJsonSchema"))
        assertIs<AiResult.Failed>(provider(reply).readClips(listOf(io.github.alalkipgen.autoflow.ai.ReadClip(1, ByteArray(0))), "my"))
        assertEquals(1, requests.size, "empty audio is not sent")
    }

    @Test
    fun alignsEveryLineAndSendsTheAudioInline() = runTest {
        val audio = byteArrayOf(82, 73, 70, 70, 1, 2, 3)
        val reply = answer("""{"lines":[{"line":2,"start":4.5,"end":7},{"line":1,"start":1.2,"end":4.0},{"line":3,"start":9,"end":8}]}""")
        val r = provider(reply).transcribe(audio, "my", "audio/wav", lines)
        val t = assertIs<AiResult.Ok<Transcript>>(r).value
        assertEquals(
            listOf(TranscriptSegment(1_200, 4_000, "မိုးတွေရွာ"), TranscriptSegment(4_500, 7_000, "ည"), TranscriptSegment(9_000, 9_000, "မိုးတွေရွာ")),
            t.segments,
            "in line order; an end before the start collapses to the start",
        )
        val body = Json.parseToJsonElement((requests.single().body as TextContent).text).jsonObject
        val parts = body.getValue("contents").jsonArray[0].jsonObject.getValue("parts").jsonArray
        val inline = parts[0].jsonObject.getValue("inlineData").jsonObject
        assertEquals("audio/wav", inline.getValue("mimeType").jsonPrimitive.content)
        assertContentEquals(audio, Base64.decode(inline.getValue("data").jsonPrimitive.content))
        val prompt = parts[1].jsonObject.getValue("text").jsonPrimitive.content
        assertTrue("1. မိုးတွေရွာ\n2. ည\n3. မိုးတွေရွာ" in prompt)
        assertEquals(GeminiTranscribeProvider.LINES_SCHEMA.json, body.getValue("generationConfig").jsonObject.getValue("responseJsonSchema"))
    }

    @Test
    fun aMissingLineFallsBackToTheNextModel() = runTest {
        val partial = answer("""{"lines":[{"line":1,"start":1,"end":2},{"line":2,"start":3,"end":4}]}""")
        val full = answer("""{"lines":[{"line":1,"start":1,"end":2},{"line":2,"start":3,"end":4},{"line":3,"start":5,"end":6}]}""")
        val r = provider(partial, partial, partial, full).transcribe(byteArrayOf(1), "my", "audio/wav", lines)
        val ok = assertIs<AiResult.Ok<Transcript>>(r)
        assertEquals(3, ok.value.segments.size)
        assertTrue(requests.size >= 2)
    }

    @Test
    fun keyAndSizeAreCheckedBeforeSending() = runTest {
        assertEquals("no_api_key", assertIs<AiResult.Failed>(provider(answer("{}"), key = " ").transcribe(byteArrayOf(1), "my")).code)
        val big = ByteArray(GeminiTranscribeProvider.MAX_AUDIO_BYTES + 1)
        assertEquals("audio_too_big", assertIs<AiResult.Failed>(provider(answer("{}")).transcribe(big, "my")).code)
        assertTrue(requests.isEmpty())
    }

    @Test
    fun transcribesSegmentsWithoutLines() {
        val v = Json.parseToJsonElement("""{"segments":[{"text":" b ","start":5,"end":6.25},{"text":"","start":1,"end":2},{"text":"a","start":0.5,"end":2}]}""")
        assertEquals(listOf(TranscriptSegment(500, 2_000, "a"), TranscriptSegment(5_000, 6_250, "b")), GeminiTranscribeProvider.segments(v))
        assertEquals(null, GeminiTranscribeProvider.aligned(JsonPrimitive(1), lines))
    }

    // --- Scene transcription ---------------------------------------------------------------------------------

    private val spans = listOf(SceneSpan(0, 42_480), SceneSpan(42_480, 80_100))

    @Test
    fun scenesModeListsEachSceneInAudioTimeAndReadsLinesPerScene() = runTest {
        val audio = byteArrayOf(0, 0, 0, 24, 102, 116, 121, 112)
        val reply = answer(
            """{"scenes":[{"scene":2,"lines":[{"start":50.5,"end":53,"text":" ဟုတ်လား "},{"start":44,"end":46.2,"text":"Hello"}]},""" +
                """{"scene":1,"lines":[{"start":41.8,"end":42.8,"text":"edge"},{"start":3,"end":2,"text":""}]}]}""",
        )
        val r = provider(reply).transcribeScenes(audio, "audio/mp4", spans, lang = null)
        val perScene = assertIs<AiResult.Ok<List<List<TranscriptSegment>>>>(r).value
        assertEquals(
            listOf(
                listOf(TranscriptSegment(41_800, 42_480, "edge")),
                listOf(TranscriptSegment(44_000, 46_200, "Hello"), TranscriptSegment(50_500, 53_000, "ဟုတ်လား")),
            ),
            perScene,
            "scene order; lines sorted and kept inside their scene; empty text dropped",
        )
        val body = Json.parseToJsonElement((requests.single().body as TextContent).text).jsonObject
        val parts = body.getValue("contents").jsonArray[0].jsonObject.getValue("parts").jsonArray
        val inline = parts[0].jsonObject.getValue("inlineData").jsonObject
        assertEquals("audio/mp4", inline.getValue("mimeType").jsonPrimitive.content)
        assertContentEquals(audio, Base64.decode(inline.getValue("data").jsonPrimitive.content))
        val prompt = parts[1].jsonObject.getValue("text").jsonPrimitive.content
        assertTrue("scene 1: 0.0–42.5 s\nscene 2: 42.5–80.1 s\n" in prompt, prompt)
        assertTrue("do not translate" in prompt)
        assertEquals(GeminiTranscribeProvider.SCENES_SCHEMA.json, body.getValue("generationConfig").jsonObject.getValue("responseJsonSchema"))
    }

    @Test
    fun aMissingSceneIsAskedOnceMoreThenFails() = runTest {
        val missing = answer("""{"scenes":[{"scene":1,"lines":[]}]}""")
        val r = provider(missing).transcribeScenes(byteArrayOf(1), "audio/mp4", spans)
        assertEquals("invalid_scenes", assertIs<AiResult.Failed>(r).code)
        assertEquals(2, requests.size, "retry once, then fail")
    }

    @Test
    fun aLineOutsideItsSceneIsAskedOnceMoreAndASecondGoodAnswerWins() = runTest {
        val outside = answer("""{"scenes":[{"scene":1,"lines":[{"start":60,"end":61,"text":"late"}]},{"scene":2,"lines":[]}]}""")
        val good = answer("""{"scenes":[{"scene":1,"lines":[{"start":1,"end":2,"text":"a"}]},{"scene":2,"lines":[]}]}""")
        val r = provider(outside, good).transcribeScenes(byteArrayOf(1), "audio/mp4", spans)
        assertEquals(listOf(listOf(TranscriptSegment(1_000, 2_000, "a")), emptyList()), assertIs<AiResult.Ok<List<List<TranscriptSegment>>>>(r).value)
        assertEquals(2, requests.size)
    }

    @Test
    fun aFewLinesWhollyOutsideTheirSceneAreDroppedAndAnOverhangingLineIsClipped() = runTest {
        // 1 of 5 lines past its scene (the cost bench's 10-minute chunk) is dropped; the answer is kept.
        val few = answer(
            """{"scenes":[{"scene":1,"lines":[{"start":1,"end":2,"text":"a"},{"start":40,"end":44.5,"text":"b"},""" +
                """{"start":3,"end":4,"text":"c"}]},{"scene":2,"lines":[{"start":50,"end":51,"text":"d"},{"start":95,"end":96,"text":"late"}]}]}""",
        )
        val r = provider(few).transcribeScenes(byteArrayOf(1), "audio/mp4", spans)
        assertEquals(
            listOf(
                listOf(TranscriptSegment(1_000, 2_000, "a"), TranscriptSegment(3_000, 4_000, "c"), TranscriptSegment(40_000, 42_480, "b")),
                listOf(TranscriptSegment(50_000, 51_000, "d")),
            ),
            assertIs<AiResult.Ok<List<List<TranscriptSegment>>>>(r).value,
        )
        assertEquals(1, requests.size)
        // Another time base (scene 2 from 0): most lines lie outside, so the answer is not usable.
        val shifted = Json.parseToJsonElement(
            """{"scenes":[{"scene":1,"lines":[]},{"scene":2,"lines":[{"start":1,"end":2,"text":"x"},{"start":3,"end":4,"text":"y"}]}]}""",
        )
        assertEquals(null, GeminiTranscribeProvider.sceneLines(shifted, spans))
    }

    @Test
    fun clockTimesWithoutTheColonAreReadAsMinutesAndSeconds() = runTest {
        // The cost bench's 10-minute chunk (run 47222736301, gemini-3.5-flash-lite) wrote 1:57.7 as 157.7 and
        // 9:26.1 as 926.1 — past the chunk's 600 s, so the whole answer is read as clock times.
        val answer = Json.parseToJsonElement(checkNotNull(javaClass.getResource("/gemini/transcribe-clock-times-run-47222736301.json")).readText())
        val lines = assertNotNull(GeminiTranscribeProvider.sceneLines(answer, listOf(SceneSpan(0, 600_000)))).single()
        assertEquals(77, lines.size, "every line kept but 4:99.3, which cannot be a clock time")
        assertEquals(TranscriptSegment(5_200, 9_300, "We have main engine start. 4, 3, 2, 1."), lines.first())
        assertEquals(117_700, lines.single { it.text == "Should you be down there?" }.startMs)
        assertEquals(TranscriptSegment(566_100, 567_000, "Could have gone worse."), lines.last())
        assertTrue(lines.all { it.endMs <= 600_000 })

        // Plain seconds: 176 cannot be a clock time (1:76), so reading 250 as 2:50 drops no fewer lines — seconds stay.
        val seconds = Json.parseToJsonElement(
            """{"scenes":[{"scene":1,"lines":[{"start":70,"end":75,"text":"a"},{"start":88,"end":95,"text":"b"},""" +
                """{"start":176,"end":179,"text":"c"},{"start":250,"end":251,"text":"d"}]}]}""",
        )
        assertEquals(listOf("a", "b", "c"), assertNotNull(GeminiTranscribeProvider.sceneLines(seconds, listOf(SceneSpan(0, 200_000)))).single().map { it.text })
    }

    @Test
    fun clockTimesGoToTheSceneTheyFallInNotTheSceneTheirNumberMatches() = runTest {
        // 1:10 written 110.0 and put in scene 3 (100–130 s, as the number reads); 1:55 written 155.0.
        val three = listOf(SceneSpan(0, 50_000), SceneSpan(50_000, 100_000), SceneSpan(100_000, 130_000))
        val answer = Json.parseToJsonElement(
            """{"scenes":[{"scene":1,"lines":[{"start":5,"end":8,"text":"a"}]},{"scene":2,"lines":[]},""" +
                """{"scene":3,"lines":[{"start":110.0,"end":112.0,"text":"b"},{"start":155.0,"end":157.0,"text":"c"}]}]}""",
        )
        assertEquals(
            listOf(listOf(TranscriptSegment(5_000, 8_000, "a")), listOf(TranscriptSegment(70_000, 72_000, "b")), listOf(TranscriptSegment(115_000, 117_000, "c"))),
            GeminiTranscribeProvider.sceneLines(answer, three),
        )

        // The real answer (run 47222736301, 67 scenes in 289 s): asked twice and refused before the clock-time fix; now every line has
        // a scene and "And action!" (2:25.4) is in scene 25, where the film has it (movie 4:53), not in 36 as labelled.
        val run = Json.parseToJsonElement(checkNotNull(javaClass.getResource("/gemini/transcribe-scenes-clock-times-run-47222736301.json")).readText()).jsonObject
        val spans = run.getValue("spans").jsonArray.map { val (a, b) = it.jsonArray.map { v -> v.jsonPrimitive.long }; SceneSpan(a, b) }
        val scenes = assertNotNull(GeminiTranscribeProvider.sceneLines(run.getValue("answer"), spans))
        assertEquals(67, scenes.size)
        assertTrue(scenes.flatten().size >= 42, "at most a quarter of 45 lines dropped: ${scenes.flatten().size}")
        assertEquals(145_400, scenes[24].single { it.text == "And action!" }.startMs)
        assertTrue(scenes[35].none { it.text == "And action!" })
    }

    @Test
    fun scenesModeChecksKeyScenesAndSizeBeforeSending() = runTest {
        assertEquals("no_api_key", assertIs<AiResult.Failed>(provider(answer("{}"), key = "").transcribeScenes(byteArrayOf(1), "audio/mp4", spans)).code)
        assertEquals("no_scenes", assertIs<AiResult.Failed>(provider(answer("{}")).transcribeScenes(byteArrayOf(1), "audio/mp4", emptyList())).code)
        val big = ByteArray(GeminiTranscribeProvider.MAX_AUDIO_BYTES + 1)
        assertEquals("audio_too_big", assertIs<AiResult.Failed>(provider(answer("{}")).transcribeScenes(big, "audio/mp4", spans)).code)
        assertTrue(requests.isEmpty())
        val repeated = Json.parseToJsonElement("""{"scenes":[{"scene":1,"lines":[]},{"scene":1,"lines":[]}]}""")
        assertEquals(null, GeminiTranscribeProvider.sceneLines(repeated, spans), "a repeated scene is not an answer")
    }
}
