package io.github.alalkipgen.autoflow.core.watch

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToLong

/**
 * One script block for the matcher: the beats it names, its speech in syllables, and whether it may show used film again.
 * [takeMs] = the voice of the block's own current take, measured from its onset (null: estimated from the syllables);
 * [padMs] = the clip around the voice, the block's lead and the pause after it (`RecapFit.needMs` without the voice).
 */
data class MatchInput(
    val blockId: String,
    val beatIds: List<String>,
    val syllables: Int,
    val repeat: Boolean = false,
    val takeMs: Long? = null,
    val padMs: Long = 0,
)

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

/**
 * The matcher's answer for one block: [inMs]…[outMs] (null with NO_ROOM / NO_BEATS) for a voice of [speechMs] (measured
 * from the block's take when [measured]) in a clip of about [needMs] (the voice and its pad).
 */
data class ClipMatch(
    val blockId: String,
    val inMs: Long?,
    val outMs: Long?,
    val speechMs: Long,
    val notes: Set<MatchNote>,
    val needMs: Long = speechMs,
    val measured: Boolean = false,
) {
    val matched: Boolean get() = inMs != null && outMs != null
}

/**
 * The clip matcher, pure and enforced by code: each block names its beats; its film range is one stretch of the clip
 * the block needs — its voice and the pad around it ([MatchInput.padMs]) — where the voice is the block's own current
 * take when it has one ([MatchInput.takeMs]) and otherwise syllables ÷ measured pace. The length lies within
 * ±[TOLERANCE] of an estimated clip, and from the exact length up to +[TOLERANCE] of a measured one (never shorter than
 * its take needs). The range starts as near as it can to its first beat inside the beats' span (past it only when the beats are shorter than the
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
    fun pace(samples: List<Pair<Int, Long>>, fallback: Double = DEFAULT_PACE): Double =
        medianPace(samples)?.coerceIn(MIN_PACE, MAX_PACE) ?: fallback

    /** The median syllables per second over [samples] of at least 1 s and 3 syllables, unbounded; null without any. */
    fun medianPace(samples: List<Pair<Int, Long>>): Double? {
        val rates = samples.filter { (syl, ms) -> syl >= 3 && ms >= 1_000 }.map { (syl, ms) -> syl * 1000.0 / ms }.sorted()
        if (rates.isEmpty()) return null
        val mid = rates.size / 2
        return if (rates.size % 2 == 1) rates[mid] else (rates[mid - 1] + rates[mid]) / 2
    }

    /** The lengths a clip of about [needMs] may have: ±[TOLERANCE]; when [measured] (from a take), never shorter. */
    fun allowed(needMs: Long, measured: Boolean = false): LongRange =
        (if (measured) needMs else ceil(needMs * (1 - TOLERANCE)).toLong())..floor(needMs * (1 + TOLERANCE)).toLong()

    /**
     * [inputs] in story order → one answer each, in the same order. [cuts] = shot cuts (ms) from scene detection;
     * [reserved] = film already taken by blocks that keep their clips (film moments), which no input is placed over.
     */
    fun match(inputs: List<MatchInput>, beats: List<Beat>, cuts: List<Long>, durationMs: Long, pace: Double,
        reserved: List<LongRange> = emptyList()): List<ClipMatch> {
        val byId = beats.associateBy { it.id }
        val sortedCuts = cuts.filter { it in 0..durationMs }.distinct().sorted()
        val used = reserved.toMutableList()
        return inputs.map { input ->
            val take = input.takeMs?.takeIf { it > 0 }
            val measured = take != null
            val speech = take ?: speechMs(input.syllables, pace)
            val need = speech + input.padMs.coerceAtLeast(0)
            val ok = allowed(need, measured)
            fun answer(inMs: Long?, outMs: Long?, notes: Set<MatchNote>) = ClipMatch(input.blockId, inMs, outMs, speech, notes, need, measured)
            val own = input.beatIds.mapNotNull { byId[it] }
            if (own.isEmpty()) return@map answer(null, null, setOf(MatchNote.NO_BEATS))
            val start = own.minOf { it.startMs }.coerceIn(0, durationMs)
            val end = own.maxOf { it.endMs }.coerceIn(0, durationMs)
            val blocked = if (input.repeat) emptyList() else used
            val inside = place(start, end, start, need, ok, blocked, sortedCuts)
            val found = inside ?: place((start - need).coerceAtLeast(0), (end + need).coerceAtMost(durationMs), start, need, ok, blocked, sortedCuts)
                ?.let { it.copy(notes = it.notes + MatchNote.WIDENED) }
            if (found == null) return@map answer(null, null, setOf(MatchNote.NO_ROOM))
            used += found.inMs until found.outMs
            answer(found.inMs, found.outMs, found.notes)
        }
    }

    private data class Placed(val inMs: Long, val outMs: Long, val notes: Set<MatchNote>)

    /** The best range of about [need] (a length in [ok]) in [from]…[to] outside [used], starting as near [prefer] as it can. */
    private fun place(from: Long, to: Long, prefer: Long, need: Long, ok: LongRange, used: List<LongRange>, cuts: List<Long>): Placed? {
        return free(from, to, used).filter { (a, b) -> b - a >= ok.first }.mapNotNull { (a, b) ->
            val len = minOf(need, b - a)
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
