package io.github.alalkipgen.autoflow.ai.recap

import io.github.alalkipgen.autoflow.ai.AiCodes
import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.JsonSchema
import io.github.alalkipgen.autoflow.ai.TextProvider
import io.github.alalkipgen.autoflow.ai.Usage
import io.github.alalkipgen.autoflow.ai.config.RecapScriptChunking
import io.github.alalkipgen.autoflow.ai.fake.FakeTextProvider
import io.github.alalkipgen.autoflow.core.recap.RecapHookStyle
import io.github.alalkipgen.autoflow.core.recap.RecapStyle
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

/**
 * One Burmese text per picked scene; a wrong count is retried once, then invalid_output.
 * Answers are matched by scene number; long recaps go in parts that carry context, halve when cut off, resume.
 */
class RecapScriptGeneratorTest {
    private class Scripted(vararg replies: String) : TextProvider {
        private val queue = replies.toMutableList()
        val prompts = mutableListOf<String>()
        override suspend fun json(prompt: String, schema: JsonSchema, system: String?): AiResult<JsonElement> {
            prompts += prompt
            return AiResult.Ok(Json.parseToJsonElement(queue.removeAt(0)))
        }
    }

    private val brief = RecapBrief(
        title = "Rain",
        summary = "A boy waits for his friend.",
        style = RecapStyle.COMMENTARY,
        scenes = listOf(SceneBrief(12_000, 16_200, "Where are you?"), SceneBrief(60_000, 70_000)),
    )

    @Test
    fun promptCarriesScenesSummaryDialogueAndStyle() {
        val p = RecapPrompts.prompt(brief)
        assertTrue("2 segment(s)" in p)
        assertTrue("scene 1: 0:00:12-0:00:16 (4 s, at most 15 syllables) — dialogue: Where are you?" in p, p)
        assertTrue("scene 2: 0:01:00-0:01:10 (10 s, at most 38 syllables)\n" in p, p)
        assertTrue("A boy waits for his friend." in p)
        assertTrue("commentary" in p)
    }

    @Test
    fun aWrongCountIsRetriedOnceWithTheError() = runTest {
        val text = Scripted("""{"segments":[{"scene":1,"textMy":"က"}]}""", """{"segments":[{"scene":1,"textMy":" က "},{"scene":2,"textMy":"ခ"}]}""")
        val r = assertIs<AiResult.Ok<List<String>>>(RecapScriptGenerator(text).write(brief))
        assertEquals(listOf("က", "ခ"), r.value)
        assertTrue("expected 2 segments, got 1" in text.prompts[1])
    }

    @Test
    fun twiceInvalidFails() = runTest {
        val text = Scripted("""{"segments":[]}""", """{"segments":[{"scene":1,"textMy":""},{"scene":2,"textMy":"ခ"}]}""")
        val r = assertIs<AiResult.Failed>(RecapScriptGenerator(text).write(brief))
        assertEquals(RecapScriptGenerator.INVALID_OUTPUT, r.code)
    }

    @Test
    fun fakeProviderGivesOneTextPerScene() = runTest {
        val r = assertIs<AiResult.Ok<List<String>>>(RecapScriptGenerator(FakeTextProvider()).write(brief))
        assertEquals(2, r.value.size)
    }
    /** Answers with [reply] per prompt; by default every scene the prompt lists, texts "t<n>". */
    private class Fn(val reply: (prompt: String, calls: Int) -> AiResult<JsonElement> = { p, _ -> Ok(scenes(p)) }) : TextProvider {
        val prompts = mutableListOf<String>()
        override suspend fun json(prompt: String, schema: JsonSchema, system: String?): AiResult<JsonElement> {
            prompts += prompt
            return reply(prompt, prompts.size)
        }

        companion object {
            fun scenes(prompt: String): List<Int> = Regex("""(?m)^scene (\d+):""").findAll(prompt).map { it.groupValues[1].toInt() }.toList()
            fun Ok(scenes: List<Int>, ms: Long = 0): AiResult<JsonElement> = AiResult.Ok(
                Json.parseToJsonElement("""{"segments":[${scenes.joinToString(",") { """{"scene":$it,"textMy":"t$it"}""" }}]}"""),
                if (ms > 0) Usage("m", latencyMs = ms) else null,
            )
        }
    }

