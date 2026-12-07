package io.github.alalkipgen.autoflow.media.render

import io.github.alalkipgen.autoflow.core.recap.SrtCue
import io.github.alalkipgen.autoflow.core.text.BurmeseSyllables

/**
 * Long narration → short timed captions (phone test v0.1.14, fix 1): a recap segment's whole text on screen at once
 * covered the picture. Each cue is cut into chunks of at most [MAX_LINES] lines that each fit a [Fit] — the caption's
 * measured pixel width ([CaptionLayout.lines]) — shown one after the other; each chunk's time is its share of the
 * text, never shorter than the minimum cue time when the cue is long enough, so the words follow the voice roughly.
 *
 * Break points, best first: sentence end (`။ . ! ?`, or a line break in the script), clause mark (`၊ , ; :`), a
 * space, then a Burmese syllable boundary — Burmese often has no spaces, and a break is never put inside a syllable
 * (before an asat or a stacked consonant, also after a dot below as in ကြည့်, or after a virama). A number stays with
 * the word after it. The last two lines of a sentence are balanced to similar widths. Latin words are cut only when
 * one is longer than a line.
 */
object CaptionChunks {
    const val MAX_LINES = 2

    /** How wide a line may be: at most [max] by [measure] (pixels from [CaptionLayout.Lines], or characters). */
    class Fit(val max: Double, val measure: (String) -> Double) {
        fun fits(line: String): Boolean = measure(line) <= max + 1e-6

        companion object {
            /** At most [maxChars] characters (at least 4). */
            fun chars(maxChars: Int): Fit = maxChars.coerceAtLeast(4).toDouble().let { m -> Fit(m) { it.length.toDouble() } }

            /** The measured caption width. */
            fun of(lines: CaptionLayout.Lines): Fit = Fit(lines.maxPx) { lines.px(it) }
        }
    }

    /** [cues] with every long text split into timed chunks (texts use `\n` between their lines). */
    fun split(cues: List<SrtCue>, maxChars: Int, maxLines: Int = MAX_LINES): List<SrtCue> = split(cues, Fit.chars(maxChars), maxLines)

    /**
     * [cues] split into chunks that fit [fit]; a chunk's time is its share of the cue's text, and at least [minMs]
     * (`subtitles.minCueMs`) while the cue is long enough for every chunk to have it.
     */
    fun split(cues: List<SrtCue>, fit: Fit, maxLines: Int = MAX_LINES, minMs: Long = 0): List<SrtCue> = cues.flatMap { cue ->
        val chunks = chunks(cue.text, fit, maxLines)
        if (chunks.size <= 1) return@flatMap listOf(cue.copy(text = chunks.firstOrNull() ?: cue.text.trim()))
        val weights = chunks.map { c -> c.count { !it.isWhitespace() }.coerceAtLeast(1).toLong() }
        val lengths = shares(weights, cue.endMs - cue.startMs, minMs)
        var at = cue.startMs
        chunks.mapIndexed { i, text ->
            val start = at
            at += lengths[i]
            SrtCue(start, if (i == chunks.lastIndex) cue.endMs else at, text)
        }
    }

    /**
     * [span] shared by [weights]; a share under [minMs] is raised to it and the rest shared again by the others'
     * weights. A span too short for every chunk to have [minMs] is shared by weight alone.
     */
    internal fun shares(weights: List<Long>, span: Long, minMs: Long): List<Long> {
        val fixed = BooleanArray(weights.size)
        if (minMs > 0 && span >= minMs * weights.size) {
            while (true) {
                val rest = span - minMs * fixed.count { it }
                val total = weights.indices.filter { !fixed[it] }.sumOf { weights[it] }.coerceAtLeast(1)
                val short = weights.indices.filter { !fixed[it] && rest * weights[it] / total < minMs }
                if (short.isEmpty()) break
                short.forEach { fixed[it] = true }
            }
        }
        val rest = span - minMs * fixed.count { it }
        val free = weights.indices.filter { !fixed[it] }
        val total = free.sumOf { weights[it] }.coerceAtLeast(1)
        var done = 0L
        var given = 0L
        return weights.indices.map { i ->
            if (fixed[i]) minMs else {
                val before = rest * done / total
                done += weights[i]
                (rest * done / total - before).also { given += it }
            }
        }
    }

