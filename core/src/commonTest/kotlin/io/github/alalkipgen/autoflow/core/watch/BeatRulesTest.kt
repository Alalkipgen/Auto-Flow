package io.github.alalkipgen.autoflow.core.watch

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BeatRulesTest {
    private fun beat(start: Long, end: Long, type: BeatType = BeatType.VISUAL, visual: String = "မြင်ကွင်း", dialogue: String = "", importance: Int = 3) =
        Beat("", start, end, type, visual, dialogue, importance = importance)

    @Test
    fun windowsOverlapByFiveSecondsAndCoverTheFilm() {
        val w = BeatRules.windows(734_000)
        assertEquals(BeatWindow(0, 0, 55_000), w.first())
        assertEquals(BeatWindow(1, 50_000, 105_000), w[1])
        assertEquals(734_000, w.last().endMs)
        assertEquals(15, w.size)
        assertTrue(w.zipWithNext().all { (a, b) -> b.startMs == a.endMs - 5_000 && b.index == a.index + 1 })
        assertEquals(listOf(BeatWindow(0, 0, 40_000)), BeatRules.windows(40_000))
        assertEquals(emptyList(), BeatRules.windows(0))
    }

    @Test
    fun aShortLastWindowJoinsTheOneBefore() {
        val w = BeatRules.windows(108_000) // 0–55, 50–105, then 3 s more
        assertEquals(listOf(BeatWindow(0, 0, 55_000), BeatWindow(1, 50_000, 108_000)), w)
        assertEquals(3, BeatRules.windows(130_000).size, "20 s more is a window of its own")
    }

    @Test
    fun aBeatMustLieInItsWindowLastOneToTwentySecondsAndBeComplete() {
        val w = BeatWindow(1, 50_000, 105_000)
        assertNull(BeatRules.problem(beat(50_000, 58_000), w))
        assertNull(BeatRules.problem(beat(49_000, 55_000), w), "one second of slack at 1 fps")
        assertTrue(BeatRules.problem(beat(45_000, 52_000), w)!!.startsWith("it is outside this part (45–52 s; the part is 50–105 s)"))
        assertEquals("it ends before it starts", BeatRules.problem(beat(60_000, 60_000), w))
        assertEquals("it is shorter than 1 second", BeatRules.problem(beat(60_000, 60_500), w))
        assertEquals("it is longer than 20 seconds (split it)", BeatRules.problem(beat(60_000, 81_000), w))
        assertEquals("importance must be 1 to 5", BeatRules.problem(beat(60_000, 62_000, importance = 6), w))
        assertEquals("visualMy is empty", BeatRules.problem(beat(60_000, 62_000, visual = " "), w))
        assertEquals("a DIALOGUE beat needs the words said", BeatRules.problem(beat(60_000, 62_000, BeatType.DIALOGUE), w))
        assertEquals(beat(50_000, 55_000), BeatRules.clamp(beat(49_000, 55_000), w))
    }

    @Test
    fun theSameMomentSeenInTwoWindowsIsKeptOnceAndIdsAreContinuous() {
        val a = beat(48_000, 54_000)
        assertTrue(BeatRules.duplicate(a, beat(50_000, 55_000)), "4 of 5 s overlap")
        assertTrue(!BeatRules.duplicate(a, beat(50_000, 55_000, BeatType.MIXED, dialogue = "x")), "another type is another beat")
        assertTrue(!BeatRules.duplicate(a, beat(52_000, 60_000)), "2 of 6 s overlap")
        val ledger = BeatRules.merge(emptyList(), listOf(beat(10_000, 20_000), a))
        val merged = BeatRules.merge(ledger, listOf(beat(56_000, 60_000), beat(50_000, 55_000)))
        assertEquals(listOf("B001" to 10_000L, "B002" to 48_000L, "B003" to 56_000L), merged.map { it.id to it.startMs })
    }

    @Test
    fun codeFixesKeepWhatABeatSaysAndDropOnlyWhatAnotherPartShows() {
        // Fixes with no request; what is left needs the picture or sound again.
        val w = BeatWindow(1, 50_000, 105_000)
        assertEquals(BeatRules.Fixed(listOf(beat(60_000, 66_000)), emptyList()), BeatRules.fix(beat(60_000, 66_000), w), "a valid beat is kept as it is")
        assertEquals(listOf(60_000L to 66_000L), BeatRules.fix(beat(66_000, 60_000), w).beats.map { it.startMs to it.endMs })
        assertEquals(listOf(BeatRules.SWAPPED), BeatRules.fix(beat(66_000, 60_000), w).notes)
        assertEquals(listOf(50_000L to 58_000L), BeatRules.fix(beat(44_000, 58_000), w).beats.map { it.startMs to it.endMs }, "cut to the part")
        assertEquals(listOf(49_500L to 55_000L), BeatRules.fix(beat(49_500, 55_000), w).beats.map { it.startMs to it.endMs }, "within the 1 s edge: as it is")
        assertEquals(BeatRules.Fixed(emptyList(), listOf(BeatRules.OUTSIDE)), BeatRules.fix(beat(104_500, 112_000), w), "half a second inside")
        assertEquals(BeatRules.Fixed(emptyList(), listOf(BeatRules.OUTSIDE)), BeatRules.fix(beat(120_000, 130_000), w))
        assertEquals(listOf(59_750L to 60_750L), BeatRules.fix(beat(60_000, 60_500), w).beats.map { it.startMs to it.endMs }, "widened around its middle")
        assertEquals(listOf(50_000L to 51_000L), BeatRules.fix(beat(50_000, 50_000), w).beats.map { it.startMs to it.endMs }, "kept inside the part")
        assertEquals(listOf(104_000L to 105_000L), BeatRules.fix(beat(104_800, 105_000), w).beats.map { it.startMs to it.endMs })
        val tiny = BeatWindow(0, 0, 600)
        val widened = BeatRules.fix(beat(100, 300), tiny).beats.single()
        assertEquals(0L to 1_000L, widened.startMs to widened.endMs, "a part shorter than 1 s: the beat reaches the edge past it")
        assertEquals(null, BeatRules.problem(widened, tiny))
        val long = BeatRules.fix(beat(51_000, 101_000, BeatType.MIXED, dialogue = "x"), w)
        assertEquals(listOf(51_000L to 67_666L, 67_666L to 84_332L, 84_332L to 101_000L), long.beats.map { it.startMs to it.endMs })
        assertEquals(listOf("longer than 20 seconds, cut into 3 parts"), long.notes)
        assertTrue(long.beats.all { BeatRules.problem(it, w) == null && it.dialogue == "x" })
        assertEquals(listOf(5, 1), listOf(9, -2).map { BeatRules.fix(beat(60_000, 66_000).copy(importance = it), w).beats.single().importance })
        assertEquals("visualMy is empty", BeatRules.fix(beat(60_000, 66_000).copy(visualMy = ""), w).beats.single().let { BeatRules.problem(it, w) }, "needs the picture")
    }
}
