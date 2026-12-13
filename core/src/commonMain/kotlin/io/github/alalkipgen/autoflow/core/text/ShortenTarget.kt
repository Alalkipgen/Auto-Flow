package io.github.alalkipgen.autoflow.core.text

/**
 * The one ratio rule of every Shorten, in any unit (characters for Dubbing's Shorten, syllables for Recap's ✨ Shorten):
 * a text of [units] whose take of [takeMs] must fit [roomMs] may keep at most `floor(units × room ÷ take × 0.95)`,
 * at least 1. The 5 % margin covers a voice that does not shrink in step with its text. No take → [units].
 */
object ShortenTarget {
    fun max(units: Int, roomMs: Long, takeMs: Long): Int =
        if (takeMs <= 0) units else (units.toLong() * roomMs.coerceAtLeast(0) * 95 / (takeMs * 100)).toInt().coerceAtLeast(1)
}
