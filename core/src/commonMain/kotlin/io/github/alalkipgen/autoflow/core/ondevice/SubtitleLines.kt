package io.github.alalkipgen.autoflow.core.ondevice

import kotlin.math.abs

/**
 * Which on-device OCR lines are subtitles (the on-device OCR gate's fix round): the band also shows the film's own text —
 * screen labels, signs, credits, lone letters — and Gemini's prompt leaves it out, on-device OCR does not. A film's
 * subtitles share a place and a size, so the film itself says what its subtitle lines look like: the centre and the text
 * height most of its letters are read at ([look]). Where the film's subtitles are centred, a line off that centre by more
 * than [Tuning.centre] of the width is never a subtitle (signs and labels stand anywhere, a subtitle's line is centred).
 * Any other line is dropped only when at least [Tuning.strikes] of these say it is not a subtitle (one alone never does —
 * a short reply or a big line is still a subtitle): its text height outside [Tuning.minSize]…[Tuning.maxSize] × the
 * film's; fewer than [Tuning.minLetters] letters (CJK characters are letters); a confidence under [Tuning.confidence];
 * seen in fewer than [Tuning.minStrips] strips in a row. Tuned on Sintel with its own lines and made-up film text
 * (`tools/ocr-dev/`, `SubtitleLinesTuneTest`), never on Tears of Steel (the OCR gate's film); the defaults are the lenient end
 * of the best tunings, room for the next film. Shared Kotlin, the same on Android, Windows and Linux.
 */
object SubtitleLines {
    data class Tuning(
        val centre: Double = 0.04,
        val minSize: Double = 0.6,
        val maxSize: Double = 1.35,
        val minLetters: Int = 2,
        val confidence: Float = 0.7f,
        val minStrips: Int = 2,
        val strikes: Int = 2,
        /** The film's subtitles count as centred when at least this share of its letters is within [centre] (Sintel: 0.91 en, 0.81 zh). */
        val centredShare: Double = 0.5,
    )

    /**
     * The film's subtitle centre (picture px) and text height: the medians of its lines, weighted by letters; [centred] =
     * its subtitles are centred (most letters near [centre]) — else nothing is judged by where it stands.
     */
    data class Look(val centre: Double, val core: Double, val centred: Boolean = true)

    fun letters(text: String): Int = text.count { it.isLetter() }

    /** [Look] of [strips]' lines with at least [Tuning.minLetters] letters; null when there are none. */
    fun look(strips: List<List<OcrLine>>, width: Int, t: Tuning = Tuning()): Look? {
        // A line without letters weighs nothing, also when a custom tuning lets one through.
        val all = strips.flatten().filter { letters(it.text) >= t.minLetters.coerceAtLeast(1) }
        if (all.isEmpty()) return null
        val centre = median(all.map { it.centre to letters(it.text) })
        val near = all.filter { abs(it.centre - centre) <= t.centre * width }
        val share = near.sumOf { letters(it.text) }.toDouble() / all.sumOf { letters(it.text) }
        return Look(centre, median(near.ifEmpty { all }.map { it.core.toDouble() to letters(it.text) }), share >= t.centredShare)
    }

    /** How many reasons say [line] (in strip [n] of [strips]) is not a subtitle; off a centred film's centre is all of them. */
    fun strikes(line: OcrLine, n: Int, strips: List<List<OcrLine>>, width: Int, look: Look, t: Tuning = Tuning()): Int {
        if (look.centred && abs(line.centre - look.centre) > t.centre * width) return t.strikes
        var s = 0
        val size = line.core / look.core
        if (size < t.minSize || size > t.maxSize) s++
        if (letters(line.text) < t.minLetters) s++
        if (line.confidence < t.confidence) s++
        if (seen(line, n, strips) < t.minStrips) s++
        return s
    }

    /** [strips] (one list of lines per strip, in time order) with the lines that are not subtitles left out. */
    fun keep(strips: List<List<OcrLine>>, width: Int, t: Tuning = Tuning()): List<List<OcrLine>> {
        val look = look(strips, width, t) ?: return strips.map { emptyList() }
        return strips.mapIndexed { n, lines -> lines.filter { strikes(it, n, strips, width, look, t) < t.strikes } }
    }

    /** The number of strips in a row, [n]'s included, that show [line]'s text (letters and digits, any case). */
    private fun seen(line: OcrLine, n: Int, strips: List<List<OcrLine>>): Int {
        val key = norm(line.text)
        fun has(i: Int) = strips[i].any { norm(it.text) == key }
        var a = n; while (a > 0 && has(a - 1)) a--
        var b = n; while (b < strips.size - 1 && has(b + 1)) b++
        return b - a + 1
    }

    private fun norm(text: String) = text.filter { it.isLetterOrDigit() }.lowercase()

    private fun median(values: List<Pair<Double, Int>>): Double {
        val sorted = values.filter { it.second > 0 }.sortedBy { it.first }
        val half = sorted.sumOf { it.second } / 2.0
        var acc = 0.0
        for ((v, w) in sorted) { acc += w; if (acc >= half) return v }
        return sorted.last().first
    }
}
