package io.github.alalkipgen.autoflow.core.workflow

import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.lyrics.LyricLine
import io.github.alalkipgen.autoflow.core.lyrics.LyricsLanguage
import io.github.alalkipgen.autoflow.core.model.AnalysisSection
import io.github.alalkipgen.autoflow.core.model.Section
import io.github.alalkipgen.autoflow.core.model.Shot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** With synced lyrics the cuts follow the sung lines; never longer than the clip; instrumental parts too. */
class SyncedSplitterTest {
    private fun line(text: String, start: Long, end: Long) = LyricLine(text, start, end)
    private fun split(duration: Long, clip: Long, lines: List<LyricLine>, sections: List<AnalysisSection>? = null): List<Shot> =
        (SyncedSplitter.split(duration, clip, lines, sections) as CoreResult.Ok).value

    private fun assertCovers(duration: Long, clip: Long, shots: List<Shot>) {
        assertEquals(0L, shots.first().startMs)
        shots.zipWithNext().forEach { (a, b) -> assertEquals(a.startMs + a.durationMs, b.startMs) }
        assertEquals(duration, shots.last().let { it.startMs + it.durationMs })
        assertTrue(shots.all { it.durationMs in 1..clip }, "never longer than the clip: ${shots.map { it.durationMs }}")
        assertEquals((1..shots.size).toList(), shots.map { it.number })
    }

    @Test
    fun cutsFallOnSungLineStarts() {
        val lines = (0 until 8).map { line("l$it", it * 4_000L, it * 4_000L + 3_500) }
        val shots = split(32_000, 8_000, lines)
        assertCovers(32_000, 8_000, shots)
        val starts = lines.map { it.startMs }.toSet()
        assertTrue(shots.all { it.startMs in starts }, shots.map { it.startMs }.toString())
    }

    @Test
    fun aChorusGetsShorterShotsThanAVerse() {
        val lines = (0 until 16).map { line("l$it", it * 2_000L, it * 2_000L + 1_900) }
        val sections = listOf(AnalysisSection(Section.VERSE, 0, 16_000, (0 until 8).joinToString("\n") { "l$it" }),
            AnalysisSection(Section.CHORUS, 16_000, 32_000, (8 until 16).joinToString("\n") { "l$it" }))
        val shots = split(32_000, 8_000, lines, sections)
        assertCovers(32_000, 8_000, shots)
        val verse = shots.filter { it.section == Section.VERSE }.map { it.durationMs }
        val chorus = shots.filter { it.section == Section.CHORUS }.map { it.durationMs }
        assertTrue(chorus.average() < verse.average(), "chorus $chorus vs verse $verse")
    }

    @Test
    fun anInstrumentalIntroAndALongLineGetShotsToo() {
        val lines = listOf(line("one", 10_000, 30_000), line("two", 30_000, 34_000))
        val shots = split(40_000, 8_000, lines)
        assertCovers(40_000, 8_000, shots)
        assertTrue(shots.any { it.startMs == 10_000L }, "a cut where the singing starts: ${shots.map { it.startMs }}")
        assertTrue(shots.count { it.startMs + it.durationMs <= 10_000 } >= 2, "the 10 s intro is split, never longer than the clip")
        assertTrue(shots.any { it.startMs == 30_000L }, "a cut on the second line")
    }

    @Test
    fun sectionsMoveToTheirFirstSyncedLine() {
        val lines = listOf(line("a", 1_000, 5_000), line("b", 9_000, 12_000))
        val sections = listOf(AnalysisSection(Section.VERSE, 0, 7_000, "a"), AnalysisSection(Section.CHORUS, 7_000, 20_000, "b"))
        val timed = SyncedSplitter.sections(sections, lines, 20_000)
        assertEquals(listOf(0L to 9_000L, 9_000L to 20_000L), timed.map { it.startMs to it.endMs })
    }

    /** Saved synced times are not limited to the song (a suggested start can fall after its end). */
    @Test
    fun aLineStartingAfterTheSongEndDoesNotMoveASection() {
        val lines = listOf(line("a", 10_000, 14_000), line("b", 65_000, 66_000))
        val sections = listOf(AnalysisSection(Section.VERSE, 0, 30_000, "a"), AnalysisSection(Section.CHORUS, 30_000, 50_000, "b"),
            AnalysisSection(Section.OUTRO, 50_000, 60_000))
        val timed = SyncedSplitter.sections(sections, lines, 60_000)
        assertEquals(listOf(0L to 30_000L, 30_000L to 50_000L, 50_000L to 60_000L), timed.map { it.startMs to it.endMs })
        assertCovers(60_000, 8_000, split(60_000, 8_000, lines, sections))
    }

    @Test
    fun linesOutOfOrderDoNotStopTheSplit() {
        val lines = listOf(line("a", 40_000, 44_000), line("c", 20_000, 24_000))
        val sections = listOf(AnalysisSection(Section.VERSE, 0, 10_000), AnalysisSection(Section.CHORUS, 10_000, 30_000, "a"),
            AnalysisSection(Section.BRIDGE, 30_000, 35_000), AnalysisSection(Section.OUTRO, 35_000, 60_000, "c"))
        val timed = SyncedSplitter.sections(sections, lines, 60_000)
        assertTrue(timed.isNotEmpty())
        assertTrue(timed.all { it.endMs > it.startMs }, timed.toString())
        assertEquals(timed.sortedBy { it.startMs }, timed, "kept in order")
        assertCovers(60_000, 8_000, split(60_000, 8_000, lines, sections))
    }

    @Test
    fun withoutLinesItIsTheEstimatedSplit() {
        assertEquals(ShotSplitter.split(30_000, 8_000), SyncedSplitter.split(30_000, 8_000, emptyList()))
    }

    @Test
    fun sungLineNumbersSkipSectionMarkers() {
        assertEquals(listOf(2, 3, 5), LyricsLanguage.numbers("[Verse]\nRain\nfalls\n[Chorus]\nI miss you"))
    }
}