    /** [count] scenes of [seconds] each, back to back. */
    private fun long(count: Int, seconds: Int = 100, credit: String = "", hook: RecapHookStyle = RecapHookStyle.DEFAULT) = brief.copy(
        scenes = List(count) { SceneBrief(it * seconds * 1000L, (it + 1) * seconds * 1000L) },
        creditLine = credit,
        hookStyle = hook,
    )

    private val truncated = AiResult.Failed(AiCodes.OUTPUT_TRUNCATED, "cut off")

    @Test
    fun answersAreMatchedBySceneNumberInAnyOrder() = runTest {
        val text = Scripted("""{"segments":[{"scene":2,"textMy":"ခ"},{"scene":1,"textMy":"က"}]}""")
        assertEquals(listOf("က", "ခ"), assertIs<AiResult.Ok<List<String>>>(RecapScriptGenerator(text).write(brief)).value)
        assertEquals(1, text.prompts.size)
    }

    @Test
    fun aDuplicateOrUnknownSceneIsRetriedThenFails() = runTest {
        val text = Scripted("""{"segments":[{"scene":1,"textMy":"က"},{"scene":1,"textMy":"ခ"}]}""", """{"segments":[{"scene":1,"textMy":"က"},{"scene":3,"textMy":"ခ"}]}""")
        val r = assertIs<AiResult.Failed>(RecapScriptGenerator(text).write(brief))
        assertEquals(RecapScriptGenerator.INVALID_OUTPUT, r.code)
        assertTrue("scene 1 appears twice" in text.prompts[1], text.prompts[1])
        assertTrue("exactly one segment for each of scenes 1..2" in text.prompts[1])
        assertTrue("scene 3 was not asked for" in r.msg, r.msg)
    }

    /** The shared ID rules leave Recap byte-identical — the same retry prompt, word for word, for every problem. */
    @Test
    fun theSharedRulesKeepEveryRetryPromptWordForWord() = runTest {
        val good = """{"segments":[{"scene":1,"textMy":"က"},{"scene":2,"textMy":"ခ"}]}"""
        val cases = mapOf(
            """{"segments":[{"textMy":"က"},{"scene":2,"textMy":"ခ"}]}""" to "a segment has no scene number",
            """{"segments":[{"scene":"x","textMy":"က"},{"scene":2,"textMy":"ခ"}]}""" to "a segment has no scene number",
            """{"segments":[{"scene":1,"textMy":"က"},{"scene":3,"textMy":"ခ"}]}""" to "scene 3 was not asked for (scenes 1..2)",
            """{"segments":[{"scene":2,"textMy":"က"},{"scene":"2","textMy":"ခ"}]}""" to "scene 2 appears twice",
            """{"segments":[{"scene":1,"textMy":"  "},{"scene":2}]}""" to "scene 1 has no textMy",
            """{"segments":[{"scene":1,"textMy":"က"}]}""" to "expected 2 segments, got 1",
            """{"other":[]}""" to "missing \"segments\"",
        )
        for ((bad, problem) in cases) {
            val text = Scripted(bad, good)
            assertEquals(listOf("က", "ခ"), assertIs<AiResult.Ok<List<String>>>(RecapScriptGenerator(text).write(brief)).value, bad)
            assertEquals(RecapPrompts.prompt(brief) + "\n\nYour previous output was invalid: $problem. Return only valid JSON that matches the schema, " +
                "with exactly one segment for each of scenes 1..2.", text.prompts[1], bad)
        }
    }

    @Test
    fun theSchemaHasNoArrayBounds() {
        val schema = RecapPrompts.schema().json.toString()
        assertFalse("minItems" in schema || "maxItems" in schema, schema)
        assertTrue("\"scene\"" in schema && "\"textMy\"" in schema)
    }

    @Test
    fun partsAreConsecutiveRunsAndALongSceneStandsAlone() {
        assertEquals(listOf(0..2, 3..5, 6..6), RecapPrompts.parts(long(7).scenes, 300))
        val mixed = listOf(SceneBrief(0, 100_000), SceneBrief(100_000, 500_000), SceneBrief(500_000, 600_000))
        assertEquals(listOf(0..0, 1..1, 2..2), RecapPrompts.parts(mixed, 300))
        assertEquals(listOf(0..1), RecapPrompts.parts(long(2).scenes, 300))
    }

