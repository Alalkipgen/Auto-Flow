package io.github.alalkipgen.autoflow.core.watch

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** N-12a: the Shorts finder's rules (`docs/perf/highlights.md`). */
class HighlightsTest {
    private var n = 0
    private fun beat(fromS: Int, toS: Int, importance: Int) =
        Beat(BeatRules.id(++n), fromS * 1000L, toS * 1000L, BeatType.MIXED, "v", importance = importance)

    @Test fun anImportantRunIsOneClipAndItsDullEdgesAreCut() {
        val beats = listOf(beat(0, 10, 1), beat(10, 20, 4), beat(20, 30, 4), beat(30, 40, 2), beat(40, 50, 3))
        val clips = Highlights.find(beats)
        assertEquals(1, clips.size)
        assertEquals(10_000L to 30_000L, clips[0].startMs to clips[0].endMs)
        assertEquals(listOf("B002", "B003"), clips[0].beatIds)
        assertEquals(4, clips[0].peak)
        assertEquals(20_000L * 4, clips[0].score)
    }

    @Test fun aShortPeakGrowsIntoItsContextToFifteenSeconds() {
        val clips = Highlights.find(listOf(beat(0, 6, 2), beat(6, 12, 3), beat(12, 20, 5), beat(20, 26, 3), beat(26, 40, 1)))
        assertEquals(listOf("B002", "B003", "B004"), clips.single().beatIds) // 6–26 s: both context beats, not the dull ones
    }

    @Test fun aClipNeverJumpsAHoleInTheLedgerOrStaysUnderFifteenSeconds() {
        // An important 10 s island (holes of 3 s on each side) has no clip; a 2 s gap still joins.
        assertEquals(emptyList(), Highlights.find(listOf(beat(0, 10, 3), beat(13, 23, 5), beat(26, 36, 3))))
        assertEquals(1, Highlights.find(listOf(beat(0, 10, 3), beat(12, 22, 5))).size)
    }

    @Test fun aLongRunGivesClipsOfAtMostSixtySecondsThatNeverOverlap() {
        val beats = (0 until 30).map { beat(it * 10, it * 10 + 10, 4) } // 300 s of importance 4
        val clips = Highlights.find(beats)
        assertEquals(Highlights.MAX_CLIPS, clips.size)
        assertTrue(clips.all { it.durationMs in Highlights.MIN_MS..Highlights.MAX_MS }, clips.toString())
        for (a in clips) for (b in clips) if (a !== b) assertTrue(a.endMs <= b.startMs || b.endMs <= a.startMs, "$a / $b")
        assertEquals(clips.sortedByDescending { it.score }, clips)
    }

    @Test fun noImportantBeatNoClipAndTheOrderOfTheBeatsDoesNotMatter() {
        assertEquals(emptyList(), Highlights.find(listOf(beat(0, 20, 3), beat(20, 40, 3))))
        val beats = listOf(beat(0, 10, 3), beat(10, 20, 4), beat(20, 30, 5), beat(30, 40, 3), beat(60, 70, 4), beat(70, 80, 4))
        assertEquals(Highlights.find(beats), Highlights.find(beats.reversed()))
        assertEquals(Highlights.find(beats).first().peak, 5)
    }

    @Test fun clipsMatchWhenTheyOverlapByHalfTheShorterOne() {
        fun clip(from: Long, to: Long) = Highlights.Highlight(from, to, emptyList(), 4, 0)
        assertTrue(Highlights.matches(clip(0, 20_000), clip(10_000, 50_000)))
        assertTrue(!Highlights.matches(clip(0, 20_000), clip(11_000, 50_000)))
        assertEquals(1, Highlights.agreement(listOf(clip(0, 20_000), clip(100_000, 120_000)), listOf(clip(5_000, 30_000))))
    }
}
