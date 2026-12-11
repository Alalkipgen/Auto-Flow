package io.github.alalkipgen.autoflow.core.text

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.roundToLong
import kotlin.math.sqrt

/** How a span's time was found (docs/specs/voice-audio.md, Word timing: a take tries Edge, then heard tokens, then pauses). */
@Serializable
enum class WordTier {
    /** The Edge voice's own word boundaries. */
    EDGE,
    /** The pauses in the voice matched to the text's phrase breaks. */
    PAUSES,
    /** On-device speech tokens: a transcribed line's, or what the Burmese model heard in a take ([WordTiming.fromHeard]). */
    TOKENS,
    /** Syllables spread over the line by their shape. */
    SYLLABLES,
}

/** Text [textFrom] until [textTo] (chars, end exclusive) is heard from [startMs] to [endMs]. */
@Serializable
@SerialName("WordSpan")
data class WordSpan(val startMs: Long, val endMs: Long, val textFrom: Int, val textTo: Int, val tier: WordTier)

/** A take's word timing (the `<take>.words.json` sidecar): the [text] it says and one span per syllable, in the take's own time. */
@Serializable
@SerialName("WordTimes")
data class WordTimes(val text: String, val spans: List<WordSpan>)

/** A word a voice or a transcriber timed itself: [text] from [startMs] for [durationMs]. */
@Serializable
@SerialName("TimedWord")
data class TimedWord(val startMs: Long, val durationMs: Long, val text: String)

/** A quiet stretch inside a take, [startMs] until [endMs]. */
data class Pause(val startMs: Long, val endMs: Long)

/**
 * Word timing: when each syllable of a line is heard. Everything is timed by [units] — a Burmese syllable (its stacked
 * consonants and kinzi stay with it, as [BurmeseSyllables] cuts them), a run of digits, a word of other letters, or one
 * Chinese or Japanese character — and a stretch without better times spreads its units by [weight].
 */
object WordTiming {
    /** A pause is at least this long and this far (dB) below the voice's median loudness. */
    const val MIN_PAUSE_MS = 60L
    const val PAUSE_BELOW_DB = 15.0
    private const val FRAME_MS = 10
    private val VOWELS = Regex("[aeiouyAEIOUY]+")

    /** Where a phrase may pause: Burmese ။ ၊, and the usual sentence and clause marks. */
    fun isBreak(c: Char): Boolean = c in "။၊,.!?;:\n，。！？；、"

    /** The timed units of [text], as `[from, to)` pairs, in order; spaces and punctuation are not units. */
    fun units(text: String): List<IntRange> {
        val out = mutableListOf<IntRange>()
        var i = 0
        while (i < text.length) {
            val c = text[i]
            val end = when {
                isDigit(c) -> run(text, i) { isDigit(it) }
                isCjk(c) -> i + 1
                BurmeseSyllables.isBurmese(c) && isLetterOrMark(c) -> {
                    var j = i + 1
                    while (j < text.length && !BurmeseSyllables.isBoundary(text, j)) j++
                    j
                }
                c.isLetter() -> run(text, i) { it.isLetterOrDigit() && !BurmeseSyllables.isBurmese(it) && !isCjk(it) || it == '\'' }
                else -> { i++; continue }
            }
            out += i until end
            i = end
        }
        return out
    }

    /**
     * How long [unit] of [text] is said, against a plain syllable (1.0): a stacked consonant or kinzi (virama) adds most
     * of a syllable, medials, a final (asat), vowel signs and the high tone a little, the creaky dot takes a little off;
     * digits count as a syllable and a fifth each, another word by its vowel groups.
     */
    fun weight(text: String, unit: IntRange): Double {
        val s = text.substring(unit.first, unit.last + 1)
        val c = s.first()
        return when {
            isDigit(c) -> 1.2 * s.length
            isCjk(c) -> 1.0
            BurmeseSyllables.isBurmese(c) -> (1.0 + s.sumOf { ch ->
                when (ch) {
                    '\u1039' -> 0.8
                    in '\u103B'..'\u103E' -> 0.15
                    '\u103A' -> 0.2
                    '\u1038' -> 0.15
                    '\u1037' -> -0.1
                    in '\u102B'..'\u1035' -> 0.05
                    else -> 0.0
                }
            }).coerceAtLeast(0.5)
            else -> VOWELS.findAll(s).count().coerceAtLeast(1).toDouble()
        }
    }

    /** Tier 3: the units of [text] from [from] until [to] spread over [startMs]…[endMs] by [weight], end to end. */
    fun interpolate(text: String, startMs: Long, endMs: Long, from: Int = 0, to: Int = text.length, tier: WordTier = WordTier.SYLLABLES): List<WordSpan> {
        val units = units(text).filter { it.first >= from && it.last < to }
        val total = units.sumOf { weight(text, it) }
        if (units.isEmpty() || total <= 0) return emptyList()
        val length = (endMs - startMs).coerceAtLeast(0).toDouble()
        var sum = 0.0
        return units.map { u ->
            val a = startMs + (length * sum / total).roundToLong()
            sum += weight(text, u)
            WordSpan(a, startMs + (length * sum / total).roundToLong(), u.first, u.last + 1, tier)
        }
    }

