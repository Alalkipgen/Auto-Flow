package io.github.alalkipgen.autoflow.ai.gemini

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.JsonSchema
import io.github.alalkipgen.autoflow.ai.config.WatchLevers
import io.github.alalkipgen.autoflow.ai.config.WatchModels
import io.github.alalkipgen.autoflow.ai.config.WatchThinking
import io.github.alalkipgen.autoflow.ai.files.FileState
import io.github.alalkipgen.autoflow.ai.files.RemoteFile
import io.github.alalkipgen.autoflow.ai.retry.ModelChain
import io.github.alalkipgen.autoflow.ai.retry.WirePart
import io.github.alalkipgen.autoflow.ai.watch.BeatLedgerPass
import io.github.alalkipgen.autoflow.core.watch.BeatWindow
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.Headers
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

/** P13-0b T1 (D-180): the thinking switch — off sends the watch request as before, on asks each model for its own setting. */
class GeminiWatchThinkingTest {
    private val sent = mutableListOf<Pair<String, String>>()
    private val ref = WirePart.FileRef("video/mp4", "https://x/files/v1", 100_000, 155_000, 1.0)
    private val schema = JsonSchema(Json.parseToJsonElement("""{"type":"object"}""").jsonObject)
    private val before = GeminiWire.request(listOf(ref, WirePart.Text("Beats?")), schema, null, null, WatchModels.LOW).toString()

    private fun ok(text: String, thoughts: Int = 120) =
        """{"candidates":[{"content":{"parts":[{"text":${JsonPrimitive(text)}}]},"finishReason":"STOP"}],
           "usageMetadata":{"promptTokenCount":5000,"candidatesTokenCount":600,"thoughtsTokenCount":$thoughts,
             "promptTokensDetails":[{"modality":"TEXT","tokenCount":600},{"modality":"VIDEO","tokenCount":3630},{"modality":"AUDIO","tokenCount":770}]}}"""

    /** Answers in turn; a model in [missing] answers 404 (the chain goes on to the next model). */
    private fun TestScope.provider(candidates: List<String>, thinking: ((String) -> WatchThinking)?, answers: List<String>, missing: Set<String> = emptySet()): GeminiWatchProvider {
        var n = 0
        val http = HttpClient(MockEngine) {
            engine {
                dispatcher = StandardTestDispatcher(testScheduler)
                addHandler { req ->
                    val model = req.url.encodedPath.substringAfterLast("/models/").substringBefore(":")
                    sent += model to (req.body as TextContent).text
                    val json = Headers.build { append("Content-Type", "application/json") }
                    if (model in missing) respond("""{"error":{"code":404,"message":"model not found"}}""", HttpStatusCode.NotFound, json)
                    else respond(ok(answers[n++.coerceAtMost(answers.size - 1)]), HttpStatusCode.OK, json)
                }
            }
        }
        return GeminiWatchProvider(http, { "k" }, candidates, ModelChain(), WatchModels.LOW, thinking = thinking)
    }

    private fun on(vararg settings: Pair<String, String>) = WatchModels(levers = WatchLevers(thinking = true), thinking = mapOf(*settings)).thinkingByModel

    private fun config(body: String) = Json.parseToJsonElement(body).jsonObject.getValue("generationConfig").jsonObject

    private fun withoutThinking(body: String) = JsonObject(Json.parseToJsonElement(body).jsonObject.toMutableMap().also {
        it["generationConfig"] = JsonObject(config(body) - "thinkingConfig")
    }).toString()

    @Test
    fun switchedOffTheWatchRequestIsExactlyAsBefore() = runTest {
        assertNull(WatchModels(thinking = mapOf("m1" to "minimal")).thinkingByModel, "settings without the switch send nothing")
        val r = assertIs<AiResult.Ok<*>>(provider(listOf("m1"), null, listOf("{}")).watch(ref, "Beats?", schema, null))
        assertEquals(before, sent.single().second)
        assertTrue("thinkingConfig" !in config(sent.single().second))
        assertNull(r.usage?.thinking)
        assertEquals(120, r.usage?.thoughtTokens)
        assertEquals(mapOf("TEXT" to 600, "VIDEO" to 3_630, "AUDIO" to 770), r.usage?.promptByModality, "P13-0b T4a: the prompt by modality")
    }

