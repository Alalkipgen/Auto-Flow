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
    fun theEdgeFollowsTheFrameIntervalOnlyWhereItIsWiderThanOneSecond() {
        // P13-0b T3: with watch.levers.edgeByFps on the pass asks edgeMs(fps); at 1 fps it is the same 1 s.
        assertEquals(BeatRules.EDGE_MS, BeatRules.edgeMs(1.0))
        assertEquals(BeatRules.EDGE_MS, BeatRules.edgeMs(2.0))
        assertEquals(2_000L, BeatRules.edgeMs(0.5))
        assertEquals(3_334L, BeatRules.edgeMs(0.3))
        assertEquals(BeatRules.EDGE_MS, BeatRules.edgeMs(0.0))
        val w = BeatWindow(1, 50_000, 105_000)
        assertNull(BeatRules.problem(beat(48_000, 55_000), w, BeatRules.edgeMs(0.5)))
        assertNull(BeatRules.problem(beat(100_000, 107_000), w, BeatRules.edgeMs(0.5)))
        assertTrue(BeatRules.problem(beat(48_000, 55_000), w)!!.startsWith("it is outside this part"))
        assertTrue(BeatRules.problem(beat(47_500, 55_000), w, BeatRules.edgeMs(0.5))!!.startsWith("it is outside this part"))
        assertEquals(BeatRules.problem(beat(48_000, 55_000), w), BeatRules.problem(beat(48_000, 55_000), w, BeatRules.edgeMs(1.0)))
        assertEquals("it is shorter than 1 second", BeatRules.problem(beat(60_000, 60_500), w, BeatRules.edgeMs(0.5)), "MIN_MS is kept")
    }
}
