package io.github.alalkipgen.autoflow.core.subtitles

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** C-1: a moving picture behind the same subtitle is one run; a new, changed or gone subtitle starts the next one. */
class OcrDedupeTest {
    private val w = 160
    private val h = 40

    /** A strip: a picture that moves with [frame] and, for [text], one glyph per letter — 2 px white strokes with a dark outline. */
    private fun strip(text: String, frame: Int, bright: Int = 240): ByteArray {
        val g = ByteArray(w * h) { i -> (40 + ((i % w + frame * 7) % 60)).toByte() }
        fun stroke(x0: Int, y0: Int, x1: Int, y1: Int) {
            for (y in y0 - 2 until y1 + 2) for (x in x0 - 2 until x1 + 2) if (g[y * w + x].toInt() and 0xFF != bright) g[y * w + x] = 10
            for (y in y0 until y1) for (x in x0 until x1) g[y * w + x] = bright.toByte()
        }
        text.forEachIndexed { i, c ->
            val cell = 12 + i * 12
            val v = cell + (c.code % 4) * 2
            stroke(v, 12, v + 2, 30)
            val row = 12 + (c.code % 3) * 7
            stroke(cell, row, cell + 9, row + 2)
        }
        return g
    }

    private fun runs(vararg strips: ByteArray): OcrDedupe = OcrDedupe(w, h).apply { strips.forEach { add(it) } }

    @Test fun theSameSubtitleOverAMovingPictureIsOneRun() {
        val d = runs(strip("", 0), strip("", 1), strip("Hello", 2), strip("Hello", 3), strip("Hello", 4), strip("World", 5), strip("World", 6), strip("", 7), strip("", 8))
        assertEquals(listOf(0, 2, 5, 7), d.reps, "blank, Hello, World, blank again")
        assertEquals(9, d.count)
        assertEquals(listOf(0, 1, 7, 8), d.faint)
    }

    @Test fun aNewLineRightAfterTheLastIsANewRun() {
        assertEquals(listOf(0, 2), runs(strip("Look Celia", 0), strip("Look Celia", 1), strip("you have your", 2)).reps)
    }

    @Test fun dimStrokesAreFaintAndARunStopsAtItsLongest() {
        val d = runs(*Array(OcrDedupe.MAX_RUN + 2) { strip("dim", it, bright = 150) })
        assertEquals(listOf(0, OcrDedupe.MAX_RUN), d.reps, "too dim to see: blank, but looked at again after ${OcrDedupe.MAX_RUN} strips")
        assertEquals(OcrDedupe.MAX_RUN + 2, d.faint.size)
    }

    @Test fun theStripSizeFollowsTheShortSide() {
        assertEquals(640 to 84, OcrDedupe.size(1280, 534, 0.32), "the bench film at half size")
        assertEquals(474 to 84, OcrDedupe.size(1280, 720, 0.32), "16:9: the same text thickness")
        assertEquals(474 to 84, OcrDedupe.size(1920, 1080, 0.32))
        assertEquals(266 to 150, OcrDedupe.size(1080, 1920, 0.32), "a phone video: its width is the short side")
        assertEquals(OcrDedupe.size(1280, 720, 0.32), OcrDedupe.size(0, 0, 0.32), "unknown = 16:9")
    }
}
