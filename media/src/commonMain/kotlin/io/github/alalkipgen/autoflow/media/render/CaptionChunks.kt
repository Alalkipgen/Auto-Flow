package io.github.alalkipgen.autoflow.media.render

import io.github.alalkipgen.autoflow.core.recap.SrtCue
import io.github.alalkipgen.autoflow.core.text.CaptionWidth

/**
 * Long narration → short timed captions: a recap segment's whole text on screen at once covered the picture. Each cue
 * is cut into chunks of at most [MAX_LINES] lines, each line at most maxEm wide ([CaptionWidth]: measured, not
 * counted, so Burmese, English and Chinese lines all fill the same width), shown one after the other; each chunk's
 * time is its share of the text, never less than [MIN_CHUNK_MS] while the cue is long enough, so the words on screen
 * follow the voice roughly and no chunk only flashes.
 *
 * Break points, best first: sentence end ("။ . ! ?", or a line break in the script), clause mark ("၊ , ; :"), a
 * space, then a Burmese syllable boundary — Burmese often has no spaces, and a break is never put inside a syllable
 * (before an asat, even after a dot below or anusvara, before a stacked consonant, or after a virama) nor after a
 * number ("3 ခု" stays together). Latin words are cut only when one is longer than a line. The last two lines
 * of a sentence are balanced, so a two-line caption is not one long line over one short one.
 */
object CaptionChunks {
    const val MAX_LINES = 2

    /** A chunk shown for less than this only flashes; the subtitle editor's shortest line (subtitles.minCueMs). */
    const val MIN_CHUNK_MS = 700L

    /** [cues] with every long text split into timed chunks (texts use a line break between their lines). */
    fun split(cues: List<SrtCue>, maxEm: Double, maxLines: Int = MAX_LINES): List<SrtCue> = cues.flatMap { cue ->
        val chunks = chunks(cue.text, maxEm, maxLines)
        if (chunks.size <= 1) return@flatMap listOf(cue.copy(text = chunks.firstOrNull() ?: cue.text.trim()))
        val edges = edges(cue.startMs, cue.endMs, chunks.map { c -> c.count { !it.isWhitespace() }.coerceAtLeast(1).toLong() })
        chunks.mapIndexed { i, text -> SrtCue(edges[i], edges[i + 1], text) }
    }

    /**
     * Chunk edges from [start] to [end] by the chunks' [weights]: each its share; when a share would be under
     * [MIN_CHUNK_MS] and the cue has room, every chunk gets that much first and the rest by share.
     */
    internal fun edges(start: Long, end: Long, weights: List<Long>): List<Long> {
        val span = end - start
        val total = weights.sum()
        val n = weights.size
        val short = weights.any { span * it / total < MIN_CHUNK_MS }
        val floor = if (short && span >= MIN_CHUNK_MS * n) MIN_CHUNK_MS else 0L
        val rest = span - floor * n
        val out = mutableListOf(start)
        var done = 0L
        weights.forEachIndexed { i, w ->
            done += w
            out += if (i == n - 1) end else start + floor * (i + 1) + rest * done / total
        }
        return out
    }

    /**
     * One block's caption chunks in take time (0 = the take starts): [text] cut into [chunks]; timed by
     * [edges] — recap.captions.chunkEdits of the block, ms into the take — when they are valid:
     * strictly increasing inside [0, takeMs], either one edge per chunk start plus the last end (chunks + 1
     * values: each chunk exactly there) or just [start, end] of the caption (the chunks share that window by
     * their text, as automatic timing does). Otherwise — none, or edges left from another text, a shorter take or
     * another number of chunks — automatic: the chunks share the whole take. The same cues are burned in and written
     * to .srt.
     */
    fun timed(text: String, takeMs: Long, edges: List<Long>?, maxEm: Double, maxLines: Int = MAX_LINES): List<SrtCue> {
        val pieces = chunks(text, maxEm, maxLines).ifEmpty { listOf(text.trim()) }
        val valid = edges?.takeIf { e ->
            e.size >= 2 && e.first() >= 0 && e.last() <= takeMs && e.zipWithNext().all { (a, b) -> b > a }
        }
        if (valid != null && valid.size == pieces.size + 1) return pieces.mapIndexed { i, t -> SrtCue(valid[i], valid[i + 1], t) }
        val (start, end) = if (valid != null) valid.first() to valid.last() else 0L to takeMs
        return split(listOf(SrtCue(start, end, text)), maxEm, maxLines)
    }

