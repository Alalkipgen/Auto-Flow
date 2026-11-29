package io.github.alalkipgen.autoflow.core.lyrics

import io.github.alalkipgen.autoflow.core.model.Shot

/**
 * P10-4 "✎ Write it myself" (D-115): the lyrics of each shot without AI. Synced lyrics ([LyricTimings] made for these
 * lyrics) place every line exactly; otherwise the song is shared out by line length and the result is marked estimated.
 * A line goes to the shot it overlaps most (the earlier one on a tie); lines keep their original text and order.
 */
object ShotLyrics {
    data class Attached(val byShot: Map<Int, String>, val estimated: Boolean)

    fun attach(shots: List<Shot>, lyrics: String, timings: LyricTimings?, durationMs: Long): Attached {
        val lines = LyricSync.lines(lyrics)
        if (lines.isEmpty() || shots.isEmpty()) return Attached(emptyMap(), estimated = false)
        val exact = timings?.takeIf { LyricSync.matches(it, lyrics) }?.lines
        val spans = exact?.map { Triple(it.text, it.startMs, it.endMs) } ?: estimate(lines, durationMs)
        val byShot = linkedMapOf<Int, MutableList<String>>()
        spans.forEach { (text, start, end) ->
            val shot = shots.maxByOrNull { overlap(it, start, end) }?.takeIf { overlap(it, start, end) > 0 }
                ?: shots.minBy { kotlin.math.abs(it.startMs - start) }
            byShot.getOrPut(shot.number) { mutableListOf() } += text
        }
        return Attached(byShot.mapValues { it.value.joinToString("\n") }, estimated = exact == null)
    }

    /** Lines spread over the whole song by their length (letters), at least one share each. */
    internal fun estimate(lines: List<String>, durationMs: Long): List<Triple<String, Long, Long>> {
        val weights = lines.map { maxOf(1, it.count { c -> !c.isWhitespace() }) }
        val total = weights.sum().toDouble()
        var at = 0.0
        return lines.mapIndexed { i, line ->
            val start = (at / total * durationMs).toLong()
            at += weights[i]
            Triple(line, start, (at / total * durationMs).toLong())
        }
    }

    private fun overlap(shot: Shot, start: Long, end: Long): Long =
        minOf(shot.startMs + shot.durationMs, end) - maxOf(shot.startMs, start)
}
