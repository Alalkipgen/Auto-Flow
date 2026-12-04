package io.github.alalkipgen.autoflow.core.watch

import io.github.alalkipgen.autoflow.core.recap.SrtCue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** F5 U-4 (D-221): rule-based Shorts picks from speech and scene cuts, AI ideas first, clip-time captions. */
class ShortPicksTest {
    private fun cue(from: Long, to: Long, text: String = "line") = SrtCue(from, to, text)

    /** Lines of 4 s every 5 s from [from] to [to]. */
    private fun talk(from: Long, to: Long) = (from until to step 5_000).map { cue(it, minOf(it + 4_000, to)) }

    @Test fun picksTheBusiestStretchesWithoutOverlapBestFirst() {
        // 10 min: talk in 1:00–2:30 and 6:00–7:00, silence elsewhere.
        val picks = ShortPicks.find(600_000, talk(60_000, 150_000) + talk(360_000, 420_000), cuts = emptyList())
        assertTrue(picks.isNotEmpty())
        assertTrue(picks.size <= ShortPicks.MAX_CLIPS)
        picks.zipWithNext().forEach { (a, b) -> assertTrue(a.score >= b.score, "best first: $picks") }
        for (i in picks.indices) for (j in picks.indices) if (i != j)
            assertTrue(picks[i].endMs <= picks[j].startMs || picks[j].endMs <= picks[i].startMs, "no overlap: $picks")
        val best = picks.first()
        assertTrue(best.startMs in 60_000..150_000 || best.startMs in 360_000..420_000, "starts in a talk: $best")
        assertEquals(60_000, best.durationMs, "a full minute of talk wins (the longer clip on a tie)")
        // Every pick has someone speaking; none starts in silence.
        picks.forEach { p -> assertTrue(p.score > 0) }
    }

    @Test fun endsAreSnappedToALineEdgeNeverInsideALine() {
        // Lines of 7 s with 1 s gaps: a 60 s window from 0 ends inside the line 56–63 → moves back to 55.
        val lines = (0L until 300_000 step 8_000).map { cue(it, it + 7_000) }
        val picks = ShortPicks.find(300_000, lines, emptyList())
        picks.forEach { p ->
            assertTrue(lines.none { p.endMs > it.startMs && p.endMs < it.endMs }, "end $p is not inside a line")
            assertTrue(lines.any { it.startMs == p.startMs }, "start $p is a line's start")
            assertTrue(p.durationMs > ShortPicks.LENGTHS.min() - ShortPicks.SNAP_MS)
        }
    }

    @Test fun sceneCutsCountWhenNobodySpeaks() {
        val cuts = (200_000L..245_000L step 3_000).toList()
        val picks = ShortPicks.find(600_000, emptyList(), cuts)
        assertTrue(picks.isNotEmpty())
        assertTrue(picks.first().startMs in cuts, "${picks.first()}")
        assertTrue(picks.all { p -> cuts.any { it > p.startMs && it < p.endMs } })
    }

    @Test fun nothingToPickInSilenceOrAShortVideo() {
        assertEquals(emptyList(), ShortPicks.find(600_000, emptyList(), emptyList()))
        assertEquals(emptyList(), ShortPicks.find(20_000, talk(0, 20_000), emptyList()), "shorter than the shortest clip")
    }

    @Test fun overlappingLinesCountOnceAndTheSameTimesGiveTheSamePicks() {
        val a = talk(0, 120_000)
        val doubled = a + a.map { it.copy(text = "again") }
        assertEquals(ShortPicks.find(300_000, a, emptyList()), ShortPicks.find(300_000, doubled.shuffled(kotlin.random.Random(3)), emptyList()))
        assertTrue(ShortPicks.find(300_000, doubled, emptyList()).all { it.score <= 1000 })
    }

    @Test fun aiIdeasComeFirstAndTheSameMomentIsListedOnce() {
        val rules = listOf(ShortPicks.Pick(60_000, 120_000, 800), ShortPicks.Pick(300_000, 345_000, 700))
        val idea = Highlights.Highlight(65_000, 110_000, listOf("b1"), 5, 100)
        val list = ShortPicks.withIdeas(listOf(idea), rules)
        assertEquals(listOf(ShortPicks.Pick(65_000, 110_000, 0, idea = true), rules[1]), list)
        assertEquals(rules, ShortPicks.withIdeas(emptyList(), rules))
    }

    @Test fun captionsMoveToClipTimeAndAreCutToTheClip() {
        val cues = listOf(cue(55_000, 61_000, "before"), cue(70_000, 72_000, "inside"), cue(118_000, 125_000, "after"), cue(130_000, 131_000, "out"),
            cue(80_000, 81_000, " "))
        assertEquals(listOf(SrtCue(0, 1_000, "before"), SrtCue(10_000, 12_000, "inside"), SrtCue(58_000, 60_000, "after")),
            ShortPicks.clipCues(cues, 60_000, 120_000))
    }
}