    @Test
    fun aRecapUpToTheSingleLimitIsOneRequestWithTheOldPrompt() = runTest {
        val b = long(6) // 600 s
        val text = Fn()
        assertEquals(6, assertIs<AiResult.Ok<List<String>>>(RecapScriptGenerator(text).write(b)).value.size)
        assertEquals(listOf(RecapPrompts.prompt(b)), text.prompts)
    }

    @Test
    fun aLongRecapIsWrittenInPartsWithContextHookOnceAndCreditOnce() = runTest {
        val b = long(7, credit = "ကား — Rain မှ", hook = RecapHookStyle.QUESTION)
        val text = Fn()
        val progress = mutableListOf<Triple<Int, Int, Int>>()
        val r = assertIs<AiResult.Ok<List<String>>>(
            RecapScriptGenerator(text).write(b) { done, part, parts -> progress += Triple(done.size, part, parts) },
        )
        assertEquals(listOf("t1", "t2", "t3", "t4", "t5", "t6", "t7\nကား — Rain မှ"), r.value)
        assertEquals(listOf(Triple(3, 1, 3), Triple(6, 2, 3), Triple(7, 3, 3)), progress)
        assertEquals(3, text.prompts.size)
        val (first, middle, last) = text.prompts
        assertTrue("scenes 1 to 3 of 7" in first && "This is the opening" in first && "Hook for segment 1" in first, first)
        assertTrue("A boy waits for his friend." in first && "A boy waits for his friend." in last)
        assertTrue("scenes 4 to 6 of 7" in middle && "continues the previous one" in middle, middle)
        assertTrue("The narration so far ended with:\nt2\nt3\nScenes:" in middle, middle)
        assertTrue("scenes 7 to 7 of 7" in last && "This is the last part" in last && "ended with:\nt5\nt6\n" in last, last)
        assertTrue(text.prompts.none { "Credit" in it || "ကား — Rain မှ" in it })
        assertTrue(text.prompts.drop(1).none { "Hook for segment 1" in it })
        assertEquals(listOf(4, 5, 6), Fn.scenes(middle))
    }

    @Test
    fun aPartCutOffIsHalved() = runTest {
        // Only up to two scenes fit one answer.
        val text = Fn { p, _ -> Fn.scenes(p).let { if (it.size > 2) truncated else Fn.Ok(it) } }
        val r = assertIs<AiResult.Ok<List<String>>>(RecapScriptGenerator(text).write(long(7)))
        assertEquals((1..7).map { "t$it" }, r.value)
        assertEquals(
            listOf(listOf(1, 2, 3), listOf(1), listOf(2, 3), listOf(4, 5, 6), listOf(4), listOf(5, 6), listOf(7)),
            text.prompts.map(Fn::scenes),
        )
    }

    /** The request may already be billed: a timeout is never asked again by itself, and the finished parts stay. */
    @Test
    fun aTimedOutPartStopsAfterOneRequestAndKeepsTheFinishedParts() = runTest {
        var kept = emptyMap<Int, String>()
        val text = Fn { p, _ -> Fn.scenes(p).let { if (4 in it) AiResult.Failed(AiCodes.TIMEOUT, "slow") else Fn.Ok(it) } }
        val r = assertIs<AiResult.Failed>(RecapScriptGenerator(text).write(long(7)) { done, _, _ -> kept = done })
        assertEquals(AiCodes.TIMEOUT, r.code)
        assertEquals(listOf(listOf(1, 2, 3), listOf(4, 5, 6)), text.prompts.map(Fn::scenes))
        assertEquals(mapOf(0 to "t1", 1 to "t2", 2 to "t3"), kept)

        val single = Fn { _, _ -> AiResult.Failed(AiCodes.TIMEOUT, "slow") }
        assertEquals(AiCodes.TIMEOUT, assertIs<AiResult.Failed>(RecapScriptGenerator(single).write(long(2, seconds = 60))).code)
        assertEquals(1, single.prompts.size, "a whole recap that timed out is not asked again in halves by itself")
    }

