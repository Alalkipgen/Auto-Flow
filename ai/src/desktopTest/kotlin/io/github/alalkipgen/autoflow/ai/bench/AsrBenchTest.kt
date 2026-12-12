package io.github.alalkipgen.autoflow.ai.bench

import io.github.alalkipgen.autoflow.core.ondevice.AsrScore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The on-device speech gate verdict, offline. */
class AsrBenchTest {
    private fun row(lang: String, od: Int, gm: Int, model: String = "gemini-3.5-flash", timing: Pair<Int, Int> = 24 to 25,
        script: Pair<Int, Int>? = null, clips: Int = 25) =
        AsrRow(lang, clips, AsrScore.Count(od, 100), AsrScore.Count(od, 100), AsrScore.Count(gm, 100), AsrScore.Count(gm, 100), model,
            baseline = model.startsWith("gemini") && "lite" !in model, timing = timing, geminiTiming = 10 to 25, script = script)

    @Test
    fun aLanguagePassesWithinThreePointsOfFlashAndWithItsTiming() {
        assertTrue(row("zh", 8, 5).passes)
        assertFalse(row("en", 9, 5).passes)
        assertFalse(row("ja", 1, 5, model = "gemini-3.5-flash-lite").passes, "a Lite answer is no baseline")
        assertFalse(row("ko", 1, 5, timing = 22 to 25).passes, "88 % of starts is under the bar")
        assertTrue(row("ko", 1, 5, timing = 45 to 50).passes, "90 % is enough")
        assertFalse(AsrBenchReport.timingPasses(0 to 0), "no measured start is no pass")
    }

    @Test
    fun underTheBarButWithinTheFloorIsALabeledChoice() {
        // Bar 5 + 3 = 8 %, floor max(16, 15) = 16 %.
        assertEquals("below", AsrBenchReport.verdict(row("th", 16, 5), 60_000))
        assertEquals(null, AsrBenchReport.verdict(row("th", 17, 5), 60_000), "over the floor: not shown")
        assertEquals("below", AsrBenchReport.verdict(row("ko", 1, 5, timing = 19 to 25), 60_000), "76 % of starts is within the timing floor")
        assertEquals(null, AsrBenchReport.verdict(row("ko", 1, 5, timing = 18 to 25), 60_000), "72 % is not")
        assertEquals(null, AsrBenchReport.verdict(row("hi", 1, 5, script = 90 to 100), 60_000), "the script guard is never relaxed")
        assertEquals("pass", AsrBenchReport.verdict(row("hi", 1, 5, script = 96 to 100), 60_000))
        assertEquals(null, AsrBenchReport.verdict(row("zh", 1, 5), 700_000), "slower than real time fails")
        assertTrue(row("th", 9, 5).onEdge && !row("th", 9, 5, clips = 50).onEdge, "50 clips settle the edge")
    }

    @Test
    fun theReportNamesEveryVerdict() {
        val md = AsrBenchReport.markdown(listOf(row("zh", 8, 5), row("en", 9, 5), row("ko", 1, 5, "no answer"), row("ja", 1, 5, timing = 20 to 25)),
            18L to 76L, 30_000, 6 to 6L, "1048576", "sherpa-onnx 2.0.1", 50_000, 4)
        assertTrue("| zh | 25 | CER | 8.0 % | 5.0 % | 8.0 / 16.0 % | 8.0 % | 5.0 % | gemini-3.5-flash | PASS | 24 / 25 PASS | 10 / 25 | — | **PASS** · edge: run 25 more clips |" in md, md)
        assertTrue("| en | 25 | WER |" in md && "| ⚠ floor | 24 / 25 PASS | 10 / 25 | — | ⚠ below the bar · edge: run 25 more clips |" in md, md)
        assertTrue("| no baseline |" in md && "| not judged |" in md, md)
        assertTrue("| PASS | 20 / 25 ⚠ floor | 10 / 25 | — | ⚠ below the bar |" in md, md)
        assertTrue("6 / 6 passes" in md && "peak RSS 1024 MB" in md && "18 / 76 Tears of Steel cue starts" in md)
        assertTrue("Languages that pass the gate on the runner: zh." in md && "Below the bar but within the floor (a labeled choice): en, ja." in md, md)
        assertTrue("On the edge (within 1.5 points of the bar or floor; run 25 more clips, judge on 50): zh, en." in md, md)
    }
}
