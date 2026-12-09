package io.github.alalkipgen.autoflow.core.watch

import kotlinx.serialization.Serializable

/**
 * One story beat Watch Mode saw in the film: [id] B001… in time order, [startMs]…[endMs] in film
 * time (absolute), what is seen in Burmese ([visualMy], for the user), what is said word for word in the original
 * language ([dialogue]), who is in it ([castIds]) and how much it matters to the story ([importance] 1–5).
 */
@Serializable
data class Beat(
    val id: String,
    val startMs: Long,
    val endMs: Long,
    val type: BeatType,
    val visualMy: String = "",
    val dialogue: String = "",
    val castIds: List<String> = emptyList(),
    val importance: Int = 3,
)

@Serializable
enum class BeatType { DIALOGUE, VISUAL, MIXED }

/** One request's part of the film, [startMs]…[endMs] absolute; [index] counts from 0. */
@Serializable
data class BeatWindow(val index: Int, val startMs: Long, val endMs: Long)

/** The rules for beats: the windows a film is watched in, what makes a beat valid, duplicates, numbering. */
object BeatRules {
    const val WINDOW_MS = 55_000L
    const val OVERLAP_MS = 5_000L
    const val MIN_MS = 1_000L
    const val MAX_MS = 20_000L

    /** How far a beat may reach past its window: at 1 fps the model only sees whole seconds. */
    const val EDGE_MS = 1_000L

    /**
     * The windows of a film [durationMs] long: [windowMs] each, the next starting [overlapMs] before the last ends, so a
     * beat cut by a window's end is seen whole in the next. A last window adding less than a fifth of a window is
     * joined to the one before it.
     */
    fun windows(durationMs: Long, windowMs: Long = WINDOW_MS, overlapMs: Long = OVERLAP_MS): List<BeatWindow> {
        if (durationMs <= 0) return emptyList()
        val size = windowMs.coerceAtLeast(10_000)
        val step = (size - overlapMs.coerceIn(0, size / 2)).coerceAtLeast(1_000)
        val out = mutableListOf<BeatWindow>()
        var start = 0L
        while (true) {
            val end = minOf(durationMs, start + size)
            out += BeatWindow(out.size, start, end)
            if (end >= durationMs) break
            start += step
        }
        if (out.size > 1 && out.last().endMs - out[out.size - 2].endMs < size / 5) {
            out.removeAt(out.lastIndex)
            out[out.lastIndex] = out.last().copy(endMs = durationMs)
        }
        return out
    }

    /** Why [beat] is not valid in [window] (plain English, for a repair note), or null. */
    fun problem(beat: Beat, window: BeatWindow, edgeMs: Long = EDGE_MS): String? = check(beat, window, edgeMs)?.text

    /**
     * [beat]'s first problem in [window]: [Problem.text] as [problem] says it. A beat may reach [edgeMs] past the window
     * ([EDGE_MS]: at 1 fps the model only sees whole seconds). After [fix] only an empty `visualMy` or a DIALOGUE beat
     * without words can be left — the problems that need the window's picture or sound again.
     */
    fun check(beat: Beat, window: BeatWindow, edgeMs: Long = EDGE_MS): Problem? {
        val len = beat.endMs - beat.startMs
        return when {
            len <= 0 -> Problem("it ends before it starts")
            beat.startMs < window.startMs - edgeMs || beat.endMs > window.endMs + edgeMs ->
                Problem("it is outside this part (${seconds(beat.startMs)}–${seconds(beat.endMs)} s; the part is ${seconds(window.startMs)}–${seconds(window.endMs)} s)")
            len < MIN_MS -> Problem("it is shorter than 1 second")
            len > MAX_MS -> Problem("it is longer than 20 seconds (split it)")
            beat.importance !in 1..5 -> Problem("importance must be 1 to 5")
            beat.visualMy.isBlank() -> Problem("visualMy is empty")
            beat.type == BeatType.DIALOGUE && beat.dialogue.isBlank() -> Problem("a DIALOGUE beat needs the words said")
            else -> null
        }
    }

    /** One [check] result. */
    data class Problem(val text: String)