    /** When the user goes on after a timeout, the part that timed out (the first one still to ask) is asked in halves. */
    @Test
    fun theNextRunAfterATimeoutAsksThatPartInHalves() = runTest {
        val kept = mapOf(0 to "t1", 1 to "t2", 2 to "t3")
        val once = Fn()
        val r = assertIs<AiResult.Ok<List<String>>>(RecapScriptGenerator(once).write(long(7), resume = kept, timeouts = 1))
        assertEquals((1..7).map { "t$it" }, r.value)
        assertEquals(listOf(listOf(4), listOf(5, 6), listOf(7)), once.prompts.map(Fn::scenes))

        // Two timeouts in a row: the part of eight scenes is halved twice; a part is never cut below one scene.
        val twice = Fn()
        RecapScriptGenerator(twice).write(long(8, seconds = 30), timeouts = 2)
        assertEquals(listOf(listOf(1, 2), listOf(3, 4), listOf(5, 6, 7, 8)), twice.prompts.map(Fn::scenes))
        val one = Fn()
        RecapScriptGenerator(one).write(long(7), resume = kept + (3 to "t4"), timeouts = 3)
        assertEquals(listOf(listOf(5), listOf(6), listOf(7)), one.prompts.map(Fn::scenes))

        // A whole recap that timed out as one request goes in halves, not as one request again.
        val whole = Fn()
        RecapScriptGenerator(whole).write(long(2, seconds = 60), timeouts = 1)
        assertEquals(listOf(listOf(1), listOf(2)), whole.prompts.map(Fn::scenes))
    }

    @Test
    fun aSingleSceneThatIsCutOffFails() = runTest {
        val r = assertIs<AiResult.Failed>(RecapScriptGenerator(Fn { _, _ -> truncated }).write(long(1, seconds = 700)))
        assertEquals(AiCodes.OUTPUT_TRUNCATED, r.code)
        val short = assertIs<AiResult.Failed>(RecapScriptGenerator(Fn { _, _ -> truncated }).write(long(1, seconds = 30)))
        assertEquals(AiCodes.OUTPUT_TRUNCATED, short.code)
    }

    @Test
    fun aCutOffSingleAnswerFallsBackToHalvesNotTheSameSpan() = runTest {
        val text = Fn { p, calls -> if (calls == 1) truncated else Fn.Ok(Fn.scenes(p)) }
        val r = assertIs<AiResult.Ok<List<String>>>(RecapScriptGenerator(text).write(long(4, seconds = 60)))
        assertEquals(listOf("t1", "t2", "t3", "t4"), r.value)
        assertEquals(listOf(listOf(1, 2, 3, 4), listOf(1, 2), listOf(3, 4)), text.prompts.map(Fn::scenes))
        assertTrue("scenes 1 to 2 of 4" in text.prompts[1])
    }

    @Test
    fun otherFailuresAndRateLimitsStopAndKeepTheFinishedParts() = runTest {
        var kept = emptyMap<Int, String>()
        val limited = Fn { p, calls -> if (calls == 2) AiResult.RateLimited(30_000L) else Fn.Ok(Fn.scenes(p)) }
        assertIs<AiResult.RateLimited>(RecapScriptGenerator(limited).write(long(7)) { done, _, _ -> kept = done })
        assertEquals(mapOf(0 to "t1", 1 to "t2", 2 to "t3"), kept)
        assertEquals(2, limited.prompts.size)
        val blocked = Fn { _, _ -> AiResult.Failed("blocked", "no") }
        assertEquals("blocked", assertIs<AiResult.Failed>(RecapScriptGenerator(blocked).write(long(7))).code)
        assertEquals(1, blocked.prompts.size)
    }

    @Test
    fun aResumedRunAsksOnlyForTheMissingScenes() = runTest {
        val text = Fn()
        val r = assertIs<AiResult.Ok<List<String>>>(
            RecapScriptGenerator(text).write(long(7, credit = "c"), resume = mapOf(0 to "r1", 1 to "r2", 2 to "r3", 4 to "r5", 99 to "x", 3 to " ")),
        )
        assertEquals(listOf("r1", "r2", "r3", "t4", "r5", "t6", "t7\nc"), r.value)
        assertEquals(listOf(listOf(4), listOf(6), listOf(7)), text.prompts.map(Fn::scenes))
        assertTrue("ended with:\nr2\nr3\n" in text.prompts[0], text.prompts[0])
        // A short recap with a kept text also resumes instead of asking for everything again.
        val shortText = Fn()
        val s = assertIs<AiResult.Ok<List<String>>>(RecapScriptGenerator(shortText).write(brief, resume = mapOf(0 to "က")))
        assertEquals(listOf("က", "t2"), s.value)
        assertTrue("scenes 2 to 2 of 2" in shortText.prompts.single() && "This is the last part" in shortText.prompts.single())
    }

