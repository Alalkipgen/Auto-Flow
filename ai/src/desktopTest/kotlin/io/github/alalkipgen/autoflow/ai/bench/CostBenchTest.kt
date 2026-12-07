package io.github.alalkipgen.autoflow.ai.bench

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.JsonSchema
import io.github.alalkipgen.autoflow.ai.ReadClip
import io.github.alalkipgen.autoflow.ai.TextProvider
import io.github.alalkipgen.autoflow.ai.TranscribeProvider
import io.github.alalkipgen.autoflow.ai.Transcript
import io.github.alalkipgen.autoflow.ai.Usage
import io.github.alalkipgen.autoflow.core.recap.RecapScene
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

class CostBenchTest {
    private fun usage(model: String, prompt: Int, output: Int, thought: Int = 0, cached: Int = 0, audio: Int? = null) =
        Usage(model, promptTokens = prompt, outputTokens = output, thoughtTokens = thought, cachedTokens = cached,
            promptByModality = audio?.let { mapOf("AUDIO" to it, "TEXT" to prompt - it) })

    private class Answers(val answers: ArrayDeque<AiResult<JsonElement>>) : TextProvider, TranscribeProvider {
        var sent = 0
        override val service: String get() = "Gemini"
        override suspend fun json(prompt: String, schema: JsonSchema, system: String?): AiResult<JsonElement> { sent++; return answers.removeFirst() }
        override suspend fun transcribe(audio: ByteArray, lang: String, mime: String, lines: List<String>): AiResult<Transcript> = error("not used")
        override suspend fun readClips(clips: List<ReadClip>, lang: String, note: String?): AiResult<JsonElement> { sent++; return answers.removeFirst() }
    }

    @Test
    fun theMeterCountsEveryAnswerOfItsStep(): Unit = runBlocking {
        val p = Answers(ArrayDeque(listOf(
            AiResult.Ok(JsonObject(emptyMap()), usage("gemini-3.5-flash", 1_000, 200, thought = 50, cached = 400)),
            AiResult.Failed("http_503", "busy"),
            AiResult.Ok(JsonObject(emptyMap()), usage("gemini-3.5-flash-lite", 2_000, 100, audio = 1_500)),
        )))
        var paced = 0
        val meter = CostMeter(100_000, price = { u -> if (u.model == "gemini-3.5-flash") 0.01 else null }, pace = { paced++ })
        meter.timed(CostBench.TRANSLATE_SUBTITLES) { MeteredText(p, meter).json("a", JsonSchema(JsonObject(emptyMap()))); MeteredText(p, meter).json("b", JsonSchema(JsonObject(emptyMap()))) }
        meter.timed(CostBench.READ_BACK) { MeteredTranscribe(p, meter).readClips(emptyList(), "my"); meter.free(3) }
        val t = meter.use.getValue(CostBench.TRANSLATE_SUBTITLES)
        assertEquals("1 1 1250 400", listOf(t.requests, t.failed, t.tokens, t.cached).joinToString(" "))
        assertEquals(0.01, t.usd)
        val r = meter.use.getValue(CostBench.READ_BACK)
        assertEquals("1 2100 1500 3", listOf(r.requests, r.tokens, r.audio, r.free).joinToString(" "))
        assertEquals(null, r.usd, "a model without a price leaves the price unknown")
        assertEquals(3, paced)
        assertEquals(3_350L, meter.spent)
    }

    @Test
    fun aRequestThatCouldPassTheCapIsNotSent(): Unit = runBlocking {
        val p = Answers(ArrayDeque(List(3) { AiResult.Ok(JsonObject(emptyMap()), usage("m", 3_000, 1_000)) }))
        val meter = CostMeter(cap = 9_000, firstGuess = 5_000)
        meter.timed(CostBench.TRANSCRIBE) { repeat(3) { MeteredText(p, meter).json("x", JsonSchema(JsonObject(emptyMap()))) } }
        // First: 0 + 5 000 ≤ 9 000 → sent (4 000); second: 4 000 + 6 000 > 9 000 → refused, and so is the third.
        assertEquals(1, p.sent)
        assertEquals(listOf(CostBench.TRANSCRIBE, CostBench.TRANSCRIBE), meter.stopped)
        assertIs<AiResult.Failed>(MeteredText(p, meter).json("x", JsonSchema(JsonObject(emptyMap()))))
    }

    @Test
    fun aFlowAddsUpOnlyItsOwnSteps() {
        val use = mapOf(
            CostBench.TRANSCRIBE to StepUse(CostBench.TRANSCRIBE, requests = 1, prompt = 20_000, output = 4_000, ms = 60_000),
            CostBench.TRANSLATE_SUBTITLES to StepUse(CostBench.TRANSLATE_SUBTITLES, requests = 4, prompt = 8_000, output = 6_000, ms = 30_000),
            CostBench.TRANSLATE_DUB to StepUse(CostBench.TRANSLATE_DUB, requests = 5, prompt = 9_000, output = 5_000),
            CostBench.EDGE_DUB to StepUse(CostBench.EDGE_DUB, free = 150, ms = 400_000),
            CostBench.READ_BACK to StepUse(CostBench.READ_BACK, requests = 15, prompt = 18_000, output = 3_000),
        )
        val subtitles = CostBench.total(CostBench.Flow.SUBTITLES, use)
        assertEquals("5 38000 0 90000", listOf(subtitles.requests, subtitles.tokens, subtitles.free, subtitles.ms).joinToString(" "))
        val dub = CostBench.total(CostBench.Flow.DUBBING, use)
        assertEquals("21 59000 150", listOf(dub.requests, dub.tokens, dub.free).joinToString(" "))
        assertEquals(0L, CostBench.total(CostBench.Flow.RECAP, use).tokens, "steps the run did not reach add nothing")
        val md = CostBench.report("2026-12-03", "tos.mov", 600_000, use, 250_000, listOf("a note"))
        assertTrue("| **Dubbing** | 21 | 0 | 59000 |" in md, md)
        assertTrue("| Read back all | 15 |" in md && "- a note" in md && "1 min 30 s" in md, md)
    }

    @Test
    fun recapPicksEveryOtherScene() {
        val scenes = (0 until 5).map { RecapScene(it * 10_000L, (it + 1) * 10_000L) }
        assertEquals(listOf(0L, 20_000L, 40_000L), CostBench.picks(scenes).map { it.startMs })
        assertTrue(CostBench.picks(scenes).all { it.picked })
    }
}
