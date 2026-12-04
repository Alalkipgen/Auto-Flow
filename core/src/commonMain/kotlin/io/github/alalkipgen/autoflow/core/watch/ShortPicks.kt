package io.github.alalkipgen.autoflow.core.watch

import io.github.alalkipgen.autoflow.core.recap.SrtCue

/**
 * Long → Shorts (F5 U-4, v1-final-plan §3.4 #3, D-221): rule-based clips for any project with a long video — no AI, no
 * upload, only the times the project already has. A window of [LENGTHS] starts on a boundary (a line's start or a scene
 * cut) and ends on a line's edge or a cut near its length ([snap]), so a clip does not start or end in the middle of a
 * sentence where it can help it. It is scored by how busy it is: the milliseconds someone speaks in it (overlapping
 * lines counted once) plus [CUT_MS] per scene cut inside it, per mille of its length in steps of [STEP] ([Pick.score]).
 * The busiest windows that do not overlap are kept, at most [MAX_CLIPS], best first (a longer clip wins a tie, then the
 * earlier one); a stretch with no speech and no cut is never picked. When Watch was
 * used, [Highlights.find] on the approved beats gives the AI ideas, listed first ([withIdeas]). The same times always
 * give the same picks.
 */
object ShortPicks {
    val LENGTHS = listOf(60_000L, 45_000L, 30_000L)
    const val SNAP_MS = 5_000L
    const val CUT_MS = 1_500L
    const val MAX_CLIPS = 5

    /** Scores are compared in steps of 5 % (per mille). */
    const val STEP = 50L

    /** One clip: [score] = activity per mille of its length (0 for an AI idea); [idea] = from the approved beats. */
    data class Pick(val startMs: Long, val endMs: Long, val score: Int, val idea: Boolean = false) {
        val durationMs: Long get() = endMs - startMs
    }

    fun find(durationMs: Long, speech: List<SrtCue>, cuts: List<Long>, maxClips: Int = MAX_CLIPS): List<Pick> {
        if (durationMs < LENGTHS.min()) return emptyList()
        val talk = Speech(speech.filter { it.endMs > it.startMs }.map { it.startMs.coerceIn(0, durationMs) to it.endMs.coerceIn(0, durationMs) })
        val cutTimes = cuts.filter { it in 1 until durationMs }.distinct().sorted().toLongArray()
        val bounds = (listOf(0L, durationMs) + talk.edges() + cutTimes.toList()).distinct().sorted().toLongArray()
        val starts = (listOf(0L) + talk.starts() + cutTimes.toList()).distinct().sorted()
        val candidates = buildList {
            for (s in starts) for (length in LENGTHS) {
                val full = s + length
                if (full > durationMs) continue
                val end = snap(bounds, s, full, durationMs, talk)
                val score = score(s, end, talk, cutTimes)
                if (score > 0) add(Pick(s, end, score))
            }
        }.sortedWith(compareByDescending<Pick> { it.score }.thenByDescending { it.durationMs }.thenBy { it.startMs })
        val picked = mutableListOf<Pick>()
        for (c in candidates) {
            if (picked.size >= maxClips) break
            if (picked.none { it.startMs < c.endMs && c.startMs < it.endMs }) picked += c
        }
        return picked
    }

    /**
     * The clip's end for a window [start] → [full]: the last boundary in (full − [SNAP_MS], full] not inside a line; else,
     * when [full] falls inside a line, that line's end if it is at most [SNAP_MS] later (and the clip stays within the
     * longest length and the video), or its start if the clip keeps at least the shortest length less [SNAP_MS]; else [full].
     */
    private fun snap(bounds: LongArray, start: Long, full: Long, durationMs: Long, talk: Speech): Long {
        var i = upper(bounds, full) - 1
        while (i >= 0 && bounds[i] > full - SNAP_MS) {
            if (!talk.inside(bounds[i])) return bounds[i]
            i--
        }
        val line = talk.covering(full) ?: return full
        if (line.second - full <= SNAP_MS && line.second <= minOf(start + LENGTHS.max(), durationMs)) return line.second
        if (line.first - start >= LENGTHS.min() - SNAP_MS) return line.first
        return full
    }