    @Test
    fun chunkingSettingsAreClamped() = runTest {
        val text = Fn()
        RecapScriptGenerator(text, RecapScriptChunking(singleMaxSeconds = 1, chunkSeconds = 1, contextBlocks = 99)).write(long(7))
        // 60 s minimum single limit and chunk: every 100 s scene is its own part; context capped at 6.
        assertEquals(7, text.prompts.size)
        assertTrue("ended with:\nt1\nt2\nt3\nt4\nt5\nt6\nScenes:" in text.prompts[6], text.prompts[6])
    }

    @Test
    fun fakeProviderAnswersTheScenesEachPartLists() = runTest {
        val r = assertIs<AiResult.Ok<List<String>>>(RecapScriptGenerator(FakeTextProvider(), RecapScriptChunking(chunkSeconds = 120)).write(long(9)))
        assertEquals(9, r.value.size)
        assertTrue(r.value.all { it.isNotBlank() })
    }

    // Parts sized from the measured pace.

    @Test
    fun aMeasuredFastPaceMeansFewerLargerParts() = runTest {
        val pace = ScriptPace().apply { record("m", 600, 35_000) } // 40 ms per second → 900 s parts
        val text = Fn()
        assertEquals(20, assertIs<AiResult.Ok<List<String>>>(RecapScriptGenerator(text, pace = pace).write(long(20))).value.size)
        assertEquals(listOf(listOf(1, 2, 3, 4, 5, 6, 7, 8, 9), (10..18).toList(), listOf(19, 20)), text.prompts.map(Fn::scenes))
    }

    @Test
    fun aMeasuredSlowPaceSendsEvenAShortRecapInSmallParts() = runTest {
        val pace = ScriptPace().apply { record("m", 300, 71_000) } // 200 ms per second: 600 s ≈ 131 s, too slow for one
        val text = Fn()
        assertEquals(6, assertIs<AiResult.Ok<List<String>>>(RecapScriptGenerator(text, pace = pace).write(long(6))).value.size)
        assertEquals((1..6).map { listOf(it) }, text.prompts.map(Fn::scenes)) // 195 s parts: one 100 s scene each
        assertFalse(RecapPrompts.prompt(long(6)) in text.prompts)
    }

    @Test
    fun theRestIsCutAgainAfterTheFirstTimedAnswer() = runTest {
        val pace = ScriptPace()
        val text = Fn { p, _ -> Fn.Ok(Fn.scenes(p), ms = 23_000) } // 300 s in 23 s → 40 ms per second
        val progress = mutableListOf<Pair<Int, Int>>()
        val r = RecapScriptGenerator(text, pace = pace).write(long(30)) { _, part, parts -> progress += part to parts }
        assertEquals(30, assertIs<AiResult.Ok<List<String>>>(r).value.size)
        assertEquals(listOf(1..3, 4..12, 13..21, 22..30), text.prompts.map { Fn.scenes(it).let { s -> s.first()..s.last() } })
        assertEquals(listOf(1 to 4, 2 to 4, 3 to 4, 4 to 4), progress)
        assertEquals(16.0, pace.msPerSecond()) // 4 × (23 − 11 s) / 3000 s: the bigger parts were quick too
    }

    @Test
    fun afterAHalvedPartTheRestIsNotCutAgain() = runTest {
        val text = Fn { p, calls -> if (calls == 1) truncated else Fn.Ok(Fn.scenes(p), ms = 12_000) }
        assertIs<AiResult.Ok<List<String>>>(RecapScriptGenerator(text).write(long(9)))
        assertEquals(listOf(listOf(1, 2, 3), listOf(1), listOf(2, 3), listOf(4, 5, 6), listOf(7, 8, 9)), text.prompts.map(Fn::scenes))
    }

    @Test
    fun aTimedSingleAnswerTeachesThePace() = runTest {
        val pace = ScriptPace()
        assertIs<AiResult.Ok<List<String>>>(RecapScriptGenerator(Fn { p, _ -> Fn.Ok(Fn.scenes(p), ms = 41_000) }, pace = pace).write(long(3)))
        assertEquals(100.0, pace.msPerSecond())
        assertIs<AiResult.Ok<List<String>>>(RecapScriptGenerator(FakeTextProvider(), pace = pace).write(long(3)))
        assertEquals(100.0, pace.msPerSecond()) // fake answers teach nothing
    }
}