    /**
     * One block's caption chunks in take time (0 = the take starts): [text] cut into [chunks]; timed by
     * [edges] — `recap.captions.chunkEdits` of the block, ms into the take — when they are valid:
     * strictly increasing inside `[0, takeMs]`, either one edge per chunk start plus the last end (`chunks + 1`
     * values: each chunk exactly there) or just `[start, end]` of the caption (the chunks share that window by
     * their text, as automatic timing does). Otherwise — none, or edges left from another text, a shorter take or
     * another chunk count — automatic: the chunks share the whole take. The same cues are burned in and written to `.srt`.
     */
    fun timed(text: String, takeMs: Long, edges: List<Long>?, maxChars: Int, maxLines: Int = MAX_LINES): List<SrtCue> =
        timed(text, takeMs, edges, Fit.chars(maxChars), maxLines)

    fun timed(text: String, takeMs: Long, edges: List<Long>?, fit: Fit, maxLines: Int = MAX_LINES, minMs: Long = 0): List<SrtCue> {
        val pieces = chunks(text, fit, maxLines).ifEmpty { listOf(text.trim()) }
        val valid = edges?.takeIf { e ->
            e.size >= 2 && e.first() >= 0 && e.last() <= takeMs && e.zipWithNext().all { (a, b) -> b > a }
        }
        if (valid != null && valid.size == pieces.size + 1) return pieces.mapIndexed { i, t -> SrtCue(valid[i], valid[i + 1], t) }
        val (start, end) = if (valid != null && valid.size == 2) valid.first() to valid.last() else 0L to takeMs
        return split(listOf(SrtCue(start, end, text)), fit, maxLines, minMs)
    }

    /** [text] → chunks of at most [maxLines] lines; sentences start a new chunk unless they fit with the one before. */
    fun chunks(text: String, maxChars: Int, maxLines: Int = MAX_LINES): List<String> = chunks(text, Fit.chars(maxChars), maxLines)

    fun chunks(text: String, fit: Fit, maxLines: Int = MAX_LINES): List<String> {
        val out = mutableListOf<List<String>>()
        var cur = mutableListOf<String>()
        for (sentence in sentences(text)) {
            val lines = lines(sentence, fit)
            if (cur.isNotEmpty() && cur.size + lines.size <= maxLines) { cur += lines; continue }
            if (cur.isNotEmpty()) out += cur
            cur = mutableListOf()
            lines.chunked(maxLines).forEach { group ->
                if (group.size == maxLines) out += group else cur = group.toMutableList()
            }
        }
        if (cur.isNotEmpty()) out += cur
        return out.map { it.joinToString("\n") }
    }

    /** Sentences: split after `။ . ! ?` (with any closing quotes) and at line breaks; trimmed, never empty. */
    internal fun sentences(text: String): List<String> {
        val out = mutableListOf<String>()
        val sb = StringBuilder()
        fun flush() { sb.toString().trim().takeIf { it.isNotEmpty() }?.let { out += it }; sb.clear() }
        var i = 0
        val t = text.replace("\r\n", "\n")
        while (i < t.length) {
            val c = t[i]
            if (c == '\n') { flush(); i++; continue }
            sb.append(c)
            if (c in SENTENCE_END) {
                while (i + 1 < t.length && t[i + 1] in CLOSERS) { sb.append(t[i + 1]); i++ }
                // "3.5" or "e.g." keeps going: a full stop ends a sentence only before a space or the end.
                if (c != '.' || i + 1 >= t.length || t[i + 1].isWhitespace()) flush()
            }
            i++
        }
        flush()
        return out
    }

    /** One sentence → lines of at most [maxChars]. */
    internal fun lines(sentence: String, maxChars: Int): List<String> = lines(sentence, Fit.chars(maxChars))

    /**
     * One sentence → lines that fit [fit]: each cut at the best break point in the second half of the line; when the
     * rest fits on two lines, the cut that makes them closest in width (a better kind of break wins a near tie).
     */
    internal fun lines(sentence: String, fit: Fit): List<String> {
        val s = sentence.replace(Regex("\\s+"), " ").trim()
        val out = mutableListOf<String>()
        var start = 0
        while (start < s.length) {
            while (start < s.length && s[start] == ' ') start++
            if (start >= s.length) break
            if (fit.fits(s.substring(start).trim())) { out += s.substring(start).trim(); break }
            balanced(s, start, fit)?.let { cut ->
                out += s.substring(start, cut).trim(); out += s.substring(cut).trim()
                start = s.length
            } ?: run {
                var limit = start + 1
                while (limit < s.length && fit.fits(s.substring(start, limit + 1).trim())) limit++
                var best = -1
                var bestRank = -1
                for (cut in start + 1..limit) {
                    val rank = breakRank(s, cut)
                    if (rank < 0) continue
                    // A break in the first half of the line only counts when there is nothing in the second half.
                    val r = if (fit.measure(s.substring(start, cut).trim()) >= fit.max / 2) rank + 10 else rank
                    if (r >= bestRank) { best = cut; bestRank = r }
                }
                val cut = if (best > start) best else hardCut(s, start, limit)
                out += s.substring(start, cut).trim()
                start = cut
            }
        }
        return out.filter { it.isNotEmpty() }
    }

