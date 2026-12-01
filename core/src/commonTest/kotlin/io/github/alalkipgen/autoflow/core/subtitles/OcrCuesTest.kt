package io.github.alalkipgen.autoflow.core.subtitles

import io.github.alalkipgen.autoflow.core.recap.SrtCue
import kotlin.test.Test
import kotlin.test.assertEquals

/** N-9: frame readings every 500 ms → deduped cues. */
class OcrCuesTest {
    private fun reads(vararg texts: String) = texts.mapIndexed { i, t -> OcrRead(i * 500L, t) }

    @Test
    fun theSameLineOnConsecutiveFramesIsOneCueHalfAStepEachSide() {
        val cues = OcrCues.cues(reads("", "Hello there.", "Hello there.", "hello there", "", "", "Go!", ""), 500)
        assertEquals(listOf(SrtCue(250, 1_750, "Hello there."), SrtCue(2_750, 3_250, "Go!")), cues)
    }

    @Test
    fun aChangedLineStartsANewCueTouchingTheLastOne() {
        val cues = OcrCues.cues(reads("Look Celia, we have to follow our passions;", "Look Celia, we have to follow our passions;",
            "...you have your robotics, and I\njust want to be awesome in space."), 500)
        assertEquals(2, cues.size)
        assertEquals(cues[0].endMs, cues[1].startMs)
        assertEquals("...you have your robotics, and I\njust want to be awesome in space.", cues[1].text)
    }

    @Test
    fun oneStrayFrameBetweenReadingsOfTheSameLineBelongsToIt() {
        val blank = OcrCues.cues(reads("You're a jerk, Thom.", "", "You're a jerk, Thom."), 500)
        assertEquals(listOf(SrtCue(0, 1_250, "You're a jerk, Thom.")), blank)
        // A misread frame: a small slip is the same line; a different reading for one frame is absorbed, and the
        // reading seen most often is kept.
        val misread = OcrCues.cues(reads("You're a jerk, Thom.", "Youre a jerk Thorn.", "XYZ", "You're a jerk, Thom."), 500)
        assertEquals(listOf(SrtCue(0, 1_750, "You're a jerk, Thom.")), misread)
        // Two stray frames are not a stray: three cues.
        assertEquals(2, OcrCues.cues(reads("Fine!", "", "", "Fine!"), 500).size)
    }

    @Test
    fun oneFrameThatCouldNotBeReadIsBridgedTwoEndTheCue() {
        val gap = listOf(OcrRead(0, "Run!"), OcrRead(500, "Run!"), OcrRead(2_000, "Run!"))
        assertEquals(2, OcrCues.cues(gap, 500).size)
        val small = listOf(OcrRead(0, "Run!"), OcrRead(1_000, "Run!"))
        assertEquals(listOf(SrtCue(0, 1_250, "Run!")), OcrCues.cues(small, 500))
    }

    @Test
    fun linesAreTrimmedAndEmptyOrPunctuationOnlyReadingsAreBlank() {
        assertEquals("one\ntwo", OcrCues.clean("  one \n\n two  "))
        assertEquals(emptyList(), OcrCues.cues(reads("", " ", "...", "\n"), 500))
        assertEquals(listOf(SrtCue(0, 250, "ကျေးဇူး")), OcrCues.cues(reads("ကျေးဇူး"), 500))
    }
}