    /** [text] → chunks of at most [maxLines] lines; sentences start a new chunk unless they fit with the one before. */
    fun chunks(text: String, maxEm: Double, maxLines: Int = MAX_LINES): List<String> {
        val width = maxEm.coerceAtLeast(MIN_EM)
        val out = mutableListOf<List<String>>()
        var cur = mutableListOf<String>()
        for (sentence in sentences(text)) {
            val lines = lines(sentence, width, maxLines)
            if (cur.isNotEmpty() && cur.size + lines.size <= maxLines) { cur += lines; continue }
            if (cur.isNotEmpty()) out += cur
            cur = mutableListOf()
            lines.chunked(maxLines.coerceAtLeast(1)).forEach { group ->
                if (group.size == maxLines) out += group else cur = group.toMutableList()
            }
        }
        if (cur.isNotEmpty()) out += cur
        return out.map { it.joinToString("\n") }
    }

    /** Sentences: split after "။ . ! ?" (with any closing quotes) and at line breaks; trimmed, never empty. */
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

    /**
     * One sentence → lines at most [maxEm] wide, cut at the best break point in the second half of each line; the lines
     * shown together ([maxLines] a chunk: the last two of each; one a chunk: the sentence's last two) are then moved to
     * the break that makes them closest in width, so the lower one is not a stub.
     */
    internal fun lines(sentence: String, maxEm: Double, maxLines: Int = MAX_LINES): List<String> {
        val s = sentence.replace(Regex("\\s+"), " ").trim()
        val starts = balance(s, starts(s, maxEm), maxEm, maxLines)
        return starts.mapIndexed { i, a -> s.substring(a, starts.getOrElse(i + 1) { s.length }).trim() }.filter { it.isNotEmpty() }
    }

    /** Where each line of [s] (spaces already joined) starts, every line at most [maxEm] wide. */
    private fun starts(s: String, maxEm: Double): List<Int> {
        val out = mutableListOf<Int>()
        var start = 0
        while (start < s.length) {
            while (start < s.length && s[start] == ' ') start++
            if (start >= s.length) break
            out += start
            if (CaptionWidth.em(s, start, s.length) <= maxEm) break
            val limit = limit(s, start, maxEm)
            var best = -1
            var bestRank = -1
            var em = 0.0
            for (cut in start + 1..limit) {
                em += CaptionWidth.em(s, cut - 1, cut)
                val rank = breakRank(s, cut)
                if (rank < 0) continue
                // A break in the first half of the line only counts when there is nothing in the second half.
                val r = if (em >= maxEm / 2) rank + 10 else rank
                if (r >= bestRank) { best = cut; bestRank = r }
            }
            start = if (best > start) best else hardCut(s, start, limit)
        }
        return out
    }

    /**
     * [starts] with each pair of lines shown together moved to the break between them that makes them closest in width
     * (both still at most [maxEm]); a better break point wins over a little balance. The text is cut where it was — no
     * space is added where a Burmese line was broken between syllables.
     */
    private fun balance(s: String, starts: List<Int>, maxEm: Double, maxLines: Int): List<Int> {
        if (starts.size < 2) return starts
        val pairs = if (maxLines <= 1) listOf(starts.size - 2)
            else (starts.indices step maxLines).mapNotNull { g -> (minOf(g + maxLines, starts.size) - 2).takeIf { it >= g } }
        val out = starts.toMutableList()
        for (p in pairs) {
            val from = out[p]
            val to = out.getOrElse(p + 2) { s.length }
            val total = CaptionWidth.em(s, from, to).coerceAtLeast(0.001)
            var best = -1
            var bestScore = Double.MAX_VALUE
            for (cut in from + 1 until to) {
                val rank = breakRank(s, cut)
                if (rank < 0) continue
                val top = CaptionWidth.em(s.substring(from, cut).trim())
                val bottom = CaptionWidth.em(s.substring(cut, to).trim())
                if (top > maxEm || bottom > maxEm || top == 0.0 || bottom == 0.0) continue
                val score = kotlin.math.abs(top - bottom) / total - BALANCE_RANK * rank
                if (score < bestScore) { best = cut; bestScore = score }
            }
            if (best > from) out[p + 1] = best
        }
        return out
    }

