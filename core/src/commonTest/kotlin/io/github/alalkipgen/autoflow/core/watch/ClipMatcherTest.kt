package io.github.alalkipgen.autoflow.core.watch

import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The clip matcher — examples and property tests (no overlaps, ±15 % or never shorter than a take, cut snapping). */
class ClipMatcherTest {
    private fun beat(n: Int, start: Long, end: Long) = Beat(BeatRules.id(n), start, end, BeatType.VISUAL, "မြင်ကွင်း $n")
    private fun input(id: String, vararg beats: Int, syllables: Int, repeat: Boolean = false) =
        MatchInput(id, beats.map { BeatRules.id(it) }, syllables, repeat)

    @Test fun theSpeechLengthAndTheMeasuredPace() {
        assertEquals(10_000, ClipMatcher.speechMs(40, 4.0))
        assertEquals(1_000, ClipMatcher.speechMs(1, 4.0), "never shorter than a second")
        assertEquals(8_500L..11_500L, ClipMatcher.allowed(10_000))
        assertEquals(4.0, ClipMatcher.pace(emptyList()))
        assertEquals(5.0, ClipMatcher.pace(listOf(40 to 10_000L, 50 to 10_000L, 60 to 10_000L, 2 to 9_000L, 30 to 500L)), "median; tiny samples ignored")
        assertEquals(8.0, ClipMatcher.pace(listOf(200 to 10_000L)), "kept within 2–8")
    }

    @Test fun aBlockStartsAtItsFirstBeatAndSnapsToTheNearestCut() {
        val beats = listOf(beat(1, 10_000, 30_000))
        // 32 syllables at 4 / s = 8 s from 10 s; cuts at 10.3 s and 18.4 s: moved to start on 10.3 s, end snapped to 18.4 s.
        val m = ClipMatcher.match(listOf(input("a", 1, syllables = 32)), beats, listOf(10_300, 18_400, 25_000), 60_000, 4.0).single()
        assertEquals(10_300L to 18_400L, m.inMs to m.outMs)
        assertEquals(setOf(MatchNote.SNAPPED), m.notes)
        // A cut more than 0.5 s away is not used.
        val far = ClipMatcher.match(listOf(input("a", 1, syllables = 32)), beats, listOf(10_600), 60_000, 4.0).single()
        assertEquals(10_000L to 18_000L, far.inMs to far.outMs)
        assertEquals(emptySet(), far.notes)
    }

    @Test fun usedFilmIsNotShownAgainUnlessTheBlockIsARepeat() {
        val beats = listOf(beat(1, 0, 20_000), beat(2, 5_000, 20_000))
        val inputs = listOf(input("a", 1, syllables = 32), input("b", 2, syllables = 32), input("c", 1, syllables = 32, repeat = true))
        val (a, b, c) = ClipMatcher.match(inputs, beats, emptyList(), 60_000, 4.0)
        assertEquals(0L to 8_000L, a.inMs to a.outMs)
        assertEquals(8_000L to 16_000L, b.inMs to b.outMs, "the nearest free range inside the same beats")
        assertTrue(MatchNote.MOVED in b.notes)
        assertEquals(0L to 8_000L, c.inMs to c.outMs, "a repeat may show used film")
    }

    @Test fun shortBeatsWidenAndNoRoomKeepsTheBlock() {
        val beats = listOf(beat(1, 10_000, 13_000), beat(2, 40_000, 52_000))
        val m = ClipMatcher.match(listOf(input("a", 1, syllables = 32)), beats, emptyList(), 60_000, 4.0).single()
        assertEquals(10_000L to 18_000L, m.inMs to m.outMs)
        assertTrue(MatchNote.WIDENED in m.notes)
        // Everything around beat 2 is used: nothing of 8 s ± 15 % is free.
        val crowded = ClipMatcher.match(listOf(input("x", 2, syllables = 240), input("y", 2, syllables = 32)), beats, emptyList(), 60_000, 4.0)
        assertTrue(crowded[0].matched)
        assertNull(crowded[1].inMs)
        assertEquals(setOf(MatchNote.NO_ROOM), crowded[1].notes)
        val none = ClipMatcher.match(listOf(MatchInput("z", listOf("B099"), 10)), beats, emptyList(), 60_000, 4.0).single()
        assertEquals(setOf(MatchNote.NO_BEATS), none.notes)
        assertFalse(none.matched)
    }