    /**
     * Tier 1: Edge's [words] (in order, each found in [text] after the one before it, trailing marks allowed) give each
     * word's time, moved by [shiftMs]; its syllables share it by weight. Text no word was found for takes the time between
     * its neighbours, so every unit gets a span.
     */
    fun fromWords(text: String, words: List<TimedWord>, shiftMs: Long = 0, endMs: Long? = null, tier: WordTier = WordTier.EDGE): List<WordSpan> {
        val found = mutableListOf<Triple<Int, Int, TimedWord>>()
        var cursor = 0
        for (w in words) {
            val key = w.text.trim().trimEnd { !it.isLetterOrDigit() && !BurmeseSyllables.isBurmese(it) || isBreak(it) }
            if (key.isEmpty()) continue
            val at = text.indexOf(key, cursor).takeIf { it >= 0 } ?: continue
            found += Triple(at, at + key.length, w)
            cursor = at + key.length
        }
        if (found.isEmpty()) return emptyList()
        val out = mutableListOf<WordSpan>()
        var before = 0 to (found.first().third.startMs + shiftMs)
        for ((from, to, w) in found) {
            val start = w.startMs + shiftMs
            out += interpolate(text, before.second, start, before.first, from, tier)
            out += interpolate(text, start, start + w.durationMs, from, to, tier)
            before = to to (start + w.durationMs)
        }
        out += interpolate(text, before.second, maxOf(before.second, endMs ?: before.second), before.first, text.length, tier)
        return out
    }

    /**
     * Tier 2: on-device transcriber [tokens] (each with its start; `▁` marks a word start) over [text], from [startMs]
     * to [endMs]; a token lasts until the next one.
     */
    fun fromTokens(text: String, tokens: List<TimedWord>, endMs: Long): List<WordSpan> =
        fromWords(text, tokens.mapIndexed { i, t ->
            val next = tokens.getOrNull(i + 1)?.startMs ?: endMs
            TimedWord(t.startMs, (next - t.startMs).coerceAtLeast(0), t.text.replace("\u2581", ""))
        }, 0, endMs, WordTier.TOKENS)

