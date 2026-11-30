package io.github.alalkipgen.autoflow.core.text

/**
 * Burmese number words for speech (P11-5a, next-level §6.2): integers 0 … 9,999,999 and decimals. Pure Kotlin, the
 * same on every platform. Places ဆယ် / ရာ / ထောင် take the creaky tone (ဆယ့် / ရာ့ / ထောင့်) when more digits follow;
 * the numbers 10–19 are read without a leading တစ် (ဆယ်, ဆယ့်ငါး). Myanmar digits ၀–၉ count as digits.
 */
object MyNumberWords {
    const val MAX = 9_999_999L

    private val DIGITS = listOf("သုည", "တစ်", "နှစ်", "သုံး", "လေး", "ငါး", "ခြောက်", "ခုနစ်", "ရှစ်", "ကိုး")

    /** Place words from 10⁶ down to 10¹, with their creaky form (or the same word when it has none). */
    private val PLACES = listOf(
        1_000_000L to ("သန်း" to "သန်း"), 100_000L to ("သိန်း" to "သိန်း"), 10_000L to ("သောင်း" to "သောင်း"),
        1_000L to ("ထောင်" to "ထောင့်"), 100L to ("ရာ" to "ရာ့"), 10L to ("ဆယ်" to "ဆယ့်"),
    )

    const val POINT = "ဒသမ"

    /** The word for one digit 0–9. */
    fun digit(d: Int): String = DIGITS[d]

    /** [n] in words, or null outside 0 … [MAX]. */
    fun integer(n: Long): String? {
        if (n < 0 || n > MAX) return null
        if (n == 0L) return DIGITS[0]
        val out = StringBuilder()
        var rest = n
        for ((place, words) in PLACES) {
            val d = (rest / place).toInt()
            rest %= place
            if (d == 0) continue
            // 10–19: no leading တစ် before ဆယ်.
            if (!(place == 10L && d == 1 && n < 20)) out.append(DIGITS[d])
            out.append(if (rest > 0) words.second else words.first)
        }
        if (rest > 0) out.append(DIGITS[rest.toInt()])
        return out.toString()
    }

    /** `3.5` → သုံးဒသမငါး: the whole part in words, then ဒသမ and each decimal digit on its own. Null when not a number. */
    fun decimal(whole: Long, fraction: String): String? {
        if (fraction.isEmpty() || fraction.any { toAscii(it) !in '0'..'9' }) return null
        val head = integer(whole) ?: return null
        return head + POINT + fraction.map { DIGITS[toAscii(it) - '0'] }.joinToString("")
    }

    /** A Myanmar digit ၀–၉ as its ASCII digit; any other character unchanged. */
    fun toAscii(c: Char): Char = if (c in '\u1040'..'\u1049') '0' + (c - '\u1040') else c

    fun isDigit(c: Char): Boolean = c in '0'..'9' || c in '\u1040'..'\u1049'
}
