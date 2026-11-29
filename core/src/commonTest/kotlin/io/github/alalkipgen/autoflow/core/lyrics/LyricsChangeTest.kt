package io.github.alalkipgen.autoflow.core.lyrics

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** P10-5 (D-116): which lyric lines and shots a lyric change touches; repeated chorus lines are matched one by one. */
class LyricsChangeTest {
    private val before = "Rain falls\nChorus line\nI miss you\nChorus line"
    private val shots = listOf(1 to "Rain falls", 2 to "Chorus line", 3 to "I miss you", 4 to "Chorus line")
    private val old = LyricsChange.hashes(before)

    @Test
    fun hashesAreStableAndIgnoreSpacesAndMarkers() {
        assertEquals(LyricsChange.hash("Rain falls"), LyricsChange.hash("  Rain falls "))
        assertNotEquals(LyricsChange.hash("Rain falls"), LyricsChange.hash("Rain fell"))
        assertEquals(old, LyricsChange.hashes("[Verse]\n$before\n\n"))
    }

    @Test
    fun noChangeTouchesNothing() {
        val r = LyricsChange.realign(shots, old, before)
        assertFalse(r.diff.changed)
        assertEquals(emptyList(), r.affected)
        assertEquals(shots.toMap(), r.lyrics)
    }

    @Test
    fun anEditedSecondChorusOnlyTouchesItsOwnShot() {
        val r = LyricsChange.realign(shots, old, "Rain falls\nChorus line\nI miss you\nChorus line, louder")
        assertEquals(1, r.diff.changedLines)
        assertEquals(listOf(4), r.affected, "the first chorus occurrence is matched on its own")
        assertEquals("Chorus line, louder", r.lyrics[4])
        assertEquals("Chorus line", r.lyrics[2])
    }

    @Test
    fun anAddedLineJoinsTheShotBeforeItAndARemovedLineLeavesItsShot() {
        val r = LyricsChange.realign(shots, old, "Rain falls\nand thunder\nChorus line\nChorus line")
        assertEquals(listOf(1, 3), r.affected)
        assertEquals("Rain falls\nand thunder", r.lyrics[1])
        assertEquals("", r.lyrics[3])
        assertEquals("Chorus line", r.lyrics[4])
        assertTrue(r.diff.changed)
    }

    /** A line sung across a cut is in both shots; a lyric change elsewhere keeps it in both. */
    @Test
    fun aLineAcrossACutStaysInBothShots() {
        val lyrics = "Rain falls\nI miss you\nChorus line"
        val across = listOf(1 to "Rain falls", 2 to "Rain falls\nI miss you", 3 to "Chorus line")
        val r = LyricsChange.realign(across, LyricsChange.hashes(lyrics), "Rain falls\nI miss you\nChorus line, louder")
        assertEquals(mapOf(1 to "Rain falls", 2 to "Rain falls\nI miss you", 3 to "Chorus line, louder"), r.lyrics)
        assertEquals(listOf(3), r.affected)
        val repeated = listOf(1 to "Chorus line", 2 to "Chorus line")
        val twice = LyricsChange.realign(repeated, LyricsChange.hashes("Chorus line\nChorus line"), "Chorus line\nChorus line")
        assertEquals(mapOf(1 to "Chorus line", 2 to "Chorus line"), twice.lyrics, "a repeated line is still two lines")
    }

}
