package io.github.alalkipgen.autoflow.core.ondevice

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/** A picture [width] × [height], 8-bit RGB row by row ([rgb] has width × height × 3 bytes: `ffmpeg -pix_fmt rgb24`). */
class RgbImage(val width: Int, val height: Int, val rgb: ByteArray) {
    init {
        require(width > 0 && height > 0 && rgb.size == width * height * 3) { "RGB image $width×$height needs ${width * height * 3} bytes, got ${rgb.size}" }
    }

    /** Channel [c] (0 R, 1 G, 2 B) at ([x], [y]), 0 … 255. */
    fun at(x: Int, y: Int, c: Int): Int = rgb[(y * width + x) * 3 + c].toInt() and 0xFF
}

/**
 * Burned-in text read on the device (Phase 15 F4b): no request, no token. The JVM implementation (`:platform`
 * `PaddleOcr`, PP-OCRv5 mobile on sherpa-onnx's ONNX Runtime, D-207) is the same on Android, Windows and Linux.
 */
interface OnDeviceOcr {
    /** The lines [image] shows, top to bottom, joined by `\n`; "" when it shows none. */
    suspend fun read(image: RgbImage): String

    /** Frees the loaded models; the next [read] loads them again. */
    fun close()
}

/** A line of text the detector found, in picture pixels (right / bottom exclusive). */
data class TextBox(val left: Int, val top: Int, val right: Int, val bottom: Int, val score: Float) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
}

/**
 * PP-OCR's steps around its two models (PaddleOCR / RapidOCR defaults; shared Kotlin, no picture library): the detector
 * (DB) gets the picture at a multiple of 32 each way, ImageNet-normalised; its probability map is cut at [MAP_THRESHOLD]
 * into 4-connected regions, kept when their mean is ≥ [BOX_THRESHOLD], and grown by [UNCLIP] (DB's area × ratio /
 * perimeter) into upright boxes — subtitles are level, so no rotated boxes. The recogniser gets each box at [REC_HEIGHT]
 * px high, its width kept in proportion, values (v / 255 − 0.5) / 0.5; its CTC output is read greedily (blank 0, repeats
 * merged) and a line kept when its mean confidence is ≥ [MIN_CONFIDENCE]. Boxes whose middles share a row are one line.
 */
object PpOcr {
    const val MAP_THRESHOLD = 0.3f
    const val BOX_THRESHOLD = 0.6f
    const val UNCLIP = 1.5
    const val REC_HEIGHT = 48
    const val MIN_CONFIDENCE = 0.5f
    /** Text lower than this (picture px) is not a subtitle line. */
    const val MIN_LINE_PX = 8
    /** The detector's longer side at most (a 1280-wide subtitle band is read at full size). */
    const val MAX_SIDE = 1280
    private val MEAN = floatArrayOf(0.485f, 0.456f, 0.406f)
    private val STD = floatArrayOf(0.229f, 0.224f, 0.225f)

    /** The detector's input for [image]: CHW floats and its (width, height), both multiples of 32. */
    fun detInput(image: RgbImage): Triple<FloatArray, Int, Int> {
        val scale = minOf(1.0, MAX_SIDE.toDouble() / maxOf(image.width, image.height))
        val w = maxOf(32, (image.width * scale / 32).roundToInt() * 32)
        val h = maxOf(32, (image.height * scale / 32).roundToInt() * 32)
        val out = FloatArray(3 * w * h)
        resize(image, 0, 0, image.width, image.height, w, h, out) { c, v -> (v / 255f - MEAN[c]) / STD[c] }
        return Triple(out, w, h)
    }

    /** Boxes in [image] pixels from the detector's [prob] map ([mapW] × [mapH]), sorted top to bottom, then left to right. */
    fun boxes(prob: FloatArray, mapW: Int, mapH: Int, imageW: Int, imageH: Int): List<TextBox> {
        require(prob.size >= mapW * mapH) { "map $mapW×$mapH needs ${mapW * mapH} values, got ${prob.size}" }
        val seen = BooleanArray(mapW * mapH)
        val stack = IntArray(mapW * mapH)
        val found = ArrayList<TextBox>()
        val sx = imageW.toDouble() / mapW
        val sy = imageH.toDouble() / mapH
        for (start in 0 until mapW * mapH) {
            if (seen[start] || prob[start] <= MAP_THRESHOLD) continue
            var top = 0; var n = 0; var sum = 0.0
            var x0 = mapW; var y0 = mapH; var x1 = -1; var y1 = -1
            stack[top++] = start; seen[start] = true
            while (top > 0) {
                val p = stack[--top]
                val x = p % mapW; val y = p / mapW
                n++; sum += prob[p]
                if (x < x0) x0 = x; if (x > x1) x1 = x; if (y < y0) y0 = y; if (y > y1) y1 = y
                for (q in intArrayOf(if (x > 0) p - 1 else -1, if (x < mapW - 1) p + 1 else -1, if (y > 0) p - mapW else -1, if (y < mapH - 1) p + mapW else -1)) {
                    if (q >= 0 && !seen[q] && prob[q] > MAP_THRESHOLD) { seen[q] = true; stack[top++] = q }
                }
            }
            val bw = x1 - x0 + 1; val bh = y1 - y0 + 1
            val score = (sum / n).toFloat()
            if (minOf(bw, bh) < 3 || score < BOX_THRESHOLD) continue
            val d = bw.toDouble() * bh * UNCLIP / (2.0 * (bw + bh))
            val box = TextBox(
                ((x0 - d) * sx).roundToInt().coerceIn(0, imageW), ((y0 - d) * sy).roundToInt().coerceIn(0, imageH),
                ((x1 + 1 + d) * sx).roundToInt().coerceIn(0, imageW), ((y1 + 1 + d) * sy).roundToInt().coerceIn(0, imageH), score,
            )
            if (box.height >= MIN_LINE_PX && box.width > 0) found += box
        }
        return found.sortedWith(compareBy({ it.top }, { it.left }))
    }