    /** The cut that splits `s[start..]` into two lines that both fit, as even as possible; null when none does. */
    private fun balanced(s: String, start: Int, fit: Fit): Int? {
        var best: Int? = null
        var bestCost = Double.MAX_VALUE
        for (cut in start + 1 until s.length) {
            val rank = breakRank(s, cut)
            if (rank < 0) continue
            val a = fit.measure(s.substring(start, cut).trim())
            if (a > fit.max + 1e-6) break
            val b = fit.measure(s.substring(cut).trim())
            if (b > fit.max + 1e-6) continue
            val cost = maxOf(a, b) + (3 - rank) * BREAK_PENALTY * fit.max
            if (cost < bestCost) { bestCost = cost; best = cut }
        }
        return best
    }

    /** How good it is to start a new line at [i] (text before it goes on the line above): -1 not allowed, 3 best. */
    internal fun breakRank(s: String, i: Int): Int {
        if (i <= 0 || i >= s.length) return -1
        val prev = s[i - 1]
        val next = s[i]
        return when {
            next == ' ' -> -1 // break after the space, so the next line does not start with one
            prev == ' ' -> {
                val before = s.getOrNull(i - 2) ?: ' '
                when {
                    before in SENTENCE_END || before in CLOSERS -> 3
                    before in CLAUSE -> 2
                    isDigit(before) -> -1 // a number stays with the word after it
                    else -> 1
                }
            }
            prev in SENTENCE_END -> 3
            prev in CLAUSE -> 2
            next in SENTENCE_END || next in CLAUSE || next in CLOSERS -> -1
            isSyllableStart(s, i) -> 0
            else -> -1
        }
    }

    /**
     * True when a Burmese syllable starts at [i] ([BurmeseSyllables.startsAt]: not stacked under the letter before, not
     * a final killed by asat even with a dot below or a vowel sign before the asat, as ည့် in ကြည့်), or a Myanmar
     * digit or symbol starts there. Never after a digit: a number stays whole and with the word after it.
     */
    internal fun isSyllableStart(s: String, i: Int): Boolean {
        val c = s[i]
        val prev = s.getOrNull(i - 1) ?: return false
        if (!isMyanmar(prev) || isDigit(prev)) return false
        if (c in '\u1040'..'\u1049' || c in '\u104C'..'\u104F') return true
        return BurmeseSyllables.startsAt(s, i)
    }

    /** No break point at all: cut at [limit], moved back so a combining mark stays with its letter. */
    private fun hardCut(s: String, start: Int, limit: Int): Int {
        var cut = limit
        while (cut > start + 1 && (isCombining(s[cut]) || s[cut - 1] == VIRAMA || s[cut].isLowSurrogate())) cut--
        return cut
    }

    private fun isDigit(c: Char) = c in '0'..'9' || c in '\u1040'..'\u1049'
    private fun isMyanmar(c: Char) = c in '\u1000'..'\u109F'
    private fun isCombining(c: Char) = c in '\u102B'..'\u103E' || c in '\u1056'..'\u1059' || c in '\u105E'..'\u1060' ||
        c in '\u1062'..'\u1064' || c in '\u1067'..'\u106D' || c in '\u1071'..'\u1074' || c in '\u1082'..'\u108D' ||
        c == '\u108F' || c in '\u109A'..'\u109D' || c in '\u0300'..'\u036F' || c == '\u200C' || c == '\u200D'

    /** A worse kind of break costs this share of the line per rank in the balanced split. */
    private const val BREAK_PENALTY = 0.06
    private const val VIRAMA = '\u1039'
    private const val SENTENCE_END = "။.!?！？"
    private const val CLAUSE = "၊,;:，；"
    private const val CLOSERS = "\"'”’)]»"
}
