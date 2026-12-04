package io.github.alalkipgen.autoflow.ai.bench

import io.github.alalkipgen.autoflow.core.ondevice.AsrScore
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The on-device speech gate verdict, offline. */
class AsrBenchTest {
    private fun row(lang: String, od: Int, gm: Int, model: String = "gemini-3.5-flash", timing: Pair<Int, Int> = 24 to 25) =
        AsrRow(lang, 25, AsrScore.Count(od, 100), AsrScore.Count(od, 100), AsrScore.Count(gm, 100), AsrScore.Count(gm, 100), model,
            baseline = model.startsWith("gemini") && "lite" !in model, timing = timing, geminiTiming = 10 to 25)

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
    fun theReportNamesEveryVerdict() {
        val md = AsrBenchReport.markdown(listOf(row("zh", 8, 5), row("en", 9, 5), row("ko", 1, 5, "no answer"), row("ja", 1, 5, timing = 20 to 25)),
            18L to 76L, 30_000, 6 to 6L, "1048576", "sherpa-onnx 2.0.1", 50_000, 4)
        assertTrue("| zh | 25 | CER | 8.0 % | 5.0 % | 8.0 % | 5.0 % | gemini-3.5-flash | PASS | 24 / 25 PASS | 10 / 25 | **PASS** |" in md, md)
        assertTrue("| en | 25 | WER |" in md && "| FAIL | 24 / 25 PASS | 10 / 25 | FAIL |" in md, md)
        assertTrue("| no baseline |" in md && "| not judged |" in md, md)
        assertTrue("| PASS | 20 / 25 FAIL | 10 / 25 | FAIL |" in md, md)
        assertTrue("6 / 6 passes" in md && "peak RSS 1024 MB" in md && "18 / 76 Tears of Steel cue starts" in md)
        assertTrue("Languages that pass the gate on the runner: zh." in md)
    }
}
