package io.github.alalkipgen.autoflow.core.audio

import io.github.alalkipgen.autoflow.core.audio.AdaptiveSilence.Span
import io.github.alalkipgen.autoflow.core.audio.TimingView.Line
import io.github.alalkipgen.autoflow.core.audio.TimingView.Window
import kotlin.test.*

/** P11-13 (D-160): the timing strip's window, measured sound and line offsets. */
class TimingViewTest {
    /** Frames of 20 ms: (count, level dB) in order. */
    private fun levels(vararg parts: Pair<Int, Float>): FloatArray = parts.flatMap { (n, db) -> List(n) { db } }.toFloatArray()

    @Test fun theWindowPadsTheLineToWholeSecondsInsideTheSound() {
        assertEquals(Window(0, 5_000), TimingView.window(1_000, 3_000))
        assertEquals(Window(8_000, 14_000), TimingView.window(10_000, 12_000))
        assertEquals(Window(8_000, 13_000), TimingView.window(10_000, 12_000, totalMs = 13_000))
        assertEquals(Window(8_000, 28_000), TimingView.window(10_000, 60_000)) // at most 20 s, from the line's start
    }

    @Test fun soundAndOffsetsAreInTheWholeSoundsTime() {
        val w = TimingView.window(10_000, 12_000)
        // 2 s quiet, 2.5 s of sound from 10.0 s, quiet to the end.
        val v = TimingView.view(w, levels(100 to -60f, 125 to -12f, 75 to -60f), 20, listOf(Line(10_000, 12_000, current = true)))
        assertEquals(-37.0, v.floorDb)
        assertEquals(listOf(Span(10_000, 12_500)), v.speech)
        assertEquals(0L, v.startOffsetMs)
        assertEquals(500L, v.endOffsetMs) // the sound goes on 0.5 s after the line
        assertEquals(TimingView.BARS, v.bars.size)
        assertEquals(0f, v.bars.first())
        assertTrue(v.bars[40] in 0.6f..0.7f, "${v.bars[40]}") // −12 dB over a −37 dB floor
    }

    @Test fun aLineBeforeItsSoundHasALateStart() {
        val v = TimingView.view(Window(0, 5_000), levels(75 to -60f, 75 to -12f, 100 to -60f), 20,
            listOf(Line(1_000, 3_000, current = true), Line(2_500, 2_900)))
        assertEquals(500L, v.startOffsetMs)
        assertEquals(0L, v.endOffsetMs)
        assertEquals(2, v.lines.size)
    }

    @Test fun soundRunningInFromTheWindowEdgeHasNoStart() {
        val v = TimingView.view(Window(8_000, 13_000), levels(150 to -12f, 100 to -60f), 20, listOf(Line(10_000, 11_000, current = true)))
        assertEquals(listOf(Span(8_000, 11_000)), v.speech)
        assertNull(v.startOffsetMs) // the reading started inside the sound
        assertEquals(0L, v.endOffsetMs)
    }

    @Test fun aShortSoundShortensTheWindowAndLinesOutsideAreLeftOut() {
        val v = TimingView.view(Window(8_000, 14_000), levels(50 to -60f, 50 to -12f), 20,
            listOf(Line(9_000, 9_800, current = true), Line(20_000, 21_000)))
        assertEquals(Window(8_000, 10_000), v.window)
        assertEquals(listOf(Line(9_000, 9_800, current = true)), v.lines)
        assertEquals(0.5f, v.window.at(9_000))
    }

    @Test fun nothingReadMeansNothingMeasured() {
        val v = TimingView.view(Window(0, 5_000), FloatArray(0), 20, listOf(Line(1_000, 2_000, current = true)))
        assertNull(v.floorDb)
        assertTrue(v.bars.isEmpty() && v.speech.isEmpty())
        assertNull(v.startOffsetMs)
        // No sound under the line at all: no offsets either.
        val quiet = TimingView.view(Window(0, 5_000), levels(250 to -60f), 20, listOf(Line(1_000, 2_000, current = true)))
        assertNull(quiet.startOffsetMs)
        assertNull(quiet.endOffsetMs)
    }
}
