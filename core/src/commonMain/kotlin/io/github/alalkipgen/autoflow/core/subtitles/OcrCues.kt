package io.github.alalkipgen.autoflow.core.subtitles

import io.github.alalkipgen.autoflow.core.quality.ReadBackCompare
import io.github.alalkipgen.autoflow.core.recap.SrtCue

/** What one sampled frame shows in its subtitle band (N-9): [text] = "" when no subtitle is there. */
data class OcrRead(val atMs: Long, val text: String)

/**
 * Burned-in subtitles → cues (N-9, next-level §10): frames sampled every `stepMs`, each band read on its own, then
 * deduped. Consecutive readings of the same line — at most [MAX_DIFF] apart by [ReadBackCompare]'s character error
 * rate, both ways — are one cue; one stray frame between two readings of the same line (blank or misread) belongs to
 * it; one frame that could not be read is bridged, two end the cue ([MAX_GAP_STEPS] between readings). A cue runs from half a
 * step before its first frame to half a step after its last, so neighbours touch but never overlap; its text is the
 * reading seen most often (ties: the first seen). Same on Android, Windows and Linux: no request, no picture.
 */
object OcrCues {
    const val MAX_DIFF = 0.25
    const val MAX_GAP_STEPS = 2.5

    private class Run(val blank: Boolean, val reads: MutableList<OcrRead>)

    fun cues(reads: List<OcrRead>, stepMs: Long, maxDiff: Double = MAX_DIFF, compare: ReadBackCompare = ReadBackCompare()): List<SrtCue> {
        require(stepMs > 0) { "step must be > 0" }
        fun same(a: String, b: String): Boolean {
            val na = compare.normalize(a)
            val nb = compare.normalize(b)
            return na == nb || (compare.compare(a, b).cer <= maxDiff && compare.compare(b, a).cer <= maxDiff)
        }
        val runs = mutableListOf<Run>()
        for (read in reads.sortedBy { it.atMs }) {
            val text = clean(read.text)
            val blank = compare.normalize(text).isEmpty()
            val r = OcrRead(read.atMs, if (blank) "" else text)
            val last = runs.lastOrNull()
            val near = last != null && r.atMs - last.reads.last().atMs <= MAX_GAP_STEPS * stepMs
            if (last != null && near && last.blank == blank && (blank || same(last.reads.first().text, text))) last.reads += r
            else runs += Run(blank, mutableListOf(r))
        }
        val joined = mutableListOf<Run>()
        for (run in runs) {
            val n = joined.size
            val stray = joined.getOrNull(n - 1)
            val before = joined.getOrNull(n - 2)
            if (stray != null && before != null && stray.reads.size == 1 && !before.blank && !run.blank &&
                run.reads.first().atMs - before.reads.last().atMs <= MAX_GAP_STEPS * stepMs &&
                same(before.reads.first().text, run.reads.first().text)) {
                before.reads += stray.reads.filter { it.text.isNotEmpty() }
                before.reads += run.reads
                joined.removeAt(n - 1)
            } else joined += run
        }
        return joined.filter { !it.blank }.map { run ->
            SrtCue(maxOf(0L, run.reads.first().atMs - stepMs / 2), run.reads.last().atMs + stepMs - stepMs / 2, text(run.reads, compare))
        }
    }

    /** Lines trimmed, empty lines dropped. */
    fun clean(text: String): String = text.split('\n').map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n")

    /** The reading seen most often (by its normalised form); ties: the first seen. */
    private fun text(reads: List<OcrRead>, compare: ReadBackCompare): String {
        // groupBy keeps the first-seen order and maxByOrNull returns the first largest group.
        return reads.filter { it.text.isNotEmpty() }.groupBy { compare.normalize(it.text) }.values.maxByOrNull { it.size }?.first()?.text.orEmpty()
    }
}
