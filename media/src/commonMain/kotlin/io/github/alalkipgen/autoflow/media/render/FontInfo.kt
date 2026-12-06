package io.github.alalkipgen.autoflow.media.render

/**
 * Family name and libass size factor of a TrueType/OpenType font file. libass sizes a font so that
 * usWinAscent + usWinDescent equals the ASS Fontsize, so an em of sizePx needs
 * Fontsize = sizePx × assScale with assScale = (usWinAscent + usWinDescent) / unitsPerEm
 * (Noto Sans Myanmar 2.184, Pyidaungsu 1.724). Only the name, head, OS/2 and cmap tables are read; a collection
 * (.ttc) is read as its first font.
 */
data class FontInfo(val family: String, val assScale: Double) {
    companion object {
        /** Null for anything that is not a font with those tables (damaged files). */
        fun parse(bytes: ByteArray): FontInfo? = runCatching { read(Bytes(bytes), face(Bytes(bytes))) }.getOrNull()

        /** OS/2 usWeightClass (400 regular, 700 bold) of a font [parse] accepts; null otherwise. */
        fun weightClass(bytes: ByteArray): Int? = runCatching {
            val b = Bytes(bytes)
            val at = face(b)
            if (read(b, at) == null) return null
            b.u16(tables(b, at).getValue("OS/2") + 4)
        }.getOrNull()

        /**
         * The characters the font has, as sorted code point ranges (first to last, inclusive) from its Unicode
         * cmap (format 12, else format 4); null when it has none or cannot be read.
         */
        fun coverage(bytes: ByteArray): List<IntRange>? = runCatching {
            val b = Bytes(bytes)
            val cmap = tables(b, face(b))["cmap"] ?: return null
            val subtables = (0 until b.u16(cmap + 2)).map { i ->
                val r = cmap + 4 + 8 * i
                Triple(b.u16(r), b.u16(r + 2), cmap + b.u32(r + 4).toInt())
            }
            val unicode = subtables.filter { (p, e, _) -> p == 0 || (p == 3 && (e == 1 || e == 10)) }.map { it.third }
            val f12 = unicode.firstOrNull { b.u16(it) == 12 }
            val ranges = if (f12 != null) {
                (0 until b.u32(f12 + 12).toInt()).map { g -> val r = f12 + 16 + 12 * g; b.u32(r).toInt()..b.u32(r + 4).toInt() }
            } else {
                val f4 = unicode.firstOrNull { b.u16(it) == 4 } ?: return null
                val segs = b.u16(f4 + 6) / 2
                (0 until segs).map { s -> b.u16(f4 + 14 + 2 * segs + 2 + 2 * s)..b.u16(f4 + 14 + 2 * s) }.filter { it.first != 0xFFFF }
            }
            ranges.filter { !it.isEmpty() }.sortedBy { it.first }.ifEmpty { null }
        }.getOrNull()

        /** Where the (first) font's table directory starts: 0, or the first offset of a ttcf collection. */
        private fun face(b: Bytes): Int = if (b.tag(0) == "ttcf") b.u32(12).toInt() else 0

        private fun tables(b: Bytes, at: Int): Map<String, Int> = (0 until b.u16(at + 4)).associate { i ->
            val rec = at + 12 + 16 * i
            b.tag(rec) to b.u32(rec + 8).toInt()
        }

        private fun read(b: Bytes, at: Int): FontInfo? {
            val version = b.u32(at)
            if (version != 0x00010000L && version != 0x4F54544FL /* OTTO */ && version != 0x74727565L /* true */) return null
            val tables = tables(b, at)
            val head = tables["head"] ?: return null
            val os2 = tables["OS/2"] ?: return null
            val name = tables["name"] ?: return null
            val unitsPerEm = b.u16(head + 18)
            if (unitsPerEm == 0) return null
            val scale = (b.u16(os2 + 74) + b.u16(os2 + 76)).toDouble() / unitsPerEm
            val family = family(b, name) ?: return null
            return FontInfo(family, scale)
        }

        /** nameID 16 (typographic family), else 1 (family); Windows Unicode (UTF-16BE) records first, then Mac Roman. */
        private fun family(b: Bytes, table: Int): String? {
            val count = b.u16(table + 2)
            val strings = table + b.u16(table + 4)
            val records = (0 until count).map { i ->
                val r = table + 6 + 12 * i
                NameRecord(b.u16(r), b.u16(r + 6), strings + b.u16(r + 10), b.u16(r + 8))
            }
            for (id in listOf(16, 1)) {
                records.firstOrNull { it.nameId == id && (it.platform == 3 || it.platform == 0) }?.let { r ->
                    return buildString { for (k in 0 until r.length / 2) append(b.u16(r.offset + 2 * k).toChar()) }
                }
                records.firstOrNull { it.nameId == id && it.platform == 1 }?.let { r ->
                    return buildString { for (k in 0 until r.length) append(b.u8(r.offset + k).toChar()) }
                }
            }
            return null
        }

        private data class NameRecord(val platform: Int, val nameId: Int, val offset: Int, val length: Int)

        private class Bytes(val a: ByteArray) {
            fun u8(i: Int): Int = a[i].toInt() and 0xFF
            fun u16(i: Int): Int = (u8(i) shl 8) or u8(i + 1)
            fun u32(i: Int): Long = (u16(i).toLong() shl 16) or u16(i + 2).toLong()
            fun tag(i: Int): String = (0 until 4).map { u8(i + it).toChar() }.joinToString("")
        }
    }
}