    /** The furthest end of a line from [start] that is at most [maxEm] wide (at least one character). */
    private fun limit(s: String, start: Int, maxEm: Double): Int {
        var em = 0.0
        var i = start
        while (i < s.length) {
            val next = em + CaptionWidth.em(s, i, i + 1)
            if (next > maxEm && i > start) break
            em = next
            i++
        }
        return i.coerceAtMost(s.length - 1).coerceAtLeast(start + 1)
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
                    // A number stays with the word after it: "3 ခု", "၁၂ နာရီ".
                    isDigit(before) -> -1
                    before in SENTENCE_END || before in CLOSERS -> 3
                    before in CLAUSE -> 2
                    else -> 1
                }
            }
            prev in SENTENCE_END -> 3
            prev in CLAUSE -> 2
            next in SENTENCE_END || next in CLAUSE || next in CLOSERS -> -1
            isDigit(prev) -> -1
            isSyllableStart(s, i) -> 0
            else -> -1
        }
    }

    /**
     * True when a Burmese syllable starts at [i]: a consonant, independent vowel or digit that is not stacked under
     * the one before (no virama U+1039 before it) and not killed — no asat U+103A or virama after it, also when a dot
     * below U+1037 or anusvara U+1036 comes first (ည့် in ကြည့်, န့် in ကန့်).
     */
    internal fun isSyllableStart(s: String, i: Int): Boolean {
        val c = s[i]
        if (!isMyanmarBase(c)) return false
        val prev = s.getOrNull(i - 1) ?: return false
        if (prev == VIRAMA) return false
        if (!isMyanmar(prev)) return false
        var j = i + 1
        while (j < s.length && (s[j] == DOT_BELOW || s[j] == ANUSVARA)) j++
        val next = s.getOrNull(j)
        return next != ASAT && next != VIRAMA
    }

    /** No break point at all: cut at [limit], moved back so a combining mark stays with its letter. */
    private fun hardCut(s: String, start: Int, limit: Int): Int {
        var cut = limit
        while (cut > start + 1 && (isCombining(s[cut]) || s[cut - 1] == VIRAMA || s[cut].isLowSurrogate())) cut--
        return cut
    }

    private fun isDigit(c: Char) = c in '0'..'9' || c in '\u1040'..'\u1049'
    private fun isMyanmar(c: Char) = c in '\u1000'..'\u109F'
    private fun isMyanmarBase(c: Char) = c in '\u1000'..'\u102A' || c == '\u103F' || c in '\u1040'..'\u1049' || c in '\u104C'..'\u104F'
    private fun isCombining(c: Char) = c in '\u102B'..'\u103E' || c in '\u1056'..'\u1059' || c in '\u105E'..'\u1060' ||
        c in '\u1062'..'\u1064' || c in '\u1067'..'\u106D' || c in '\u1071'..'\u1074' || c in '\u1082'..'\u108D' ||
        c == '\u108F' || c in '\u109A'..'\u109D' || c in '\u0300'..'\u036F' || c == '\u200C' || c == '\u200D'

    /** The narrowest line width a caption is ever cut to: a few syllables. */
    private const val MIN_EM = 2.0

    /** How much one step of break rank is worth against balance (a share of the two lines' width). */
    private const val BALANCE_RANK = 0.08

    private const val VIRAMA = '\u1039'
    private const val ASAT = '\u103A'
    private const val DOT_BELOW = '\u1037'
    private const val ANUSVARA = '\u1036'
    private const val SENTENCE_END = "။.!?！？"
    private const val CLAUSE = "၊,;:，；"
    private const val CLOSERS = "\"'”’)]»"
}
