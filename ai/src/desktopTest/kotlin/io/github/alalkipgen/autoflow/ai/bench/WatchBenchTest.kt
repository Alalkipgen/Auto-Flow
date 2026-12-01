package io.github.alalkipgen.autoflow.ai.bench

import io.github.alalkipgen.autoflow.ai.usage.CostEstimate
import io.github.alalkipgen.autoflow.core.recap.SrtCue
import io.github.alalkipgen.autoflow.core.watch.Beat
import io.github.alalkipgen.autoflow.core.watch.BeatType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** P13-0: the watch bench's scoring and report, offline. */
class WatchBenchTest {
    private val ledger = listOf(
        Beat("B001", 10_000, 18_000, BeatType.DIALOGUE, "နှစ်ယောက် စကားပြော", "You're late, Thom."),
        Beat("B002", 20_000, 26_000, BeatType.VISUAL, "စက်ရုပ် ပေါ်လာ"),
    )
    private val cues = listOf(SrtCue(11_000, 13_000, "You're late"), SrtCue(21_000, 23_000, "Run!"))

    @Test
    fun theLedgerIsComparedWithTheSubtitlesAlone() {
        val s = WatchBench.score(ledger, cues)
        assertEquals(1, s.covered, "the second cue lies in a VISUAL beat")
        assertEquals(2.0 / 3, s.wordRecall, 1e-9)
        assertEquals(1, s.visual)
        assertEquals(50_000, WatchBench.per10Min(10_000, 120_000))
    }

    @Test
    fun theReportStatesTheGatesAndEveryWindow() {
        val windows = listOf(WatchBench.WindowRun(0, 0, 55_000, 2, 1, 2, 5_500, 700, 300, "gemini-x", 9_000, false))
        val md = WatchBench.markdown(WatchBench.Run("2026-12-01", "Test film", 55_000, 900_000, 850_000, 4_000, 2_000, 1, windows,
            CostEstimate(5_000, 9_000, 1, 900_000, 20), WatchBench.score(ledger, cues), ledger, listOf("a note")))
        assertTrue("| Tokens per 10-min part (prompt + output + thinking) | ≤ 60 000 | 70 909 (prompt only 60 000) | FAIL |" in md, md)
        assertTrue("| The estimate range holds | 5 000–9 000 | 6 500 | PASS |" in md, md)
        assertTrue("| 1 | 0:00–0:55 | 2 | 1 | 2 | 5 500 | 700 | 300 | gemini-x | 9 |" in md, md)
        assertTrue("| B002 | 0:20–0:26 | VISUAL | 3 | စက်ရုပ် ပေါ်လာ |  |" in md, md)
        assertTrue("- a note" in md)
    }
}