/**
 * Fonts for the letters the caption font has not (Android's ffmpeg has no font fallback: such letters, Chinese or
 * ♪, came out as boxes). The burn names them in the .ass ([AssWriter.write]'s fallback), each at its own size, so
 * every device draws the same; [missing] lists what no font has.
 */
class FontFallback(private val faces: List<Face>) {
    /** One font: its family, libass size factor and characters. */
    class Face(val family: String, val assScale: Double, val ranges: List<IntRange>) {
        fun has(cp: Int): Boolean {
            var lo = 0
            var hi = ranges.size - 1
            while (lo <= hi) {
                val mid = (lo + hi) / 2
                val r = ranges[mid]
                when {
                    cp < r.first -> hi = mid - 1
                    cp > r.last -> lo = mid + 1
                    else -> return true
                }
            }
            return false
        }

        companion object {
            fun of(bytes: ByteArray): Face? {
                val info = FontInfo.parse(bytes) ?: return null
                return Face(info.family, info.assScale, FontInfo.coverage(bytes) ?: return null)
            }
        }
    }

    /** The font to draw [cp] with in a caption set in [family]: null when that font has it (or it is not known). */
    fun forChar(family: String, cp: Int): Face? {
        val main = faces.firstOrNull { it.family == family } ?: return null
        if (main.has(cp) || !needsGlyph(cp)) return null
        return faces.firstOrNull { it !== main && it.has(cp) }
    }

    /** Whether the font [family] is here and has [cp]; null = not here. */
    fun has(family: String, cp: Int): Boolean? = faces.firstOrNull { it.family == family }?.has(cp)

    /** The characters of [text] that neither [family] nor any other font here has. */
    fun missing(family: String, text: String): Set<String> {
        val main = faces.firstOrNull { it.family == family } ?: return emptySet()
        return codePoints(text).filter { needsGlyph(it) && !main.has(it) && faces.none { f -> f.has(it) } }
            .map { cpString(it) }.toSet()
    }

    companion object {
        /** A combining mark (Burmese vowel signs, medials, tones; accents) or a joiner: drawn with the letter before it. */
        fun isMark(cp: Int): Boolean = cp == 0x200C || cp == 0x200D || cp in 0xFE00..0xFE0F ||
            (cp < 0x10000 && cp.toChar().category.let {
                it == CharCategory.NON_SPACING_MARK || it == CharCategory.COMBINING_SPACING_MARK || it == CharCategory.ENCLOSING_MARK
            })

        /** Spaces, joiners and line breaks need no glyph. */
        fun needsGlyph(cp: Int): Boolean = !(cp <= 0x20 || cp in 0x200B..0x200F || cp == 0x2060 || cp == 0xFEFF || cp in 0xFE00..0xFE0F)

        fun codePoints(text: String): List<Int> {
            val out = mutableListOf<Int>()
            var i = 0
            while (i < text.length) {
                val c = text[i]
                if (c.isHighSurrogate() && i + 1 < text.length && text[i + 1].isLowSurrogate()) {
                    out += ((c.code - 0xD800) shl 10) + (text[i + 1].code - 0xDC00) + 0x10000; i += 2
                } else { out += c.code; i++ }
            }
            return out
        }

        fun cpString(cp: Int): String = if (cp < 0x10000) cp.toChar().toString()
            else charArrayOf((0xD800 + ((cp - 0x10000) shr 10)).toChar(), (0xDC00 + ((cp - 0x10000) and 0x3FF)).toChar()).concatToString()
    }
}
