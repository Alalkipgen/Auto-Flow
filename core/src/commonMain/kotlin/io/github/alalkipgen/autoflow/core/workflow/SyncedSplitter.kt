package io.github.alalkipgen.autoflow.core.workflow

import io.github.alalkipgen.autoflow.core.CoreError
import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.lyrics.LyricLine
import io.github.alalkipgen.autoflow.core.lyrics.LyricSync
import io.github.alalkipgen.autoflow.core.model.AnalysisSection
import io.github.alalkipgen.autoflow.core.model.Section
import io.github.alalkipgen.autoflow.core.model.Shot

/**
 * Synced splitting (`mv-lyrics-timing`): shots cut on synced lyric lines. Section boundaries move to the synced start of
 * their first line; within a section a shot ends on a line start near its target length — the clip length for verses,
 * about 60 % of it for a chorus — and never runs past the clip length. Gaps with no lines (intro, solos, outro) get
 * their own shots, split evenly. Without synced lines use [ShotSplitter] (estimated, labelled).
 */
object SyncedSplitter {
    const val CHORUS_SHARE = 0.6
    const val MIN_SHOT_MS = 2_000L

    /**
     * [sections] with their times taken from the synced [lines] (a section with no lines keeps its own, kept in order).
     * [lines] may be the saved ones as they are: unsorted, or starting after [durationMs].
     */
    fun sections(sections: List<AnalysisSection>, lines: List<LyricLine>, durationMs: Long): List<AnalysisSection> {
        var cursor = 0
        val starts = sections.map { s ->
            val own = LyricSync.lines(s.lyricsMy)
            val first = own.firstOrNull()?.let { text -> (cursor until lines.size).firstOrNull { lines[it].text.trim() == text } }
            if (first != null) cursor = first + own.size
            first?.let { lines[it].startMs }?.takeIf { it < durationMs } // a line after the song's end does not move a section
        }
        val fixed = starts.toMutableList()
        sections.indices.forEach { i ->
            if (fixed[i] == null) {
                val prev = (i - 1 downTo 0).firstNotNullOfOrNull { fixed[it] } ?: 0L
                val next = (i + 1 until sections.size).firstNotNullOfOrNull { starts[it] } ?: durationMs
                // Lines out of order can put the next start before the previous one: never an empty range.
                fixed[i] = if (i == 0) 0L else sections[i].startMs.coerceIn(prev, maxOf(prev, next))
            }
        }
        if (fixed.isNotEmpty()) fixed[0] = 0L
        return sections.mapIndexed { i, s -> s.copy(startMs = fixed[i]!!, endMs = fixed.getOrNull(i + 1) ?: durationMs) }
            .filter { it.endMs > it.startMs }
    }

    fun split(durationMs: Long, clipMs: Long, lines: List<LyricLine>, sections: List<AnalysisSection>? = null): CoreResult<List<Shot>> {
        if (durationMs <= 0) return CoreResult.Err(CoreError.InvalidInput("Song duration must be greater than 0"))
        if (clipMs <= 0) return CoreResult.Err(CoreError.InvalidInput("Clip length must be greater than 0"))
        val sung = lines.filter { it.startMs < durationMs }.sortedBy { it.startMs }
        if (sung.isEmpty()) return ShotSplitter.split(durationMs, clipMs, sections)
        val timed = sections?.takeIf { it.isNotEmpty() }?.let { sections(it, sung, durationMs) }.orEmpty()
        // Boundaries: section starts and the edges of every instrumental gap (no line for at least MIN_SHOT_MS).
        val edges = sortedSetOf(0L, durationMs)
        timed.forEach { edges += it.startMs }
        var lastEnd = 0L
        sung.forEach { line ->
            if (line.startMs - lastEnd >= MIN_SHOT_MS) { edges += lastEnd; edges += line.startMs }
            lastEnd = maxOf(lastEnd, minOf(line.endMs, durationMs))
        }
        if (durationMs - lastEnd >= MIN_SHOT_MS) edges += lastEnd
        // Segments shorter than MIN_SHOT_MS join the one before them.
        val segments = mutableListOf<LongArray>()
        edges.filter { it in 0..durationMs }.zipWithNext().forEach { (a, b) ->
            if (b - a < MIN_SHOT_MS && segments.isNotEmpty()) segments.last()[1] = b else segments += longArrayOf(a, b)
        }
        if (segments.size > 1 && segments.last().let { it[1] - it[0] } < MIN_SHOT_MS) {
            val tail = segments.removeAt(segments.lastIndex)
            segments.last()[1] = tail[1]
        }
        val shots = mutableListOf<Triple<Long, Long, Section?>>()
        for ((a, b) in segments.map { it[0] to it[1] }) {
            val type = timed.lastOrNull { it.startMs <= (a + b) / 2 }?.type
            val cuts = sung.map { it.startMs }.filter { it > a && it < b }
            val instrumental = sung.none { it.startMs < b && it.endMs > a && minOf(it.endMs, b) - maxOf(it.startMs, a) >= MIN_SHOT_MS / 2 }
            if (instrumental) { even(a, b, clipMs).forEach { (x, y) -> shots += Triple(x, y, type) }; continue }
            val target = if (type == Section.CHORUS) maxOf(MIN_SHOT_MS, (clipMs * CHORUS_SHARE).toLong()) else clipMs
            var at = a
            while (true) {
                val candidates = cuts.filter { it - at >= MIN_SHOT_MS && it - at <= clipMs && b - it >= MIN_SHOT_MS }
                val more = b - at > clipMs || (b - at > target + MIN_SHOT_MS && candidates.isNotEmpty())
                if (!more) break
                // No line start in reach: equal parts up to the next one, so a later cut still lands on it.
                val next = cuts.firstOrNull { it > at }?.takeIf { b - it >= MIN_SHOT_MS }
                val forced = if (next != null && next - at > clipMs) at + (next - at) / ((next - at + clipMs - 1) / clipMs)
                    else minOf(at + clipMs, b - MIN_SHOT_MS)
                val cut = candidates.minByOrNull { kotlin.math.abs(it - at - target) } ?: forced.takeIf { it - at >= MIN_SHOT_MS } ?: break
                shots += Triple(at, cut, type)
                at = cut
            }
            if (b - at > clipMs) even(at, b, clipMs).forEach { (x, y) -> shots += Triple(x, y, type) } else shots += Triple(at, b, type)
        }
        return CoreResult.Ok(shots.mapIndexed { i, (x, y, t) -> Shot(number = i + 1, startMs = x, durationMs = y - x, section = t) })
    }

    /** [start]..[end] in equal parts no longer than [clipMs]. */
    private fun even(start: Long, end: Long, clipMs: Long): List<Pair<Long, Long>> {
        val parts = ((end - start + clipMs - 1) / clipMs).coerceAtLeast(1)
        val size = (end - start) / parts
        return (0 until parts).map { i -> (start + i * size) to (if (i == parts - 1) end else start + (i + 1) * size) }
    }
}