    /**
     * Tier 2 when what was heard may differ from [text] (on-device Burmese speech): the [tokens] (pieces with their starts,
     * `▁` a word start) are cut into the same [units] as [text], a heard unit starting at its share of its token's time
     * (a token lasts until the next one, the last until [endMs]; its letters share it evenly). The two unit lists are
     * aligned (Levenshtein; a changed unit pairs where no gap fits as well) and each paired text unit starts at its heard
     * unit; the units between paired ones spread by [weight], from [startMs] before the first pair and until [endMs] after
     * the last. Empty when no unit pairs.
     */
    fun fromHeard(text: String, tokens: List<TimedWord>, startMs: Long, endMs: Long): List<WordSpan> {
        val heard = StringBuilder()
        val at = mutableListOf<Long>()
        tokens.forEachIndexed { i, t ->
            val piece = t.text.replace('\u2581', ' ')
            val next = maxOf(tokens.getOrNull(i + 1)?.startMs ?: endMs, t.startMs)
            val letters = piece.count { it != ' ' }.coerceAtLeast(1)
            var k = 0
            for (c in piece) {
                heard.append(c)
                at += t.startMs + (next - t.startMs) * k / letters
                if (c != ' ') k++
            }
        }
        val h = heard.toString()
        val mine = units(text)
        val theirs = units(h)
        if (mine.isEmpty() || theirs.isEmpty()) return emptyList()
        val a = mine.map { unitKey(text, it) }
        val b = theirs.map { unitKey(h, it) }
        val d = Array(a.size + 1) { IntArray(b.size + 1) }
        for (i in 0..a.size) d[i][0] = i
        for (j in 0..b.size) d[0][j] = j
        for (i in 1..a.size) for (j in 1..b.size)
            d[i][j] = minOf(d[i - 1][j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1, d[i - 1][j] + 1, d[i][j - 1] + 1)
        val paired = arrayOfNulls<Long>(a.size)
        var i = a.size
        var j = b.size
        while (i > 0 && j > 0) {
            // A same unit pairs first; on a tie a gap beats a change, so a changed unit pairs only where nothing better fits.
            when {
                a[i - 1] == b[j - 1] && d[i][j] == d[i - 1][j - 1] -> { paired[i - 1] = at[theirs[j - 1].first]; i--; j-- }
                d[i][j] == d[i - 1][j] + 1 -> i--
                d[i][j] == d[i][j - 1] + 1 -> j--
                else -> { paired[i - 1] = at[theirs[j - 1].first]; i--; j-- }
            }
        }
        val out = mutableListOf<WordSpan>()
        var from = -1
        var fromMs = startMs
        for (k in mine.indices) {
            val t = paired[k]?.takeIf { it >= fromMs || from < 0 } ?: continue
            val upto = if (from < 0) 0 else from
            if (k > upto) out += interpolate(text, minOf(fromMs, t), t, mine[upto].first, mine[k].first, WordTier.TOKENS)
            from = k
            fromMs = t
        }
        if (from < 0) return emptyList()
        out += interpolate(text, fromMs, maxOf(fromMs, endMs), mine[from].first, text.length, WordTier.TOKENS)
        return out
    }

    /** [unit] of [text] compared by its first letter and, regardless of their order, the rest; Myanmar digits as ASCII. */
    private fun unitKey(text: String, unit: IntRange): String {
        val k = text.substring(unit.first, unit.last + 1).map { if (it in '\u1040'..'\u1049') '0' + (it - '\u1040') else it }
        return k.first() + k.drop(1).sorted().joinToString("")
    }

    /**
     * The pauses of a take's [samples] (mono, [rate] Hz) between its voice's start [fromMs] and end [toMs]: 10 ms frames
     * at least [PAUSE_BELOW_DB] below the voice's median loudness for at least [MIN_PAUSE_MS].
     */
    fun pauses(samples: FloatArray, rate: Int, fromMs: Long, toMs: Long): List<Pause> {
        val frame = rate * FRAME_MS / 1000
        if (frame <= 0) return emptyList()
        val first = (fromMs / FRAME_MS).toInt()
        val last = minOf((toMs / FRAME_MS).toInt(), samples.size / frame)
        if (last - first < 3) return emptyList()
        val db = DoubleArray(last - first) { k ->
            val at = (first + k) * frame
            var sum = 0.0
            for (i in at until at + frame) sum += samples[i].toDouble() * samples[i]
            20 * log10(sqrt(sum / frame).coerceAtLeast(1e-6))
        }
        val loud = db.filter { it > -60 }.sorted()
        if (loud.isEmpty()) return emptyList()
        val quiet = loud[loud.size / 2] - PAUSE_BELOW_DB
        val out = mutableListOf<Pause>()
        var start = -1
        for (k in 0..db.size) {
            val still = k < db.size && db[k] < quiet
            if (still && start < 0) start = k
            if (!still && start >= 0) {
                if ((k - start) * FRAME_MS >= MIN_PAUSE_MS && start > 0 && k < db.size)
                    out += Pause((first + start).toLong() * FRAME_MS, (first + k).toLong() * FRAME_MS)
                start = -1
            }
        }
        return out
    }

    /**
     * Tier 1b: [text] said from [startMs] to [endMs], with [pauses] in it. Each phrase break (`။ ၊ ,`, [isBreak]) is
     * matched in order to the pause nearest the time the syllables' weights give it (none when every pause is far off);
     * the text between matched breaks spreads over the voice between those pauses.
     */
    fun anchored(text: String, startMs: Long, endMs: Long, pauses: List<Pause>): List<WordSpan> {
        val units = units(text)
        if (units.isEmpty()) return emptyList()
        val guess = interpolate(text, startMs, endMs)
        // A break with syllables on both sides, and the time the weights alone give it.
        val breaks = text.indices.filter { i -> isBreak(text[i]) && units.first().first < i && units.last().last > i }
            .map { i -> i to (guess.firstOrNull { it.textFrom > i }?.startMs ?: endMs) }
        val far = maxOf(400L, (endMs - startMs) / 6)
        val matched = match(breaks.map { it.second }, pauses.filter { it.startMs > startMs && it.endMs < endMs }, far)
        val out = mutableListOf<WordSpan>()
        var from = 0
        var at = startMs
        breaks.forEachIndexed { k, (i, _) ->
            val p = matched[k] ?: return@forEachIndexed
            out += interpolate(text, at, p.startMs, from, i + 1, WordTier.PAUSES)
            from = i + 1
            at = p.endMs
        }
        out += interpolate(text, at, endMs, from, text.length, WordTier.PAUSES)
        return out
    }

    /** Monotone match of break times [wanted] to [pauses] (each used once), cheapest total distance; a break further than [far] from every pause stays unmatched. */
    private fun match(wanted: List<Long>, pauses: List<Pause>, far: Long): List<Pause?> {
        val n = wanted.size
        val m = pauses.size
        // cost[i][j]: best for the first i breaks using the first j pauses.
        val cost = Array(n + 1) { DoubleArray(m + 1) { Double.MAX_VALUE } }
        val pick = Array(n + 1) { IntArray(m + 1) { -1 } }
        for (j in 0..m) cost[0][j] = 0.0
        for (i in 1..n) for (j in 0..m) {
            // Skip this break.
            cost[i][j] = cost[i - 1][j] + far
            pick[i][j] = -1
            // Or skip pause j.
            if (j > 0 && cost[i][j - 1] < cost[i][j]) { cost[i][j] = cost[i][j - 1]; pick[i][j] = -2 }
            if (j > 0) {
                val p = pauses[j - 1]
                val d = abs((p.startMs + p.endMs) / 2 - wanted[i - 1])
                val c = cost[i - 1][j - 1] + d - minOf(p.endMs - p.startMs, 200L) / 2.0
                if (d < far && c < cost[i][j]) { cost[i][j] = c; pick[i][j] = j - 1 }
            }
        }
        val out = arrayOfNulls<Pause>(n)
        var i = n
        var j = m
        while (i > 0) {
            when (val k = pick[i][j]) {
                -1 -> i--
                -2 -> j--
                else -> { out[i - 1] = pauses[k]; i--; j-- }
            }
        }
        return out.toList()
    }

    /**
     * [times] (over the spoken text, [map]'s `spoken`) moved onto the written text ([SpokenMap.written]): a span inside a
     * replaced stretch covers the whole written stretch, and spans landing on the same written text are joined.
     */
    fun written(times: WordTimes, map: SpokenMap): List<WordSpan> {
        if (times.text != map.spoken) return emptyList()
        val out = mutableListOf<WordSpan>()
        for (s in times.spans) {
            val from = map.written(s.textFrom, end = false)
            val to = map.written(s.textTo, end = true)
            if (to <= from) continue
            val last = out.lastOrNull()
            if (last != null && from < last.textTo) out[out.size - 1] = last.copy(endMs = maxOf(last.endMs, s.endMs), textTo = maxOf(last.textTo, to))
            else out += s.copy(textFrom = from, textTo = to)
        }
        return out
    }

    private fun isDigit(c: Char) = c in '0'..'9' || c in '\u1040'..'\u1049'
    private fun isCjk(c: Char) = c in '\u4E00'..'\u9FFF' || c in '\u3400'..'\u4DBF' || c in '\u3040'..'\u30FF'
    private fun isLetterOrMark(c: Char) = c in '\u1000'..'\u103F' || c in '\u1050'..'\u109F'
    private inline fun run(text: String, from: Int, ok: (Char) -> Boolean): Int {
        var j = from + 1
        while (j < text.length && ok(text[j])) j++
        return j
    }
}

/**
 * How a spoken text was made from a [written] one (Lexicon entries, numbers as words, trimming): [pieces] are the
 * replaced stretches in order; everything else is copied as is. [before] is the step it was made after, if any.
 */
data class SpokenMap(val written: String, val spoken: String, val pieces: List<Piece> = emptyList(), val before: SpokenMap? = null) {
    /** Written [writtenFrom] until [writtenTo] became spoken [spokenFrom] until [spokenTo]. */
    data class Piece(val writtenFrom: Int, val writtenTo: Int, val spokenFrom: Int, val spokenTo: Int)