    /**
     * What code fixes in [beat] with no request, keeping what it says — start and end swapped; a beat
     * reaching past [window] cut to it; one shorter than [MIN_MS] widened to [MIN_MS] around its middle, inside the
     * window; one longer than [MAX_MS] cut into equal parts of at most [MAX_MS] (each with the beat's fields); an
     * importance outside 1–5 brought to the nearest end. A beat with less than [MIN_MS] inside the window is dropped: the
     * overlapping part that shows that time lists it (`beats` empty). [Fixed.notes] names each fix (empty = none).
     */
    fun fix(beat: Beat, window: BeatWindow): Fixed {
        val notes = mutableListOf<String>()
        var b = beat
        if (b.startMs > b.endMs) { b = b.copy(startMs = b.endMs, endMs = b.startMs); notes += SWAPPED }
        val inside = minOf(b.endMs, window.endMs) - maxOf(b.startMs, window.startMs)
        val outside = b.startMs < window.startMs - EDGE_MS || b.endMs > window.endMs + EDGE_MS
        if (outside && inside < MIN_MS) return Fixed(emptyList(), listOf(OUTSIDE))
        if (outside) { b = clamp(b, window); notes += CUT }
        if (b.importance !in 1..5) { b = b.copy(importance = b.importance.coerceIn(1, 5)); notes += IMPORTANCE }
        val len = b.endMs - b.startMs
        if (len < MIN_MS) {
            var start = (b.startMs + len / 2 - MIN_MS / 2).coerceIn(window.startMs, maxOf(window.startMs, window.endMs - MIN_MS))
            var end = minOf(start + MIN_MS, window.endMs)
            if (end - start < MIN_MS) {
                // The window itself is shorter than MIN_MS: use the EDGE_MS past it that [check] allows.
                end = minOf(start + MIN_MS, window.endMs + EDGE_MS)
                start = maxOf(end - MIN_MS, window.startMs - EDGE_MS, 0)
            }
            b = b.copy(startMs = start, endMs = end)
            notes += WIDENED
        }
        if (b.endMs - b.startMs > MAX_MS) {
            val parts = ((b.endMs - b.startMs + MAX_MS - 1) / MAX_MS).toInt()
            val step = (b.endMs - b.startMs) / parts
            notes += "longer than 20 seconds, cut into $parts parts"
            return Fixed(List(parts) { i -> b.copy(startMs = b.startMs + i * step, endMs = if (i == parts - 1) b.endMs else b.startMs + (i + 1) * step) }, notes)
        }
        return Fixed(listOf(b), notes)
    }

    /** One [fix] result: [beats] = the beat as fixed (several when cut, none when dropped); [notes] = each fix made. */
    data class Fixed(val beats: List<Beat>, val notes: List<String>)

    const val SWAPPED = "start and end were swapped"
    const val OUTSIDE = "outside this part: the part that shows that time lists it"
    const val CUT = "cut to this part"
    const val IMPORTANCE = "importance brought into 1 to 5"
    const val WIDENED = "shorter than 1 second, widened to 1 second"

    /** [beat] cut to [window] (it may reach the edge past it). */
    fun clamp(beat: Beat, window: BeatWindow): Beat =
        beat.copy(startMs = beat.startMs.coerceIn(window.startMs, window.endMs), endMs = beat.endMs.coerceIn(window.startMs, window.endMs))

    /** Two beats of the same type overlapping by more than half of the shorter one are one beat seen twice. */
    fun duplicate(a: Beat, b: Beat): Boolean {
        if (a.type != b.type) return false
        val overlap = minOf(a.endMs, b.endMs) - maxOf(a.startMs, b.startMs)
        return overlap > 0 && overlap * 2 > minOf(a.endMs - a.startMs, b.endMs - b.startMs)
    }

    /** [ledger] plus the beats of [added] that do not duplicate one already kept, numbered B001… in time order. */
    fun merge(ledger: List<Beat>, added: List<Beat>): List<Beat> {
        val kept = ledger.toMutableList()
        added.sortedBy { it.startMs }.forEach { b -> if (kept.none { duplicate(it, b) }) kept += b }
        return number(kept)
    }

    /** Continuous ids B001, B002… by start time (then end time). */
    fun number(beats: List<Beat>): List<Beat> =
        beats.sortedWith(compareBy({ it.startMs }, { it.endMs })).mapIndexed { i, b -> b.copy(id = id(i + 1)) }

    fun id(n: Int): String = "B" + n.toString().padStart(3, '0')

    private fun seconds(ms: Long): String = if (ms % 1000 == 0L) (ms / 1000).toString() else (ms / 1000.0).toString()
}
