package io.github.alalkipgen.autoflow.ai.bench

import io.github.alalkipgen.autoflow.core.recap.SrtCue
import io.github.alalkipgen.autoflow.core.subtitles.OcrRead
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The on-device OCR gate's maths, on made-up cues: the bar, the ±250 ms shares, each failure, the reads file. */
class OcrGateTest {
    private fun cue(start: Long, end: Long, text: String) = SrtCue(start, end, text)
    private val truth = (0 until 10).map { cue(it * 4_000L, it * 4_000L + 2_000, "line $it") }

    @Test
    fun theBarIsGeminiMinusThreePointsOrTheFloor() {
        assertEquals(0.97, OcrGate.minRecall(1.0), 1e-9)
        assertEquals(0.95, OcrGate.minRecall(null))
        assertEquals(0.95, OcrGate.minRecall(1.0, sheets = 40, noAnswer = 5), "more than 10 % unanswered")
        assertEquals(0.97, OcrGate.minRecall(1.0, sheets = 40, noAnswer = 4), 1e-9)
        assertEquals(0.95, OcrGate.minRecall(1.0, stopped = true))
    }

    @Test
    fun aCleanReadPassesAndEachMissIsNamed() {
        val exact = OcrBench.score(truth, truth.map { cue(it.startMs - 250, it.endMs + 250, it.text) })
        assertEquals(emptyList(), OcrGate.failures(exact, OcrGate.minRecall(1.0)))
        // Nine of ten found (90 % < 97 %), two of nine starting 750 ms late (77.8 % < 90 %), two cues no subtitle (9 / 11).
        val late = truth.drop(1).mapIndexed { i, t -> cue(t.startMs + if (i < 2) 750 else 0, t.endMs, t.text) } + cue(2_500, 3_000, "sign") + cue(39_000, 39_500, "sign")
        val f = OcrGate.failures(OcrBench.score(truth, late), 0.97)
        assertEquals(3, f.size, "$f")
        assertTrue(f[0].startsWith("recall 90.0 %") && f[1].startsWith("77.8 %") && "start within" in f[1] && f[2].startsWith("precision 81.8 %"), "$f")
        assertEquals(7.0 / 9, OcrGate.edgeShare(OcrBench.score(truth, late), end = false), 1e-9)
        assertEquals(1.0, OcrGate.edgeShare(OcrBench.score(truth, late), end = true))
        val wrong = OcrBench.score(truth, truth.map { cue(it.startMs, it.endMs, it.text.replace("line", "lime")) })
        assertTrue(OcrGate.failures(wrong, 0.97).single().startsWith("text CER"), "${OcrGate.failures(wrong, 0.97)}")
    }

    @Test
    fun readsComeBackAsWritten() {
        val csv = "ms,text\n0,\"\"\n500,\"他说：\"\"不\"\"\\nsecond\"\n"
        assertEquals(listOf(OcrRead(0, ""), OcrRead(500, "他说：\"不\"\nsecond")), OcrGate.reads(csv))
    }
}
