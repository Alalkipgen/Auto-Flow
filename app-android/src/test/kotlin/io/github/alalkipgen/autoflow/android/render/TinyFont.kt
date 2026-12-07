package io.github.alalkipgen.autoflow.android.render

/**
 * A tiny font file for tests: only the tables Auto Flow reads for a fallback font (`head`, `OS/2`, `name`, `cmap`
 * format 12, and `glyf` / `loca` with a 2-byte outline per glyph). [Outlines.EMPTY] is a colour font whose base glyphs
 * are empty (COLRv1), [Outlines.NONE] one of bitmaps only (Android's Noto Color Emoji): libass draws neither.
 * [collection] wraps it as a one-font `.ttc`, as Android's Noto Sans CJK.
 */
object TinyFont {
    enum class Outlines { GLYF, EMPTY, NONE }

    fun bytes(family: String, ranges: List<IntRange>, unitsPerEm: Int = 1000, ascent: Int = 900, descent: Int = 300,
              outlines: Outlines = Outlines.GLYF): ByteArray {
        val head = ByteArray(54).also { put16(it, 18, unitsPerEm) } // indexToLocFormat 0: short `loca`
        // Each range maps to glyphs 1…n; glyph 0 (.notdef) and the rest 2 bytes each, or all empty.
        val glyphs = 1 + (ranges.maxOfOrNull { it.last - it.first + 1 } ?: 0)
        val loca = ByteArray(2 * (glyphs + 1)).also { l ->
            for (g in 0..glyphs) put16(l, 2 * g, if (outlines == Outlines.EMPTY || g == 0) 0 else g)
        }
        val glyf = ByteArray(if (outlines == Outlines.EMPTY) 0 else 2 * glyphs)
        val os2 = ByteArray(96).also { put16(it, 4, 400); put16(it, 74, ascent); put16(it, 76, descent) }
        val utf16 = family.flatMap { listOf((it.code shr 8).toByte(), it.code.toByte()) }.toByteArray()
        val name = ByteArray(18 + utf16.size).also {
            put16(it, 2, 1); put16(it, 4, 18)
            put16(it, 6, 3); put16(it, 8, 1); put16(it, 10, 0x409); put16(it, 12, 1); put16(it, 14, utf16.size); put16(it, 16, 0)
            utf16.copyInto(it, 18)
        }
        val cmap = ByteArray(12 + 16 + 12 * ranges.size).also {
            put16(it, 2, 1); put16(it, 4, 3); put16(it, 6, 10); put32(it, 8, 12)
            put16(it, 12, 12); put32(it, 16, 16 + 12 * ranges.size); put32(it, 24, ranges.size)
            ranges.forEachIndexed { i, r -> val at = 28 + 12 * i; put32(it, at, r.first); put32(it, at + 4, r.last); put32(it, at + 8, 1) }
        }
        val tables = listOf("OS/2" to os2, "cmap" to cmap, "head" to head, "name" to name) +
            if (outlines == Outlines.NONE) listOf("CBDT" to ByteArray(8)) else listOf("glyf" to glyf, "loca" to loca)
        var offset = 12 + 16 * tables.size
        val out = java.io.ByteArrayOutputStream()
        val dir = ByteArray(offset).also { put32(it, 0, 0x00010000); put16(it, 4, tables.size) }
        val body = java.io.ByteArrayOutputStream()
        tables.forEachIndexed { i, (tag, data) ->
            val rec = 12 + 16 * i
            tag.encodeToByteArray().copyInto(dir, rec)
            put32(dir, rec + 8, offset); put32(dir, rec + 12, data.size)
            val padded = data.copyOf((data.size + 3) / 4 * 4)
            body.write(padded); offset += padded.size
        }
        out.write(dir); out.write(body.toByteArray())
        return out.toByteArray()
    }

    /** [ttf] as a one-font `ttcf` collection: a 16-byte header, every table offset moved by it. */
    fun collection(ttf: ByteArray): ByteArray {
        val out = ByteArray(16 + ttf.size)
        "ttcf".encodeToByteArray().copyInto(out, 0)
        put16(out, 4, 1); put32(out, 8, 1); put32(out, 12, 16)
        ttf.copyInto(out, 16)
        val tables = ((ttf[4].toInt() and 0xFF) shl 8) or (ttf[5].toInt() and 0xFF)
        for (t in 0 until tables) {
            val at = 16 + 12 + 16 * t + 8
            val old = ((out[at].toLong() and 0xFF) shl 24) or ((out[at + 1].toLong() and 0xFF) shl 16) or
                ((out[at + 2].toLong() and 0xFF) shl 8) or (out[at + 3].toLong() and 0xFF)
            put32(out, at, (old + 16).toInt())
        }
        return out
    }

    private fun put16(b: ByteArray, at: Int, v: Int) { b[at] = (v shr 8).toByte(); b[at + 1] = v.toByte() }
    private fun put32(b: ByteArray, at: Int, v: Int) { put16(b, at, v ushr 16); put16(b, at + 2, v and 0xFFFF) }
}
