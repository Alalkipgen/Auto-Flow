package io.github.alalkipgen.autoflow.core.watch

/**
 * N-12 Shorts finder (spec §10; `docs/perf/highlights.md`): clips of [MIN_MS]…[MAX_MS] from runs of a beat ledger's
 * important beats — no AI request, no picture: only the beats' times and importance. A clip is a whole number of
 * consecutive beats of one run (beats at most [JOIN_GAP_MS] apart), holds at least one beat of importance ≥ [SEED],
 * and is scored by its seconds weighted by importance ([weight]); the best clips that do not overlap are kept, at most
 * [MAX_CLIPS], best first. The same ledger always gives the same clips, whatever the beats' order.
 */
object Highlights {
    const val MIN_MS = 15_000L
    const val MAX_MS = 60_000L

    /** Beats this close (or overlapping) belong to one run: a clip never jumps over a hole in the ledger. */
    const val JOIN_GAP_MS = 2_000L

    /** A clip needs one beat at least this important. */
    const val SEED = 4
    const val MAX_CLIPS = 5

    /**
     * One clip: [score] = Σ a beat's milliseconds × [weight] (half-points, so it stays a whole number); [peak] = its most
     * important beat's importance.
     */
    data class Highlight(val startMs: Long, val endMs: Long, val beatIds: List<String>, val peak: Int, val score: Long) {
        val durationMs: Long get() = endMs - startMs
    }

    /**
     * Half-points a beat's millisecond counts by its importance: 5 → 6, 4 → 4, 3 → 1 (context), 2 → −1, 1 → −2, so a
     * clip grows into neighbouring context but its dull edges are cut.
     */
    fun weight(importance: Int): Int = when {
        importance >= 5 -> 6
        importance == 4 -> 4
        importance == 3 -> 1
        importance == 2 -> -1
        else -> -2
    }

    fun find(beats: List<Beat>, minMs: Long = MIN_MS, maxMs: Long = MAX_MS, maxClips: Int = MAX_CLIPS): List<Highlight> {
        val candidates = runs(beats.sortedWith(compareBy({ it.startMs }, { it.endMs }, { it.id })))
            .flatMap { candidates(it, minMs, maxMs) }
            .sortedWith(compareByDescending<Highlight> { it.score }.thenBy { it.durationMs }.thenBy { it.startMs })
        val picked = mutableListOf<Highlight>()
        for (c in candidates) {
            if (picked.size >= maxClips) break
            if (picked.none { it.startMs < c.endMs && c.startMs < it.endMs }) picked += c
        }
        return picked
    }

    private fun runs(sorted: List<Beat>): List<List<Beat>> {
        val runs = mutableListOf<MutableList<Beat>>()
        var reach = Long.MIN_VALUE
        for (beat in sorted) {
            if (runs.isEmpty() || beat.startMs - reach > JOIN_GAP_MS) runs += mutableListOf<Beat>()
            runs.last() += beat
            reach = maxOf(reach, beat.endMs)
        }
        return runs
    }

    private fun candidates(run: List<Beat>, minMs: Long, maxMs: Long): List<Highlight> = buildList {
        for (i in run.indices) {
            var end = Long.MIN_VALUE
            var score = 0L
            var peak = Int.MIN_VALUE
            for (j in i until run.size) {
                val beat = run[j]
                end = maxOf(end, beat.endMs)
                score += (beat.endMs - beat.startMs) * weight(beat.importance)
                peak = maxOf(peak, beat.importance)
                val length = end - run[i].startMs
                if (length > maxMs) break
                if (length >= minMs && peak >= SEED) add(Highlight(run[i].startMs, end, run.subList(i, j + 1).map { it.id }, peak, score))
            }
        }
    }

    /** Two clips of different ledgers match when they overlap by ≥ 50 % of the shorter one (the beats' rule, P13-0b T4b). */
    fun matches(a: Highlight, b: Highlight): Boolean {
        val overlap = minOf(a.endMs, b.endMs) - maxOf(a.startMs, b.startMs)
        val shorter = minOf(a.durationMs, b.durationMs)
        return shorter > 0 && overlap > 0 && overlap * 2 >= shorter
    }

    /** How many of [reference]'s clips one of [other]'s matches. */
    fun agreement(reference: List<Highlight>, other: List<Highlight>): Int = reference.count { r -> other.any { matches(r, it) } }
}