    private fun score(startMs: Long, endMs: Long, talk: Speech, cuts: LongArray): Int {
        val length = endMs - startMs
        if (length <= 0) return 0
        val inCuts = (lower(cuts, endMs) - upper(cuts, startMs)).coerceAtLeast(0)
        val perMille = (talk.between(startMs, endMs) + inCuts * CUT_MS) * 1000 / length
        // In steps of [STEP]: a clip a little denser only because it is shorter ties, and the longer one wins.
        return (perMille / STEP * STEP).toInt()
    }

    /**
     * Spoken time: the lines as they are (sorted by start, with the latest end so far, for "inside a line") and merged
     * into non-overlapping spans with running totals (overlapping lines counted once), for quick sums.
     */
    private class Speech(lines: List<Pair<Long, Long>>) {
        private val lineStart: LongArray
        private val lineEnd: LongArray
        /** Index of the line with the latest end among lines 0..k. */
        private val reach: IntArray
        private val start: LongArray
        private val end: LongArray
        private val before: LongArray

        init {
            val sorted = lines.filter { it.second > it.first }.sortedWith(compareBy({ it.first }, { it.second }))
            lineStart = LongArray(sorted.size) { sorted[it].first }
            lineEnd = LongArray(sorted.size) { sorted[it].second }
            reach = IntArray(sorted.size)
            for (k in sorted.indices) reach[k] = if (k > 0 && lineEnd[reach[k - 1]] >= lineEnd[k]) reach[k - 1] else k
            val merged = mutableListOf<LongArray>()
            for ((a, b) in sorted) {
                val last = merged.lastOrNull()
                if (last != null && a <= last[1]) last[1] = maxOf(last[1], b) else merged += longArrayOf(a, b)
            }
            start = LongArray(merged.size) { merged[it][0] }
            end = LongArray(merged.size) { merged[it][1] }
            before = LongArray(merged.size + 1).also { for (k in merged.indices) it[k + 1] = it[k] + end[k] - start[k] }
        }

        fun edges(): List<Long> = lineStart.toList() + lineEnd.toList()
        fun starts(): List<Long> = lineStart.toList()

        /** Spoken ms in [0, t). */
        private fun upTo(t: Long): Long {
            val k = upper(end, t) // spans ending at or before t
            return before[k] + if (k < start.size && start[k] < t) t - start[k] else 0
        }

        fun between(a: Long, b: Long): Long = upTo(b) - upTo(a)

        /** The line [t] is strictly inside (the one that ends last), or null. */
        fun covering(t: Long): Pair<Long, Long>? {
            val k = lower(lineStart, t) - 1 // lines starting before t
            if (k < 0) return null
            val r = reach[k]
            return if (lineEnd[r] > t) lineStart[r] to lineEnd[r] else null
        }

        fun inside(t: Long): Boolean = covering(t) != null
    }

    /** The first index whose value is greater than [v]. */
    private fun upper(a: LongArray, v: Long): Int {
        var lo = 0; var hi = a.size
        while (lo < hi) { val m = (lo + hi) ushr 1; if (a[m] <= v) lo = m + 1 else hi = m }
        return lo
    }

    /** The first index whose value is at least [v]. */
    private fun lower(a: LongArray, v: Long): Int {
        var lo = 0; var hi = a.size
        while (lo < hi) { val m = (lo + hi) ushr 1; if (a[m] < v) lo = m + 1 else hi = m }
        return lo
    }

    /**
     * The AI ideas (best first, marked [Pick.idea]), then the rule picks that do not match one ([Highlights.matches]:
     * half of the shorter covered), so one moment is listed once.
     */
    fun withIdeas(ideas: List<Highlights.Highlight>, picks: List<Pick>): List<Pick> =
        ideas.map { Pick(it.startMs, it.endMs, 0, idea = true) } +
            picks.filter { p -> ideas.none { Highlights.matches(it, Highlights.Highlight(p.startMs, p.endMs, emptyList(), 0, 0)) } }

    /** [cues] that show in the clip, moved to clip time (the clip starts at 0) and cut to its length; empty lines dropped. */
    fun clipCues(cues: List<SrtCue>, startMs: Long, endMs: Long): List<SrtCue> = cues
        .filter { it.text.isNotBlank() && it.endMs > it.startMs && it.endMs > startMs && it.startMs < endMs }
        .sortedBy { it.startMs }
        .map { SrtCue((it.startMs - startMs).coerceAtLeast(0), minOf(it.endMs, endMs) - startMs, it.text) }
}
