package io.github.alalkipgen.autoflow.media.render

/**
 * Family name and libass size factor of a TrueType/OpenType font file. libass sizes a font so that
 * `usWinAscent + usWinDescent` equals the ASS `Fontsize`, so an em of `sizePx` needs
 * `Fontsize = sizePx × assScale` with `assScale = (usWinAscent + usWinDescent) / unitsPerEm`
 * (Noto Sans Myanmar 2.184, Pyidaungsu 1.724). Only the `name`, `head` and `OS/2` tables are read ([coverage]: `cmap`
 * and the outlines' `loca`).
 */
data class FontInfo(val family: String, val assScale: Double) {
    companion object {
        /** Null for anything that is not a single sfnt font with those tables (collections, damaged files). */
        fun parse(bytes: ByteArray): FontInfo? = runCatching { read(Bytes(bytes), 0) }.getOrNull()

        /** As [parse], but a collection (`.ttc`, such as Android's Noto Sans CJK) is read as its first font ([FontFallback]). */
        fun parseFirst(bytes: ByteArray): FontInfo? = runCatching { val b = Bytes(bytes); read(b, first(b)) }.getOrNull()

        /**
         * The characters the font (a collection's first) can draw, as sorted code point ranges (first to last,
         * inclusive) from its Unicode `cmap` (format 12, else format 4); null when it has none or cannot be read.
         * libass draws outlines only, so a character counts when its glyph has one (`glyf` / `CFF`), or is a space:
         * a font of bitmaps only (Android's Noto Color Emoji) has none, and an empty colour base glyph (COLRv1) is not one.
         */
        fun coverage(bytes: ByteArray): List<IntRange>? = runCatching {
            val b = Bytes(bytes)
            val t = records(b, first(b))
            val cmap = t["cmap"]?.first ?: return null
            val drawn: (Int) -> Boolean = outlines(b, t) ?: return null
            val subtables = (0 until b.u16(cmap + 2)).map { i ->
                val r = cmap + 4 + 8 * i
                Triple(b.u16(r), b.u16(r + 2), cmap + b.u32(r + 4).toInt())
            }
            val unicode = subtables.filter { (p, e, _) -> p == 0 || (p == 3 && (e == 1 || e == 10)) }.map { it.third }
            // Each mapped range with its glyph for a code point in it.
            val f12 = unicode.firstOrNull { b.u16(it) == 12 }
            val mapped: List<Pair<IntRange, (Int) -> Int>> = if (f12 != null) {
                (0 until b.u32(f12 + 12).toInt()).map { g ->
                    val r = f12 + 16 + 12 * g
                    val start = b.u32(r).toInt()
                    val glyph = b.u32(r + 8).toInt()
                    start..b.u32(r + 4).toInt() to { cp: Int -> glyph + (cp - start) }
                }
            } else {
                val f4 = unicode.firstOrNull { b.u16(it) == 4 } ?: return null
                val segs = b.u16(f4 + 6) / 2
                (0 until segs).map { k ->
                    val start = b.u16(f4 + 16 + 2 * segs + 2 * k)
                    val delta = b.u16(f4 + 16 + 4 * segs + 2 * k)
                    val rangeAt = f4 + 16 + 6 * segs + 2 * k
                    val rangeOffset = b.u16(rangeAt)
                    start..b.u16(f4 + 14 + 2 * k) to { cp: Int ->
                        if (rangeOffset == 0) (cp + delta) and 0xFFFF
                        else b.u16(rangeAt + rangeOffset + 2 * (cp - start)).let { g -> if (g == 0) 0 else (g + delta) and 0xFFFF }
                    }
                }.filter { it.first.first != 0xFFFF }
            }
            val out = mutableListOf<IntRange>()
            var from = -1
            var to = -2
            for ((range, glyph) in mapped.filter { !it.first.isEmpty() }.sortedBy { it.first.first }) {
                for (cp in range) {
                    val g = glyph(cp)
                    if (g == 0 || !(drawn(g) || blank(cp))) continue
                    if (cp == to + 1) to = cp else { if (from >= 0) out += from..to; from = cp; to = cp }
                }
            }
            if (from >= 0) out += from..to
            out.ifEmpty { null }
        }.getOrNull()

        /**
         * The `\fn` name libass finds a font by: its family (nameID 1; libass matches that and the full name, not the
         * typographic family [parse] prefers) of the (first) font; null when it cannot be read.
         */
        fun assFamily(bytes: ByteArray): String? = runCatching {
            val b = Bytes(bytes)
            val at = first(b)
            name(b, tables(b, at)["name"] ?: return null, listOf(1))
        }.getOrNull()

        /** Whether glyph `g` has an outline: by its `loca` length in a `glyf` font, any glyph of a `CFF` one; null = no outlines. */
        private fun outlines(b: Bytes, t: Map<String, Pair<Int, Int>>): ((Int) -> Boolean)? {
            val glyf = t["glyf"]
            val loca = t["loca"]
            val head = t["head"]
            if (glyf != null && loca != null && head != null) {
                val long = b.u16(head.first + 50) != 0
                val entries = if (long) loca.second / 4 else loca.second / 2
                fun offset(i: Int): Long = if (long) b.u32(loca.first + 4 * i) else 2L * b.u16(loca.first + 2 * i)
                return { g -> g + 1 < entries && offset(g + 1) > offset(g) }
            }
            if ("CFF " in t || "CFF2" in t) return { _ -> true }
            return null
        }

        /** Spaces and format characters (joiners, tags) draw nothing, so an empty glyph is right for them. */
        private fun blank(cp: Int): Boolean = cp in 0xE0000..0xE007F ||
            (cp < 0x10000 && cp.toChar().let { it.isWhitespace() || it.category == CharCategory.FORMAT || it.category == CharCategory.SPACE_SEPARATOR })

        /** OS/2 `usWeightClass` (400 regular, 700 bold) of a font [parse] accepts; null otherwise. */
        fun weightClass(bytes: ByteArray): Int? = runCatching {
            val b = Bytes(bytes)
            if (read(b, 0) == null) return null
            b.u16(tables(b, 0).getValue("OS/2") + 4)
        }.getOrNull()

        /** Where the (first) font's table directory starts: 0, or a `ttcf` collection's first offset. */
        private fun first(b: Bytes): Int = if (b.tag(0) == "ttcf") b.u32(12).toInt() else 0

        private fun tables(b: Bytes, at: Int): Map<String, Int> = records(b, at).mapValues { it.value.first }

        /** Each table's offset and length. */
        private fun records(b: Bytes, at: Int): Map<String, Pair<Int, Int>> = (0 until b.u16(at + 4)).associate { i ->
            val rec = at + 12 + 16 * i
            b.tag(rec) to (b.u32(rec + 8).toInt() to b.u32(rec + 12).toInt())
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
        private fun family(b: Bytes, table: Int): String? = name(b, table, listOf(16, 1))

        /** The first of [ids] the `name` table has. */
        private fun name(b: Bytes, table: Int, ids: List<Int>): String? {
            val count = b.u16(table + 2)
            val strings = table + b.u16(table + 4)
            val records = (0 until count).map { i ->
                val r = table + 6 + 12 * i
                NameRecord(b.u16(r), b.u16(r + 6), strings + b.u16(r + 10), b.u16(r + 8))
            }
            for (id in ids) {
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
