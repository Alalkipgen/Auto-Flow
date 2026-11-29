package io.github.alalkipgen.autoflow.ai.recap

import io.github.alalkipgen.autoflow.ai.config.RecapScriptChunking
import io.github.alalkipgen.autoflow.ai.fake.FakeTextProvider
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

/** D-135: ✨ Write script learns its request time per second of picked scenes and sizes parts from it. */
class ScriptPaceTest {
    private val path = "/home/u/.autoflow/script-pace.json"
    private val chunking = RecapScriptChunking()

    @Test
    fun notMeasuredUntilARealTimedAnswer() = runTest {
        val p = ScriptPace()
        assertNull(p.msPerSecond())
        p.record(FakeTextProvider.MODEL, 300, 40_000)
        p.record("m", 30, 40_000) // too short: mostly the fixed cost
        p.record("m", 300, 0) // not timed
        assertNull(p.msPerSecond())
    }

    @Test
    fun paceIsTimePerSceneSecondOfTheModelThatAnsweredLast() = runTest {
        val p = ScriptPace()
        p.record("m", 300, 41_000)
        assertEquals(100.0, p.msPerSecond()) // (41 − 11 s) / 300 s
        p.record("m", 600, 41_000)
        assertEquals(60_000.0 / 900, p.msPerSecond()) // sums, so long parts weigh more
        p.record("lite", 300, 14_000)
        assertEquals(10.0, p.msPerSecond())
        repeat(ScriptPace.USE) { p.record("m", 100, 31_000) }
        assertEquals(200.0, p.msPerSecond()) // only the last USE answers of "m"
    }

    @Test
    fun persistsAndABrokenFileNeverFails() = runTest {
        val fs = InMemoryFileSystem()
        ScriptPace(fs, path).record("m", 300, 41_000)
        assertTrue(fs.exists(path))
        assertEquals(100.0, ScriptPace(fs, path).msPerSecond())

        fs.writeDurably(path, "{not json".encodeToByteArray())
        assertNull(ScriptPace(fs, path).msPerSecond())
        val broken = ScriptPace(InMemoryFileSystem(failWhen = { _, _ -> true }), path)
        broken.record("m", 300, 41_000)
        assertEquals(100.0, broken.msPerSecond()) // kept in memory
    }

    @Test
    fun partsFitTheTargetWithinBounds() {
        assertEquals(300, ScriptPace.partSeconds(chunking, null))
        assertEquals(390, ScriptPace.partSeconds(chunking, 100.0)) // (50 − 11 s) / 100 ms
        assertEquals(ScriptPace.MIN_PART_SECONDS, ScriptPace.partSeconds(chunking, 1_000.0))
        assertEquals(ScriptPace.MAX_PART_SECONDS, ScriptPace.partSeconds(chunking, 1.0))
        assertEquals(890, ScriptPace.partSeconds(chunking.copy(targetSeconds = 100), 100.0))
    }

    @Test
    fun oneRequestOnlyWhilePredictedWithinOneAndAHalfTargets() {
        assertTrue(ScriptPace.single(chunking, 600, null))
        assertFalse(ScriptPace.single(chunking, 601, null))
        assertTrue(ScriptPace.single(chunking, 600, 100.0)) // 11 + 60 = 71 s ≤ 75 s
        assertFalse(ScriptPace.single(chunking, 600, 120.0)) // 83 s
        assertFalse(ScriptPace.single(chunking, 700, 1.0)) // the single limit still holds
    }

    /**
     * The shipped defaults against the offline estimate (D-135), made without an API key. Narration: 4 syllables
     * per second (spec §4) × 1.35 tokens per Burmese syllable (Gemma 3 tokenizer = Gemini 2.0's; 14 k syllables
     * of app text and a narration sample) = 5.4 tokens, + 11 tokens of JSON per scene (~1.8 per second at 6 s
     * scenes) = 7.2 tokens per second of scenes. Worst case: 25 % longer than asked and as many thinking tokens as
     * answer tokens = 18 tokens; at Gemini 3.5 Flash's 181 tokens/s end to end (Artificial Analysis) ≈ 100 ms per
     * second of scenes. Best case 7.2 / 181 ≈ 40 ms.
     */
    @Test
    fun defaultsFitTheOfflineEstimate() {
        val worst = 18.0 / 181 * 1_000
        val best = 7.2 / 181 * 1_000
        val timeoutMs = 120_000L
        assertTrue(ScriptPace.predictMs(chunking.chunkSeconds.toLong(), worst) <= chunking.targetSeconds * 1_000L)
        assertTrue(ScriptPace.predictMs(chunking.singleMaxSeconds.toLong(), worst) <= chunking.targetSeconds * 1_500L)
        assertTrue(ScriptPace.predictMs(ScriptPace.MAX_PART_SECONDS.toLong(), best) <= chunking.targetSeconds * 1_000L)
        assertTrue(chunking.targetSeconds * 1_500L < timeoutMs && RecapScriptChunking(targetSeconds = 999).safe().targetSeconds * 1_000L < timeoutMs)
        assertTrue(ScriptPace.single(chunking, chunking.singleMaxSeconds.toLong(), worst))
    }
}
