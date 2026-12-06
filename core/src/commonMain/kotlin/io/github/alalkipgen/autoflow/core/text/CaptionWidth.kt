package io.github.alalkipgen.autoflow.core.text

/**
 * How wide a caption line is drawn, in em (1 em = the caption's font size), the same on every device and at every
 * output size, so a line is broken the same in the preview, the export and the command-line render.
 *
 * Burmese and ASCII use per-character advances, the widest of the built-in fonts (Pyidaungsu and Noto Sans Myanmar,
 * regular and bold; ASCII also DejaVu Sans, the usual fallback): measured against libass, a line is never wider than
 * this and at most about a fifth narrower. Combining marks take no room, nor does a Burmese consonant stacked under the
 * one before (after a virama) or a kinzi (င with asat and virama, drawn over the next letter); Chinese, Japanese and
 * Korean characters are 1 em; anything else 0.6 em.
 */
object CaptionWidth {
    /** The width of [text] in em. */
    fun em(text: CharSequence): Double = em(text, 0, text.length)

    /** The width of the characters [from] (inclusive) to [to] (exclusive) of [text] in em. */
    fun em(text: CharSequence, from: Int, to: Int): Double {
        var milli = 0
        for (i in from until to) milli += milli(text, i)
        return milli / 1000.0
    }

    /** The widest line of [text] (lines end at a line break) in em. */
    fun widestLineEm(text: String): Double = text.split('\n').maxOfOrNull { em(it.trim()) } ?: 0.0

    /** The width of [text]'s character at [i], in thousandths of an em; its neighbours tell a stacked letter or a kinzi. */
    private fun milli(text: CharSequence, i: Int): Int {
        val c = text[i]
        if (c !in '\u1000'..'\u109F') return milli(c)
        if (i > 0 && text[i - 1] == VIRAMA) return 0
        if (c == '\u1004' && i + 2 < text.length && text[i + 1] == ASAT && text[i + 2] == VIRAMA) return 0
        return MYANMAR[c.code - 0x1000]
    }

    private fun milli(c: Char): Int = when {
        c in '\u1000'..'\u109F' -> MYANMAR[c.code - 0x1000]
        c in ' '..'~' -> ASCII[c.code - 0x20]
        c.isLowSurrogate() -> 0
        c.isHighSurrogate() -> 1000
        c.category == CharCategory.NON_SPACING_MARK || c.category == CharCategory.ENCLOSING_MARK || c.category == CharCategory.FORMAT -> 0
        wide(c) -> 1000
        else -> 600
    }

    /** Chinese, Japanese and Korean letters and their full-width punctuation. */
    private fun wide(c: Char): Boolean = c in '\u1100'..'\u115F' || c in '\u2E80'..'\uA4CF' || c in '\uAC00'..'\uD7A3' ||
        c in '\uF900'..'\uFAFF' || c in '\uFE30'..'\uFE4F' || c in '\uFF00'..'\uFF60' || c in '\uFFE0'..'\uFFE6'

    private const val VIRAMA = '\u1039'
    private const val ASAT = '\u103A'

    /** U+1000 to U+109F, thousandths of an em. */
    private val MYANMAR = intArrayOf(
        1124, 699, 689, 1125, 661, 698, 1127, 698, 915, 980, 1109, 679, 660, 679, 712, 1354,
        1124, 1125, 665, 698, 609, 698, 697, 701, 1124, 697, 1126, 698, 1126, 698, 1127, 1124,
        679, 1068, 1123, 1100, 1393, 663, 663, 631, 763, 1418, 2491, 317, 475, 0, 0, 0,
        0, 632, 0, 0, 0, 0, 0, 0, 383, 0, 0, 310, 331, 0, 0, 1584,
        665, 625, 728, 625, 625, 763, 763, 649, 665, 763, 305, 526, 679, 1014, 660, 1291,
        689, 697, 696, 681, 660, 664, 488, 758, 0, 0, 625, 915, 685, 665, 0, 0,
        0, 738, 339, 661, 424, 698, 665, 445, 401, 458, 454, 454, 454, 458, 1352, 1102,
        1104, 0, 0, 0, 0, 703, 700, 699, 1125, 1126, 1104, 1126, 1129, 1128, 1099, 698,
        1124, 665, 0, 339, 604, 0, 0, 405, 385, 385, 485, 385, 728, 0, 698, 385,
        763, 646, 692, 734, 749, 745, 732, 555, 665, 665, 385, 405, 490, 5, 401, 1013,
    )

    /** U+0020 to U+007E, thousandths of an em. */
    private val ASCII = intArrayOf(
        318, 401, 460, 838, 636, 950, 780, 275, 390, 390, 500, 838, 318, 361, 318, 350,
        636, 636, 636, 636, 636, 636, 636, 636, 636, 636, 337, 337, 838, 838, 838, 531,
        1000, 684, 686, 698, 770, 632, 575, 775, 752, 295, 480, 656, 557, 863, 748, 787,
        603, 787, 695, 635, 611, 732, 684, 989, 685, 611, 685, 390, 350, 390, 838, 500,
        542, 613, 635, 550, 635, 615, 352, 635, 634, 278, 278, 579, 278, 974, 634, 612,
        635, 635, 411, 521, 392, 634, 592, 818, 592, 592, 525, 636, 337, 636, 838,
    )
}
