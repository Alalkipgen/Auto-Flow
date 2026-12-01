package io.github.alalkipgen.autoflow.core.watch

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToLong

/** One script block for the matcher: the beats it names, its speech in syllables, and whether it may show used film again. */
data class MatchInput(val blockId: String, val beatIds: List<String>, val syllables: Int, val repeat: Boolean = false)

enum class MatchNote {
    /** An edge lies on a shot cut. */
    SNAPPED,
    /** The first choice (from the first beat's start) overlapped used film: the nearest free range was taken. */
    MOVED,
    /** The beats are shorter than the speech: the range goes past them. */
    WIDENED,
    /** No range of the right length is free near the beats: the block keeps its clips. */
    NO_ROOM,
    /** None of the block's beats is in the ledger: the block keeps its clips. */
    NO_BEATS,
}

/** The matcher's answer for one block: [inMs]…[outMs] (null with NO_ROOM / NO_BEATS) for a speech of [speechMs]. */
data class ClipMatch(val blockId: String, val inMs: Long?, val outMs: Long?, val speechMs: Long, val notes: Set<MatchNote>) {
    val matched: Boolean get() = inMs != null && outMs != null
}

/**
 * The clip matcher (next-level §6.9, P13-5, D-177), pure and enforced by code: each block names its beats; its film
 * range is one stretch whose length lies within ±[TOLERANCE] of the block's estimated speech (syllables ÷ measured pace),
 * starts as near as it can to its first beat inside the beats' span (past it only when the beats are shorter than the
 * speech), has its edges moved to the nearest shot cut within ±[SNAP_MS] when the length still holds, and never overlaps
 * film an earlier block already uses — unless the block is marked `repeat`; otherwise the nearest free range of the
 * right length near the same beats is taken. Smart Fit then fits each voice take to its clip as for any block.
 */
object ClipMatcher {
    const val TOLERANCE = 0.15
    const val SNAP_MS = 500L
    /** Burmese narration speed without a measurement (the script prompt's 4 syllables per second). */
    const val DEFAULT_PACE = 4.0
    const val MIN_SPEECH_MS = 1_000L

    /** The speech length of [syllables] at [pace] syllables per second (at least [MIN_SPEECH_MS]). */
    fun speechMs(syllables: Int, pace: Double): Long =
        maxOf(MIN_SPEECH_MS, (syllables / pace.coerceIn(MIN_PACE, MAX_PACE) * 1000).roundToLong())

    /**
     * The measured pace: the median syllables per second over [samples] (syllables, take length in ms) of at least 1 s
     * and 3 syllables, kept within 2–8; [fallback] without any.
     */
    fun pace(samples: List<Pair<Int, Long>>, fallback: Double = DEFAULT_PACE): Double {
        val rates = samples.filter { (syl, ms) -> syl >= 3 && ms >= 1_000 }.map { (syl, ms) -> syl * 1000.0 / ms }.sorted()
        if (rates.isEmpty()) return fallback
        val mid = rates.size / 2
        val median = if (rates.size % 2 == 1) rates[mid] else (rates[mid - 1] + rates[mid]) / 2
        return median.coerceIn(MIN_PACE, MAX_PACE)
    }

    /** The lengths a clip for [speechMs] may have. */
    fun allowed(speechMs: Long): LongRange = ceil(speechMs * (1 - TOLERANCE)).toLong()..floor(speechMs * (1 + TOLERANCE)).toLong()

    /** [inputs] in story order → one answer each, in the same order. [cuts] = shot cuts (ms) from scene detection. */
    fun match(inputs: List<MatchInput>, beats: List<Beat>, cuts: List<Long>, durationMs: Long, pace: Double): List<ClipMatch> {
        val byId = beats.associateBy { it.id }
        val sortedCuts = cuts.filter { it in 0..durationMs }.distinct().sorted()
        val used = mutableListOf<LongRange>()
        return inputs.map { input ->
            val speech = speechMs(input.syllables, pace)
            val own = input.beatIds.mapNotNull { byId[it] }
            if (own.isEmpty()) return@map ClipMatch(input.blockId, null, null, speech, setOf(MatchNote.NO_BEATS))
            val start = own.minOf { it.startMs }.coerceIn(0, durationMs)
            val end = own.maxOf { it.endMs }.coerceIn(0, durationMs)
            val blocked = if (input.repeat) emptyList() else used
            val inside = place(start, end, start, speech, blocked, sortedCuts)
            val found = inside ?: place((start - speech).coerceAtLeast(0), (end + speech).coerceAtMost(durationMs), start, speech, blocked, sortedCuts)
                ?.let { it.copy(notes = it.notes + MatchNote.WIDENED) }
            if (found == null) return@map ClipMatch(input.blockId, null, null, speech, setOf(MatchNote.NO_ROOM))
            used += found.inMs until found.outMs
            ClipMatch(input.blockId, found.inMs, found.outMs, speech, found.notes)
        }
    }

    private data class Placed(val inMs: Long, val outMs: Long, val notes: Set<MatchNote>)

    /** The best range for [speech] in [from]…[to] outside [used], starting as near [prefer] as it can. */
    private fun place(from: Long, to: Long, prefer: Long, speech: Long, used: List<LongRange>, cuts: List<Long>): Placed? {
        val ok = allowed(speech)
        return free(from, to, used).filter { (a, b) -> b - a >= ok.first }.mapNotNull { (a, b) ->
            val len = minOf(speech, b - a)
            val s = prefer.coerceIn(a, b - len)
            snap(s, s + len, a, b, ok, cuts).let { p -> if (s != prefer) p.copy(notes = p.notes + MatchNote.MOVED) else p }
        }.minWithOrNull(compareBy<Placed>({ abs(it.inMs - prefer) }, { it.inMs }))
    }

    /**
     * Edges to the nearest cut within ±[SNAP_MS]: first the whole range moved so it starts on a cut, else only the start;
     * then the end on a cut. Every step keeps the range inside [a]…[b] and its length in [ok].
     */
    private fun snap(s: Long, e: Long, a: Long, b: Long, ok: LongRange, cuts: List<Long>): Placed {
        val len = e - s
        var start = s
        var end = e
        nearest(cuts, s) { c -> c >= a && c + len <= b }?.let { c -> start = c; end = c + len }
            ?: nearest(cuts, s) { c -> c >= a && e - c in ok }?.let { c -> start = c }
        if (end !in cuts) nearest(cuts, end) { c -> c <= b && c - start in ok }?.let { c -> end = c }
        return Placed(start, end, if (start in cuts || end in cuts) setOf(MatchNote.SNAPPED) else emptySet())
    }

    private fun nearest(cuts: List<Long>, at: Long, fits: (Long) -> Boolean): Long? =
        cuts.filter { abs(it - at) <= SNAP_MS && fits(it) }.minWithOrNull(compareBy({ abs(it - at) }, { it }))

    /** [from]…[to] without [used], as (start, end) pairs. */
    private fun free(from: Long, to: Long, used: List<LongRange>): List<Pair<Long, Long>> {
        var parts = listOf(from to to)
        for (u in used) {
            val uEnd = u.last + 1
            parts = parts.flatMap { (a, b) ->
                if (uEnd <= a || u.first >= b) listOf(a to b)
                else listOfNotNull((a to u.first).takeIf { u.first > a }, (uEnd to b).takeIf { b > uEnd })
            }
        }
        return parts
    }

    private const val MIN_PACE = 2.0
    private const val MAX_PACE = 8.0
}
