package io.github.alalkipgen.autoflow.core.ondevice

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** PP-OCR's steps around its models, on made-up maps and pictures (the real models: `PaddleOcrTest`). */
class PpOcrTest {
    private fun image(w: Int, h: Int, r: Int, g: Int, b: Int) = RgbImage(w, h, ByteArray(w * h * 3) { byteArrayOf(r.toByte(), g.toByte(), b.toByte())[it % 3] })

    @Test
    fun theDetectorGetsMultiplesOf32ImageNetNormalised() {
        val (data, w, h) = PpOcr.detInput(image(100, 50, 255, 0, 116))
        assertEquals(96 to 64, w to h)
        assertEquals(3 * 96 * 64, data.size)
        assertTrue(abs(data[0] - (1 - 0.485f) / 0.229f) < 1e-4) // R plane first (CHW)
        assertTrue(abs(data[96 * 64] - (-0.456f / 0.224f)) < 1e-4)
        assertTrue(abs(data[2 * 96 * 64] - (116 / 255f - 0.406f) / 0.225f) < 1e-4)
        val (_, bw, bh) = PpOcr.detInput(image(2560, 340, 0, 0, 0))
        assertEquals(1280 to 160, bw to bh, "the longer side is at most 1280")
    }

    @Test
    fun regionsBecomeGrownUprightBoxesInPicturePixels() {
        val w = 64
        val map = FloatArray(w * 32)
        fun fill(x0: Int, y0: Int, x1: Int, y1: Int, v: Float) { for (y in y0 until y1) for (x in x0 until x1) map[y * w + x] = v }
        fill(10, 8, 30, 16, 0.9f) // a line
        fill(40, 20, 42, 22, 0.95f) // a speck: under 3 map pixels
        fill(40, 26, 60, 31, 0.45f) // above the map threshold, below the box threshold
        fill(2, 20, 30, 28, 0.8f); fill(16, 24, 17, 25, 0.1f) // a second line, lower down, with a hole
        val boxes = PpOcr.boxes(map, w, 32, 128, 64)
        assertEquals(2, boxes.size, "$boxes")
        // 20 × 8 map px, d = 20·8·1.5 / (2·28) ≈ 4.29, then × 2 to the picture.
        assertEquals(TextBox(11, 7, 69, 41, 0.9f, 16), boxes[0].copy(score = 0.9f), "core = the region's 8 map rows, × 2")
        assertTrue(abs(boxes[0].score - 0.9f) < 1e-5)
        assertEquals(64, boxes[1].bottom, "clamped to the picture")
        assertEquals(emptyList(), PpOcr.boxes(FloatArray(w * 32), w, 32, 128, 64))
    }

    @Test
    fun theRecogniserGetsTheBox48HighInProportion() {
        val (data, w) = PpOcr.recInput(image(200, 100, 255, 255, 255), TextBox(10, 10, 50, 30, 1f))
        assertEquals(96, w)
        assertEquals(3 * 48 * 96, data.size)
        assertTrue(data.all { abs(it - 1f) < 1e-5 })
        assertEquals(8, PpOcr.recInput(image(200, 100, 0, 0, 0), TextBox(0, 0, 2, 40, 1f)).second, "at least 8 wide")
    }

    @Test
    fun ctcIsReadGreedilyBlanksAndRepeatsMerged() {
        val keys = PpOcr.keys("a\r\nb\n\u3000\n")
        assertEquals(listOf("", "a", "b", "\u3000", " "), keys, "blank first, the space last, a full-width space kept")
        // steps: a a blank a b space blank
        val best = intArrayOf(1, 1, 0, 1, 2, 4, 0)
        val probs = FloatArray(best.size * keys.size) { 0.05f }
        best.forEachIndexed { t, c -> probs[t * keys.size + c] = 0.8f }
        val (text, confidence) = PpOcr.decode(probs, best.size, keys.size, keys)
        assertEquals("aab ", text)
        assertTrue(abs(confidence - 0.8f) < 1e-5)
        assertEquals("" to 0f, PpOcr.decode(FloatArray(2 * keys.size) { if (it % keys.size == 0) 1f else 0f }, 2, keys.size, keys))
        assertFailsWith<IllegalArgumentException> { PpOcr.decode(probs, best.size, keys.size, keys.dropLast(1)) }
        assertFailsWith<IllegalArgumentException>("fewer values than steps × classes") { PpOcr.decode(probs, best.size + 1, keys.size, keys) }
        assertFailsWith<IllegalArgumentException>("a wrapped-around size") { RgbImage(65_536, 65_536, ByteArray(0)) }
    }

    @Test
    fun boxesOnOneRowAreOneLineUnlessFarApart() {
        val lines = PpOcr.lines(listOf(
            BoxRead(TextBox(300, 12, 500, 52, 1f, 16), "world ", 0.9f),
            BoxRead(TextBox(40, 80, 400, 120, 1f, 16), "second line", 0.8f),
            BoxRead(TextBox(20, 10, 280, 50, 1f, 16), "hello", 0.7f),
            BoxRead(TextBox(1100, 85, 1180, 115, 1f, 12), "DT08", 0.95f), // a sign on the second row, far to the right
        ))
        assertEquals(listOf("hello world", "second line", "DT08"), lines.map { it.text })
        assertEquals(listOf(0, 1, 1), lines.map { it.row })
        assertEquals(OcrLine("hello world", 20, 10, 500, 52, 16, 0f, 0), lines[0].copy(confidence = 0f))
        assertTrue(abs(lines[0].confidence - 0.8f) < 1e-5, "weighted by characters")
        assertEquals("hello world\nsecond line DT08", PpOcr.text(lines))
        assertEquals("", PpOcr.text(PpOcr.lines(emptyList())))
    }

    @Test
    fun aPictureMustHaveItsBytes() {
        assertFailsWith<IllegalArgumentException> { RgbImage(2, 2, ByteArray(11)) }
        assertEquals(116, image(1, 1, 255, 0, 116).at(0, 0, 2))
    }
}
