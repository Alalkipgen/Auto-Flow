package io.github.alalkipgen.autoflow.media.render

/**
 * The fonts in a burn's fonts folder, for the characters the caption font has not (Chinese, Japanese, emoji, ♪ …).
 * Android's ffmpeg has no fontconfig, so libass there drew ☐ for them; [AssWriter.write] names, per character, a font
 * of the folder that has it ([forChar]), each at its own size. A character no font of the folder has stays in the
 * caption font: the computer's libass asks fontconfig for it, and the burn never stops for it.
 */
class FontFallback(private val faces: List<Face>) {
    /**
     * One font: its family ([FontInfo.parse]'s), libass size factor ([FontInfo.assScale]), the characters it draws
     * ([FontInfo.coverage]) and the name a `\fn` finds it by ([FontInfo.assFamily]).
     */
    class Face(val family: String, val assScale: Double, val ranges: List<IntRange>, val assName: String = family) {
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
            /** A `.ttf` / `.otf`, or a `.ttc` read as its first font; null when it cannot be read or draws nothing. */
            fun of(bytes: ByteArray): Face? {
                val info = FontInfo.parseFirst(bytes) ?: return null
                return Face(info.family, info.assScale, FontInfo.coverage(bytes) ?: return null, FontInfo.assFamily(bytes) ?: info.family)
            }
        }
    }

    /**
     * The font to draw [cp] with in a caption set in [family]: null when that font has it, none here has it, or
     * [family] is not here (nothing is known about it).
     */
    fun forChar(family: String, cp: Int): Face? {
        val main = faces.firstOrNull { it.family == family } ?: return null
        if (main.has(cp) || !needsGlyph(cp)) return null
        return faces.firstOrNull { it.family != family && it.has(cp) }
    }

    /** Whether the font [family] is here and has [cp]; null = not here. */
    fun has(family: String, cp: Int): Boolean? = faces.firstOrNull { it.family == family }?.has(cp)

    /** Whether any font here has [cp]. */
    fun any(cp: Int): Boolean = faces.any { it.has(cp) }

    companion object {
        /** A combining mark (Burmese vowel signs, medials, tones; accents), a joiner or a variation selector: drawn with the character before it. */
        fun isMark(cp: Int): Boolean = cp == 0x200C || cp == 0x200D || cp in 0xFE00..0xFE0F || cp in 0x1F3FB..0x1F3FF ||
            cp in 0xE0020..0xE007F || (cp < 0x10000 && cp.toChar().category.let {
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
