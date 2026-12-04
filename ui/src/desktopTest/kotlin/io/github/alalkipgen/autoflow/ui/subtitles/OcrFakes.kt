package io.github.alalkipgen.autoflow.ui.subtitles

import io.github.alalkipgen.autoflow.core.io.FileSystem

/** Changed-strips dedupe test doubles: a scan that draws each strip's subtitle as strokes, a cutter that writes which frames it took. */
internal object OcrFakes {
    /** A strip: a picture that moves with [frame] and, for [text], one glyph per letter — 2 px white strokes with a dark outline. */
    fun strip(text: String, frame: Int, w: Int, h: Int): ByteArray {
        val g = ByteArray(w * h) { i -> (40 + ((i % w + frame * 7) % 60)).toByte() }
        fun stroke(x0: Int, y0: Int, x1: Int, y1: Int) {
            for (y in y0 - 2 until y1 + 2) for (x in x0 - 2 until x1 + 2) if (g[y * w + x].toInt() and 0xFF != 240) g[y * w + x] = 10
            for (y in y0 until y1) for (x in x0 until x1) g[y * w + x] = 240.toByte()
        }
        text.forEachIndexed { i, c ->
            val cell = 12 + i * 12
            val v = cell + (c.code % 4) * 3
            stroke(v, 12, v + 2, 30)
            val row = 12 + (c.code / 4 % 3) * 7
            stroke(cell, row, cell + 9, row + 2)
        }
        return g
    }

    /** The scan of a video showing [truth] (at 2 fps); [seen] = false: strokes this scan cannot see. */
    fun scanner(fs: FileSystem, truth: (Long) -> String, seen: (Long) -> Boolean = { true }, scans: MutableList<String>? = null) =
        OcrStripScanner { _, start, length, w, h, out, _ ->
            scans?.add("$start+$length")
            val n = ((length * 2 + 999) / 1000).toInt()
            val bytes = ByteArray(n * w * h)
            for (i in 0 until n) {
                val at = start + i * 500L
                strip(if (seen(at)) truth(at) else "", (at / 500).toInt(), w, h).copyInto(bytes, i * w * h)
            }
            fs.writeDurably(out, bytes)
            null
        }

    /** Writes `<start>|<picks>` as the sheet. */
    fun cutter(fs: FileSystem, cuts: MutableList<String>? = null) = OcrSheetCutter { movie, start, length, picks, out, _ ->
        cuts?.add("$movie|$start+$length|${picks.joinToString(",")}")
        fs.writeDurably(out.replace("%02d", "01"), "$start|${picks.joinToString(",")}".encodeToByteArray())
        null
    }

    /** The source time of strip [k] (1 = top) of a sheet [cutter] wrote; null = a magenta strip. */
    fun time(sheet: ByteArray, k: Int): Long? {
        val (start, picks) = sheet.decodeToString().split("|")
        return picks.split(",").map { it.toInt() }.getOrNull(k - 1)?.let { start.toLong() + it * 500L }
    }

    fun start(sheet: ByteArray): Long = sheet.decodeToString().substringBefore("|").toLong()
}
