package io.github.alalkipgen.autoflow.core.text

/**
 * Caption Fit's text measure: how wide a caption line is in em, from a font's own advance widths (its `cmap` and
 * `hmtx` tables), so the same text breaks the same way on the phone, on the PC and in a command-line render.
 *
 * libass shapes Burmese with HarfBuzz; for plain text the shaped width is the sum of the advances (a 1191 px line
 * measures 1188 px of ink at 100 px em). A stacked consonant (virama U+1039 and the consonant after it) and a kinzi
 * (င + asat + virama) are drawn as zero-width marks on the letter beside them, so they add nothing here. A character
 * the font lacks takes the width it has in Pyidaungsu (the fallback the apps draw with), then a fixed guess.
 * [lineEm] is libass's line height in em: `usWinAscent + usWinDescent` over the em (Pyidaungsu 1.72, Noto Sans
 * Myanmar 2.18), the same as `FontInfo.assScale`.
 */
class CaptionWidths internal constructor(val unitsPerEm: Int, val lineUnits: Int, internal val ranges: List<Range>) {
    /** Advances in font units for the code points [first] … from a space-separated list (-1 = no glyph). */
    class Range(val first: Int, advances: String) {
        internal val units: IntArray = advances.split(' ').map { it.toInt() }.toIntArray()
        operator fun contains(cp: Int) = cp - first in units.indices
        fun units(cp: Int): Int = units[cp - first]
    }

    /** libass's line height as a share of the em. */
    val lineEm: Float get() = lineUnits.toFloat() / unitsPerEm

    /** The font has a glyph for [cp] (within the measured ranges). */
    fun has(cp: Int): Boolean = advance(cp) != null

    /** [cp]'s advance in em, or null when the font has no glyph for it. */
    fun advance(cp: Int): Double? = ranges.firstOrNull { cp in it }?.units(cp)?.takeIf { it >= 0 }?.let { it.toDouble() / unitsPerEm }

    /** The width of one line of [text] in em (a line break counts as nothing; measure each line on its own). */
    fun em(text: String): Double {
        var sum = 0.0
        var i = 0
        while (i < text.length) {
            val cp = codePointAt(text, i)
            val n = if (cp > 0xFFFF) 2 else 1
            when {
                // Kinzi: င + asat + virama sits above the next consonant, which is counted on its own.
                cp == 0x1004 && text.getOrNull(i + 1) == ASAT && text.getOrNull(i + 2) == VIRAMA -> { i += 3; continue }
                // A stacked consonant: the virama and the consonant under the one before.
                cp == VIRAMA.code -> { i += 1 + (if (i + 1 < text.length) 1 else 0); continue }
                cp == '\n'.code || cp in ZERO_WIDTH -> Unit
                else -> sum += advance(cp) ?: FALLBACK.takeIf { it !== this }?.advance(cp) ?: guess(cp)
            }
            i += n
        }
        return sum
    }

    /** The widest of [text]'s lines in em. */
    fun widestEm(text: String): Double = text.split('\n').maxOfOrNull { em(it.trim()) } ?: 0.0

    companion object {
        /** Pyidaungsu Regular: the default and the fallback for every font that is not built in. */
        val PYIDAUNGSU: CaptionWidths get() = CaptionWidthTables.PYIDAUNGSU
        val NOTO_SANS_MYANMAR: CaptionWidths get() = CaptionWidthTables.NOTO_SANS_MYANMAR
        private val FALLBACK: CaptionWidths get() = CaptionWidthTables.PYIDAUNGSU

        /** The measure for a font family: the built-in Noto Sans Myanmar by its name, Pyidaungsu for everything else. */
        fun of(family: String?): CaptionWidths =
            if (family?.lowercase()?.replace(" ", "")?.contains("notosansmyanmar") == true) NOTO_SANS_MYANMAR else PYIDAUNGSU

        private const val VIRAMA = '\u1039'
        private const val ASAT = '\u103A'
        private val ZERO_WIDTH = setOf(0x200B, 0x200C, 0x200D, 0x2060, 0xFEFF)

        /** A character neither font has: marks take no room, wide scripts and emoji a full em, anything else 0.6 em. */
        private fun guess(cp: Int): Double = when {
            cp in 0x0300..0x036F || cp in 0x1000..0x109F -> 0.0
            cp >= 0x2E80 -> 1.0
            else -> 0.6
        }

        /** The fallback font's family (libass is told to draw a character the caption font lacks in it). */
        const val FALLBACK_FAMILY = "Pyidaungsu"

        fun codePointAt(s: String, i: Int): Int {
            val c = s[i]
            if (c.isHighSurrogate() && i + 1 < s.length && s[i + 1].isLowSurrogate()) return 0x10000 + ((c.code - 0xD800) shl 10) + (s[i + 1].code - 0xDC00)
            return c.code
        }
    }
}