    /** The recogniser's input for [box] of [image]: CHW floats [REC_HEIGHT] high and its width. */
    fun recInput(image: RgbImage, box: TextBox): Pair<FloatArray, Int> {
        val w = maxOf(8, ceil(REC_HEIGHT.toDouble() * box.width / box.height).toInt())
        val out = FloatArray(3 * REC_HEIGHT * w)
        resize(image, box.left, box.top, box.width, box.height, w, REC_HEIGHT, out) { _, v -> (v / 255f - 0.5f) / 0.5f }
        return out to w
    }

    /** Greedy CTC over [steps] × [classes] probabilities: the text and its mean confidence (0 when empty). */
    fun decode(probs: FloatArray, steps: Int, classes: Int, keys: List<String>): Pair<String, Float> {
        require(classes == keys.size) { "the recogniser has $classes classes, the key list ${keys.size}" }
        val text = StringBuilder()
        var sum = 0f; var n = 0; var prev = 0
        for (t in 0 until steps) {
            var best = 0
            for (c in 1 until classes) if (probs[t * classes + c] > probs[t * classes + best]) best = c
            if (best != 0 && best != prev) { text.append(keys[best]); sum += probs[t * classes + best]; n++ }
            prev = best
        }
        return text.toString() to if (n == 0) 0f else sum / n
    }

    /** The recogniser's classes from its key file (one character a line, kept as written): blank, the keys, a space. */
    fun keys(file: String): List<String> =
        listOf("") + file.split('\n').map { it.removeSuffix("\r") }.let { if (it.lastOrNull() == "") it.dropLast(1) else it } + " "

    /** Read boxes → lines: a box whose middle lies within the current line's rows joins it (left to right, a space between). */
    fun lines(reads: List<Pair<TextBox, String>>): String {
        val lines = ArrayList<MutableList<Pair<TextBox, String>>>()
        for (r in reads.sortedBy { it.first.top }) {
            val mid = (r.first.top + r.first.bottom) / 2
            val line = lines.lastOrNull()?.takeIf { l -> l.any { mid in it.first.top until it.first.bottom } }
            if (line != null) line += r else lines += mutableListOf(r)
        }
        return lines.joinToString("\n") { l -> l.sortedBy { it.first.left }.joinToString(" ") { it.second.trim() } }
    }

    /** Bilinear resize of the [cw] × [ch] region at ([cx], [cy]) to [w] × [h] into [out] (CHW), each value through [norm]. */
    private inline fun resize(image: RgbImage, cx: Int, cy: Int, cw: Int, ch: Int, w: Int, h: Int, out: FloatArray, norm: (Int, Float) -> Float) {
        val fx = cw.toDouble() / w
        val fy = ch.toDouble() / h
        for (y in 0 until h) {
            val sy = ((y + 0.5) * fy - 0.5).coerceIn(0.0, ch - 1.0)
            val y0 = floor(sy).toInt(); val y1 = minOf(y0 + 1, ch - 1); val ay = (sy - y0).toFloat()
            for (x in 0 until w) {
                val sx = ((x + 0.5) * fx - 0.5).coerceIn(0.0, cw - 1.0)
                val x0 = floor(sx).toInt(); val x1 = minOf(x0 + 1, cw - 1); val ax = (sx - x0).toFloat()
                for (c in 0 until 3) {
                    val top = image.at(cx + x0, cy + y0, c) * (1 - ax) + image.at(cx + x1, cy + y0, c) * ax
                    val bottom = image.at(cx + x0, cy + y1, c) * (1 - ax) + image.at(cx + x1, cy + y1, c) * ax
                    out[(c * h + y) * w + x] = norm(c, top * (1 - ay) + bottom * ay)
                }
            }
        }
    }
}