    @Test fun aBlockWithItsOwnTakeGetsTheClipTheTakeNeeds() {
        val beats = listOf(beat(1, 10_000, 30_000))
        // 32 syllables would be 8 s at 4 / s; the block's own take speaks 6.5 s, and its lead and pause add 0.4 s.
        val m = ClipMatcher.match(listOf(MatchInput("a", listOf("B001"), 32, takeMs = 6_500, padMs = 400)), beats, emptyList(), 60_000, 4.0).single()
        assertEquals(10_000L to 16_900L, m.inMs to m.outMs)
        assertEquals(6_500, m.speechMs)
        assertEquals(6_900, m.needMs)
        assertTrue(m.measured)
        // Without a take: the estimate and the same pad.
        val estimated = ClipMatcher.match(listOf(MatchInput("a", listOf("B001"), 32, padMs = 400)), beats, emptyList(), 60_000, 4.0).single()
        assertEquals(10_000L to 18_400L, estimated.inMs to estimated.outMs)
        assertFalse(estimated.measured)
        // A cut 0.3 s before the measured end is not used: the clip would be shorter than the take needs.
        val early = ClipMatcher.match(listOf(MatchInput("a", listOf("B001"), 32, takeMs = 6_500, padMs = 400)), beats, listOf(16_600), 60_000, 4.0).single()
        assertEquals(10_000L to 16_900L, early.inMs to early.outMs)
        // One 0.3 s after it is: the clip may be longer than the take needs.
        val late = ClipMatcher.match(listOf(MatchInput("a", listOf("B001"), 32, takeMs = 6_500, padMs = 400)), beats, listOf(17_200), 60_000, 4.0).single()
        assertEquals(10_000L to 17_200L, late.inMs to late.outMs)
        assertEquals(setOf(MatchNote.SNAPPED), late.notes)
        assertEquals(6_900L..7_934L, ClipMatcher.allowed(6_900, measured = true))
    }

    @Test fun propertyNoOverlapsLengthWithinFifteenPercentInsideTheFilm() {
        val random = Random(1301)
        repeat(400) { round ->
            val duration = random.nextLong(60_000, 900_000)
            val beats = List(random.nextInt(1, 30)) { i ->
                val s = random.nextLong(0, duration - 1_000)
                beat(i + 1, s, (s + random.nextLong(1_000, 20_000)).coerceAtMost(duration))
            }
            val cuts = List(random.nextInt(0, 80)) { random.nextLong(0, duration) }
            val inputs = List(random.nextInt(1, 25)) { i ->
                MatchInput("b$i", List(random.nextInt(1, 4)) { beats.random(random).id }, random.nextInt(1, 120), repeat = random.nextInt(10) == 0,
                    takeMs = if (random.nextBoolean()) random.nextLong(500, 25_000) else null, padMs = random.nextLong(0, 1_200))
            }
            val pace = random.nextDouble(2.5, 6.0)
            val matches = ClipMatcher.match(inputs, beats, cuts, duration, pace)
            assertEquals(inputs.map { it.blockId }, matches.map { it.blockId })
            matches.forEachIndexed { i, m ->
                if (!m.matched) return@forEachIndexed
                val len = m.outMs!! - m.inMs!!
                assertTrue(len in ClipMatcher.allowed(m.needMs, m.measured), "round $round block $i: $len for ${m.needMs}")
                assertEquals(inputs[i].takeMs != null, m.measured, "round $round block $i: measured only from a take")
                assertTrue(m.inMs >= 0 && m.outMs <= duration, "round $round block $i inside the film")
                if (!inputs[i].repeat) matches.take(i).filter { it.matched }.forEach { e ->
                    assertTrue(m.outMs <= e.inMs!! || m.inMs >= e.outMs!!, "round $round: block $i overlaps an earlier block")
                }
                if (MatchNote.SNAPPED in m.notes) assertTrue(m.inMs in cuts || m.outMs in cuts)
            }
        }
    }

    @Test fun propertyAFreeStartNearACutIsSnapped() {
        val random = Random(77)
        repeat(300) {
            // Beats 12–20 s long, 30 s apart: each block has room; speech 4–(beat − 1) s.
            val beats = List(10) { i -> val s = i * 30_000L + random.nextLong(0, 5_000); beat(i + 1, s, s + random.nextLong(12_000, 20_000)) }
            val cuts = beats.flatMap { b -> List(random.nextInt(0, 3)) { b.startMs + random.nextLong(-800, 800) } }
            val pace = 4.0
            val inputs = beats.map { b -> MatchInput(b.id, listOf(b.id), random.nextInt(16, ((b.endMs - b.startMs - 1_000) / 250).toInt())) }
            ClipMatcher.match(inputs, beats, cuts, 400_000, pace).forEachIndexed { i, m ->
                val b = beats[i]
                val len = ClipMatcher.speechMs(inputs[i].syllables, pace)
                val usable = cuts.filter { it >= b.startMs && it - b.startMs <= ClipMatcher.SNAP_MS && it + len <= b.endMs }
                if (usable.isNotEmpty()) {
                    assertTrue(m.inMs in cuts, "a cut ${usable.min() - b.startMs} ms after the beat's start is used")
                    assertTrue(abs(m.inMs!! - b.startMs) <= ClipMatcher.SNAP_MS)
                } else if (cuts.none { abs(it - b.startMs) <= ClipMatcher.SNAP_MS && it >= b.startMs }) {
                    assertEquals(b.startMs, m.inMs, "no cut near: the beat's start")
                }
            }
        }
    }
}