/**
 * Reads the advance widths of a TrueType / OpenType font: `head` (em), `OS/2` (line height), `hhea` + `hmtx`
 * (advances) and `cmap` (format 4 and 12, Unicode). Pure Kotlin, so every platform reads the same numbers; the
 * built-in tables are checked against it.
 */
object FontWidths {
    /** [bytes]' advances for every code point in [ranges] (first to last, inclusive); null for a font it cannot read. */
    fun read(bytes: ByteArray, ranges: List<IntRange>): CaptionWidths? = runCatching {
        val b = bytes
        fun u16(o: Int) = ((b[o].toInt() and 0xFF) shl 8) or (b[o + 1].toInt() and 0xFF)
        fun u32(o: Int) = (u16(o).toLong() shl 16) or u16(o + 2).toLong()
        val tables = (0 until u16(4)).associate { i ->
            val rec = 12 + 16 * i
            (0 until 4).map { b[rec + it].toInt().toChar() }.joinToString("") to u32(rec + 8).toInt()
        }
        val head = tables.getValue("head")
        val hhea = tables.getValue("hhea")
        val hmtx = tables.getValue("hmtx")
        val os2 = tables.getValue("OS/2")
        val cmap = tables.getValue("cmap")
        val upem = u16(head + 18)
        val metrics = u16(hhea + 34)
        fun advance(glyph: Int) = u16(hmtx + 4 * minOf(glyph, metrics - 1))
        // The Unicode subtable: format 12 (full repertoire) first, else format 4 (BMP).
        val subtables = (0 until u16(cmap + 2)).map { i -> cmap + u32(cmap + 4 + 8 * i + 4).toInt() }
        val f12 = subtables.firstOrNull { u16(it) == 12 }
        val f4 = subtables.firstOrNull { u16(it) == 4 }
        fun glyph(cp: Int): Int {
            if (f12 != null) {
                val groups = u32(f12 + 12).toInt()
                for (g in 0 until groups) {
                    val o = f12 + 16 + 12 * g
                    val start = u32(o).toInt(); val end = u32(o + 4).toInt()
                    if (cp in start..end) return u32(o + 8).toInt() + (cp - start)
                }
                return 0
            }
            val t = f4 ?: return 0
            if (cp > 0xFFFF) return 0
            val segs = u16(t + 6) / 2
            val ends = t + 14
            val starts = ends + 2 * segs + 2
            val deltas = starts + 2 * segs
            val offsets = deltas + 2 * segs
            for (s in 0 until segs) {
                if (cp > u16(ends + 2 * s)) continue
                val start = u16(starts + 2 * s)
                if (cp < start) return 0
                val delta = u16(deltas + 2 * s)
                val ro = u16(offsets + 2 * s)
                if (ro == 0) return (cp + delta) and 0xFFFF
                val g = u16(offsets + 2 * s + ro + 2 * (cp - start))
                return if (g == 0) 0 else (g + delta) and 0xFFFF
            }
            return 0
        }
        CaptionWidths(upem, u16(os2 + 74) + u16(os2 + 76), ranges.map { r ->
            CaptionWidths.Range(r.first, r.joinToString(" ") { cp -> glyph(cp).let { g -> if (g == 0) -1 else advance(g) }.toString() })
        })
    }.getOrNull()
}
