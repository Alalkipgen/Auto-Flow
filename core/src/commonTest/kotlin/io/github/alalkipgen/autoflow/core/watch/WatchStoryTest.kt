package io.github.alalkipgen.autoflow.core.watch

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** P13-4 (next-level §9, D-176): the approved ledger → the units the Watch Mode script is written over. */
class WatchStoryTest {
    private fun beat(n: Int, start: Long, end: Long, importance: Int = 3) = Beat(BeatRules.id(n), start, end, BeatType.VISUAL, "မြင်ကွင်း $n", importance = importance)

    private val beats = listOf(
        beat(1, 0, 5_000, 5), beat(2, 6_000, 10_000, 2), beat(3, 30_000, 40_000, 4),
        beat(4, 41_000, 48_000, 1), beat(5, 49_000, 58_000, 3), beat(6, 90_000, 95_000, 2),
    )

    @Test fun theSkipListGoesButNeverAnAnchor() {
        val kept = WatchStory.pick(beats, skip = setOf("B002", "B006"), anchors = setOf("B006"), targetMs = 600_000)
        assertEquals(listOf("B001", "B003", "B004", "B005", "B006"), kept.map { it.id })
    }

    @Test fun overTheTargetTheLeastImportantGoFirstAnchorsStay() {
        // 40 s of beats; B004 (importance 1) is an anchor, so B002 and B006 (importance 2) go first, the shorter first.
        assertEquals(listOf("B001", "B003", "B004", "B005", "B006"), WatchStory.pick(beats, emptySet(), setOf("B004"), targetMs = 36_000).map { it.id })
        assertEquals(listOf("B001", "B003", "B004", "B005"), WatchStory.pick(beats, emptySet(), setOf("B004"), targetMs = 31_000).map { it.id })
        val kept = WatchStory.pick(beats, emptySet(), anchors = setOf("B004"), targetMs = 30_000)
        assertEquals(listOf("B001", "B003", "B004"), kept.map { it.id }, "then B005 (importance 3)")
        assertTrue(kept.sumOf { it.endMs - it.startMs } <= 30_000)
        // Equal importance and length: the later one goes.
        val twins = listOf(beat(1, 0, 4_000, 2), beat(2, 10_000, 14_000, 2))
        assertEquals(listOf("B001"), WatchStory.pick(twins, emptySet(), emptySet(), 5_000).map { it.id })
        // Only anchors left and still too long: they all stay.
        assertEquals(6, WatchStory.pick(beats, emptySet(), beats.map { it.id }.toSet(), targetMs = 1_000).size)
    }

    @Test fun beatsCloseInTimeMakeOneUnitOfAtMostTwentySeconds() {
        val units = WatchStory.units(beats.shuffled())
        assertEquals(listOf(listOf("B001", "B002"), listOf("B003", "B004"), listOf("B005"), listOf("B006")), units.map { it.ids })
        // B005 starts 1 s after B004, but B003…B005 would span 28 s.
        assertEquals(0L to 10_000L, units[0].startMs to units[0].endMs)
        assertEquals(listOf(0L to 5_000L, 6_000L to 10_000L), units[0].ranges, "the gap between beats is not shown")
        assertEquals(9_000L, units[0].shownMs)
        units.forEach { u -> assertTrue(u.endMs - u.startMs <= WatchStory.SPAN_MS) }
    }

    @Test fun overlappingBeatsJoinTheirRanges() {
        val u = StoryUnit(listOf(beat(1, 0, 6_000), Beat("B002", 4_000, 9_000, BeatType.DIALOGUE, dialogue = "Hi")))
        assertEquals(listOf(0L to 9_000L), u.ranges)
        assertFailsWith<IllegalArgumentException> { StoryUnit(emptyList()) }
        assertEquals(emptyList(), WatchStory.units(emptyList(), emptySet(), emptySet(), 1_000))
    }
}