    @Test
    fun switchedOnEachModelIsAskedForItsOwnSettingAndTheAnswerRecordsIt() = runTest {
        val r = assertIs<AiResult.Ok<*>>(provider(listOf("m1"), on("m1" to "minimal"), listOf("{}")).watch(ref, "Beats?", schema, null))
        val body = sent.single().second
        assertEquals("""{"thinkingLevel":"minimal"}""", config(body).getValue("thinkingConfig").toString())
        assertEquals(before, withoutThinking(body), "only thinkingConfig is added")
        assertEquals("minimal", r.usage?.thinking)
        assertEquals("m1", r.usage?.model)
    }

    @Test
    fun aModelWithoutASettingGetsNothingAndAFallbackGetsItsOwn() = runTest {
        val unlisted = assertIs<AiResult.Ok<*>>(provider(listOf("m9"), on("m1" to "minimal"), listOf("{}")).watch(ref, "Beats?", schema, null))
        assertEquals(before, sent.single().second)
        assertEquals(WatchThinking.NONE, unlisted.usage?.thinking)
        sent.clear()
        val r = assertIs<AiResult.Ok<*>>(provider(listOf("m1", "m2"), on("m1" to "minimal", "m2" to "budget:0"), listOf("{}"), missing = setOf("m1"))
            .watch(ref, "Beats?", schema, null))
        assertEquals(listOf("m1", "m2"), sent.map { it.first })
        assertEquals("""{"thinkingLevel":"minimal"}""", config(sent[0].second).getValue("thinkingConfig").toString())
        assertEquals("""{"thinkingBudget":0}""", config(sent[1].second).getValue("thinkingConfig").toString())
        assertEquals("m2" to "budget:0", r.usage?.model to r.usage?.thinking)
    }

    @Test
    fun aWindowRecordsEachRequestWithItsThinkingAndTokens() = runTest {
        fun beat(n: Int, start: Double, end: Double) =
            """{"n":$n,"start":$start,"end":$end,"type":"VISUAL","visualMy":"လူတစ်ယောက် လမ်းလျှောက်သည်","dialogue":"","castIds":[],"importance":3}"""
        val answers = listOf("""{"beats":[${beat(1, 101.0, 108.0)},${beat(2, 150.0, 160.0)}]}""", """{"beats":[${beat(2, 148.0, 154.0)}]}""")
        val video = RemoteFile("files/v1", "https://x/files/v1", "video/mp4", 9_000_000, FileState.ACTIVE)
        val r = assertIs<AiResult.Ok<BeatLedgerPass.Outcome>>(
            BeatLedgerPass(provider(listOf("m1"), on("m1" to "low"), answers)).run(video, BeatWindow(2, 100_000, 155_000), 1.0),
        ).value
        assertEquals(2, r.requests)
        assertEquals(listOf(0, 1), r.calls.map { it.round })
        assertEquals(listOf("low", "low"), r.calls.map { it.usage?.thinking })
        assertEquals(listOf(120, 120), r.calls.map { it.usage?.thoughtTokens })
        assertEquals(240, r.usage?.thoughtTokens)
        assertTrue(sent.all { "\"thinkingLevel\":\"low\"" in it.second })
    }

    @Test
    fun aRepairWithoutTheVideoIsTextOnlyWithTheModelsThinking() = runTest {
        // P13-0b T2: no fileData and no media resolution; the same models and thinking setting as a watch request.
        val r = assertIs<AiResult.Ok<*>>(provider(listOf("m1"), on("m1" to "minimal"), listOf("{}")).ask("Fix beat 2.", schema, null))
        val body = sent.single().second
        assertEquals(GeminiWire.request(listOf(WirePart.Text("Fix beat 2.")), schema, null, null).toString(), withoutThinking(body))
        assertEquals("""{"thinkingLevel":"minimal"}""", config(body).getValue("thinkingConfig").toString())
        assertEquals("minimal", r.usage?.thinking)
    }

    @Test
    fun aSettingIsALevelABudgetOrNothingNeverAGuess() {
        assertEquals(WatchThinking.Level("minimal"), WatchThinking.parse("minimal"))
        assertEquals(WatchThinking.Level("low"), WatchThinking.parse(" LOW "))
        assertEquals(WatchThinking.Budget(0), WatchThinking.parse("budget:0"))
        assertEquals(WatchThinking.Budget(-1), WatchThinking.parse("budget:-1"))
        assertEquals("budget:512", WatchThinking.parse("budget: 512").label)
        listOf(null, "", "none", "NONE", "budget:", "budget:x", "budget:-2", "high-ish", "2").forEach {
            assertEquals(WatchThinking.Default, WatchThinking.parse(it), "$it")
        }
    }
}