    /** The first written text, before every step. */
    val source: String get() = before?.source ?: written

    /**
     * The written position of spoken position [at] in the first written text: inside a replaced stretch, its start (a
     * span's start) or its end ([end], a span's end).
     */
    fun written(at: Int, end: Boolean): Int {
        var shift = 0
        for (p in pieces) {
            if (if (end) at <= p.spokenFrom else at < p.spokenFrom) break
            if (at < p.spokenTo) return before.at(if (end) p.writtenTo else p.writtenFrom, end)
            shift = p.writtenTo - p.spokenTo
        }
        return before.at((at + shift).coerceIn(0, written.length), end)
    }

    /** [next] (made from this map's [spoken]) after this map. */
    fun then(next: SpokenMap): SpokenMap = next.copy(before = next.before?.let { then(it) } ?: this)

    /** [spoken] trimmed, the cut spaces as replaced stretches. */
    fun trimmed(): SpokenMap {
        val lead = spoken.length - spoken.trimStart().length
        val tail = spoken.length - spoken.trimEnd().length
        if (lead == 0 && tail == 0) return this
        val text = spoken.trim()
        val cut = listOfNotNull(Piece(0, lead, 0, 0).takeIf { lead > 0 }, Piece(spoken.length - tail, spoken.length, text.length, text.length).takeIf { tail > 0 && text.isNotEmpty() })
        return then(SpokenMap(spoken, text, cut))
    }

    private fun SpokenMap?.at(i: Int, end: Boolean): Int = this?.written(i, end) ?: i

    companion object {
        /** Nothing replaced. */
        fun same(text: String) = SpokenMap(text, text)
    }
}
