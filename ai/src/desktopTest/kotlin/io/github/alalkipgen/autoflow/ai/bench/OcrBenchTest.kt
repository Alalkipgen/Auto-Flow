package io.github.alalkipgen.autoflow.ai.bench

import io.github.alalkipgen.autoflow.core.recap.SrtCue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** N-9a: the bench's matching, the criteria fixed before the run and the decision rule. */
class OcrBenchTest {
    private val truth = listOf(SrtCue(23_000, 24_500, "You're a jerk, Thom."), SrtCue(25_000, 27_000, "Look Celia, we have to follow our passions;"),
        SrtCue(27_000, 30_500, "...you have your robotics, and I\njust want to be awesome in space."))

    @Test
    fun aSubtitleIsFoundByAnOverlappingCueThatReadsItEachCueOnce() {
        val ocr = listOf(SrtCue(22_750, 24_250, "You're a jerk, Thom."), SrtCue(24_750, 26_750, "Look Celia, we have to follow our passions;"),
            SrtCue(26_750, 30_250, "...you have your robotics, and I\njust want to be awesome in space."))
        val s = OcrBench.score(truth, ocr)
        assertEquals(3, s.pairs.size)
        assertEquals(1.0, s.recall); assertEquals(1.0, s.precision); assertEquals(0.0, s.meanCer)
        assertEquals(250, s.startMedianMs); assertEquals(250, s.endP90Ms)
        assertTrue(s.failures.isEmpty(), s.failures.toString())
    }

    @Test
    fun aWrongTextOrNoOverlapIsNotFoundAndEachCriterionFailsOnItsOwn() {
        val ocr = listOf(SrtCue(23_000, 24_500, "Something else entirely"), SrtCue(40_000, 41_000, "Look Celia, we have to follow our passions;"),
            SrtCue(26_000, 31_500, "...you have your robots, and I just want to be awful in spice."))
        val s = OcrBench.score(truth, ocr)
        assertEquals(1, s.pairs.size)
        assertEquals(2, s.missed.size); assertEquals(2, s.extra.size)
        val f = s.failures
        assertTrue(f.any { "of the subtitles" in it } && f.any { "of the cues" in it } && f.any { "text CER" in it } && f.any { "median" in it }, f.toString())
        assertEquals("You're\na jerk", OcrBench.plain("<i>You're</i>\n{\\an8}a jerk "))
    }

    @Test
    fun theLowestRateThatPassesIsChosenNoneMeansNoN9b() {
        val good = OcrBench.score(truth, truth)
        val late = OcrBench.score(truth, truth.map { it.copy(startMs = it.startMs + 500, endMs = it.endMs + 500) })
        assertTrue(late.failures.any { "median" in it })
        assertEquals(1.0, OcrBench.decide(mapOf(2.0 to good, 1.0 to good)))
        assertEquals(2.0, OcrBench.decide(mapOf(2.0 to good, 1.0 to late)))
        assertNull(OcrBench.decide(mapOf(2.0 to late, 1.0 to late)))
        assertTrue(OcrBench.row(2.0, good).startsWith("| 2 | 3 | 3 | 3 | 100.0 % | 100.0 % | 0.000 |"), OcrBench.row(2.0, good))
    }
}
