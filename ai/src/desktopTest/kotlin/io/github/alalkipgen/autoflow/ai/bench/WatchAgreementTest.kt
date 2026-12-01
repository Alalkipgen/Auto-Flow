package io.github.alalkipgen.autoflow.ai.bench

import io.github.alalkipgen.autoflow.core.watch.Beat
import io.github.alalkipgen.autoflow.core.watch.BeatType
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** P13-0b T4b: the agreement maths of the two-arm bench and the blind file, offline. */
class WatchAgreementTest {
    private fun beat(start: Long, end: Long, importance: Int = 3, type: BeatType = BeatType.VISUAL, visual: String = "မြင်ကွင်း") =
        Beat("", start * 1000, end * 1000, type, visual, importance = importance)

    @Test
    fun beatsMatchWhenTheyOverlapByHalfTheShorterOne() {
        assertTrue(WatchAgreement.matches(beat(10, 20), beat(15, 30)), "5 of the shorter 10 s: exactly half")
        assertTrue(!WatchAgreement.matches(beat(10, 20), beat(16, 30)), "4 of 10 s")
        assertTrue(WatchAgreement.matches(beat(10, 30), beat(12, 14)), "a short beat inside a long one")
        assertTrue(!WatchAgreement.matches(beat(10, 20), beat(20, 25)), "touching is not overlapping")
        assertTrue(WatchAgreement.matches(beat(10, 20), beat(10, 20, type = BeatType.DIALOGUE)), "the type does not matter")
        assertTrue(!WatchAgreement.matches(beat(10, 10), beat(5, 15)), "a zero-length beat matches nothing")
    }

    @Test
    fun sharesCountTheReferenceBeatsMatchedAllAndImportant() {
        val reference = listOf(beat(0, 10, 5), beat(10, 20, 4), beat(20, 30, 2), beat(40, 50, 5))
        val other = listOf(beat(1, 9), beat(22, 29), beat(44, 46))
        val g = WatchAgreement.agreement(reference, other)
        assertEquals(WatchAgreement.Share(3, 4), g.all)
        assertEquals(WatchAgreement.Share(2, 3), g.important)
        assertEquals(listOf(beat(10, 20, 4)), g.unmatched)
        assertEquals("75 % (3 / 4)", g.all.toString())
        assertEquals("– (0 / 0)", WatchAgreement.agreement(emptyList(), other).all.toString())
    }

    @Test
    fun theReportGivesFAndRAndListsArmAsUnmatchedBeats() {
        val baseline = listOf(beat(0, 10, 5), beat(10, 20), beat(30, 40))
        val a = listOf(beat(1, 9, 5), beat(11, 19, 4, visual = "တံခါး ပိတ်"), beat(50, 55))
        val b = listOf(beat(0, 8))
        val md = WatchAgreement.markdown(baseline, a, b)
        assertTrue("| F — baseline beats an Arm A beat matches (noise floor) | 66 % (2 / 3) |" in md, md)
        assertTrue("| F4 — the same, importance 4–5 | 100 % (1 / 1) |" in md, md)
        assertTrue("| R — Arm A beats an Arm B beat matches | 33 % (1 / 3) |" in md, md)
        assertTrue("| R4 — the same, importance 4–5 | 50 % (1 / 2) |" in md, md)
        assertTrue("F is under 70 %" in md, "F < 70 % is said plainly")
        assertTrue("| 0:11–0:19 | VISUAL | 4 | တံခါး ပိတ် |" in md && "| 0:50–0:55 | VISUAL | 3 |" in md, md)
        assertEquals("", WatchAgreement.markdown(null, a, null), "nothing to compare")
        assertTrue("| R —" !in WatchAgreement.markdown(baseline, a, null), "Arm B alone: no R")
    }

    @Test
    fun theBlindFileHidesTheArmsAndTheKeyIsApart() {
        val a = "Arm A, 1 fps" to listOf(beat(0, 10, visual = "အေ"))
        val b = "Arm B, 0.5 fps" to listOf(beat(0, 12, visual = "ဘီ"))
        val seen = (1..20).map { seed ->
            val (text, key) = WatchAgreement.blind(a, b, Random(seed))
            assertTrue("Arm" !in text && "fps" !in text, text)
            val aIsX = text.indexOf("အေ") < text.indexOf("ဘီ")
            assertEquals(if (aIsX) "X = Arm A, 1 fps\nY = Arm B, 0.5 fps\n" else "X = Arm B, 0.5 fps\nY = Arm A, 1 fps\n", key)
            aIsX
        }
        assertEquals(setOf(true, false), seen.toSet(), "the order is drawn, not fixed")
    }
}
