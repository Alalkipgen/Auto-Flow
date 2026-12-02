package io.github.alalkipgen.autoflow.core.quality

import io.github.alalkipgen.autoflow.core.audio.AudioCheck
import io.github.alalkipgen.autoflow.core.config.ToolsConfig
import io.github.alalkipgen.autoflow.core.recap.Lexicon
import kotlin.math.ceil

/**
 * C-2 smart read-back (spec `v1-final-plan.md` C-2, D-196): which takes "Read back all" sends first. Every take of a
 * Gemini voice (it can drop or add words); of the other voices (Edge, a recording) only the risky lines — a number, a
 * name (Latin letters, or a word of the project's Lexicon) or a long line (≥ [ToolsConfig.ReadBack.longSyllables]
 * syllables) — and [ToolsConfig.ReadBack.samplePercent] % of the rest (at least one), chosen by the take's hash so the
 * same takes come every time. "All" still reads every take. Pure Kotlin: the same on Android, Windows and Linux.
 */
object ReadBackPick {
    enum class Why { GEMINI_VOICE, NUMBER, NAME, LONG, SAMPLE }

    /** Why the line [written] (spoken as [spoken], by a Gemini voice when [gemini]) is read; null = only if sampled. */
    fun why(written: String, spoken: String, gemini: Boolean, lexicon: Lexicon, config: ToolsConfig.ReadBack): Why? = when {
        gemini -> Why.GEMINI_VOICE
        written.any { it in '0'..'9' || it in '\u1040'..'\u1049' } -> Why.NUMBER
        written.any { it in 'A'..'Z' || it in 'a'..'z' } || lexicon.copy(numbers = null).apply(written) != written -> Why.NAME
        AudioCheck.syllables(spoken) >= config.longSyllables -> Why.LONG
        else -> null
    }

    /**
     * Of [items] (with their take [hash] and [why]): every risky one and [percent] % of the rest (rounded up, at least
     * one while any is left), in the order given. The sample is the rest with the lowest [score]s.
     */
    fun <T> pick(items: List<T>, hash: (T) -> String, why: (T) -> Why?, percent: Int): List<T> {
        val rest = items.filter { why(it) == null }
        if (percent <= 0 || rest.isEmpty()) return items.filter { why(it) != null }
        val n = ceil(rest.size * percent / 100.0).toInt().coerceIn(1, rest.size)
        val sample = rest.sortedWith(compareBy({ score(hash(it)) }, { hash(it) })).take(n).map(hash).toSet()
        return items.filter { why(it) != null || hash(it) in sample }
    }

    /** A stable, evenly spread number for a take hash (FNV-1a, 32 bit). */
    fun score(hash: String): Long {
        var h = 0x811C9DC5L
        for (c in hash) { h = h xor c.code.toLong(); h = (h * 0x01000193L) and 0xFFFFFFFFL }
        return h
    }
}
