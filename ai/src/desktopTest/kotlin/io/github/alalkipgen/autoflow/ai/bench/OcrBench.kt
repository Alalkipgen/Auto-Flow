package io.github.alalkipgen.autoflow.ai.bench

import io.github.alalkipgen.autoflow.core.quality.ReadBackCompare
import io.github.alalkipgen.autoflow.core.recap.SrtCue
import kotlin.math.abs

/**
 * Burned-in subtitles bench (`docs/perf/ocr-subtitles.md`): cues read from burned-in subtitles against the `.srt` that was
 * burned in. A subtitle is **found** when an OCR cue overlapping it in time reads it with CER ≤ [MATCH_CER] (each OCR
 * cue used once, best CER first); [Score.recall] = found ÷ subtitles, [Score.precision] = OCR cues used ÷ OCR cues;
 * text CER and the start / end errors over the found ones.
 */
object OcrBench {
    const val MATCH_CER = 0.25

    /** The criteria, fixed before the live run. */
    const val MIN_RECALL = 0.95
    const val MIN_PRECISION = 0.90
    const val MAX_CER = 0.05
    const val MAX_MEDIAN_MS = 300L
    const val MAX_P90_MS = 600L

    data class Match(val truth: SrtCue, val ocr: SrtCue, val cer: Double) {
        val startErrMs: Long get() = ocr.startMs - truth.startMs
        val endErrMs: Long get() = ocr.endMs - truth.endMs
    }

    data class Score(val subtitles: Int, val cues: Int, val pairs: List<Match>, val missed: List<SrtCue>, val extra: List<SrtCue>) {
        val recall: Double get() = if (subtitles == 0) 0.0 else pairs.size.toDouble() / subtitles
        val precision: Double get() = if (cues == 0) 0.0 else pairs.size.toDouble() / cues
        val meanCer: Double get() = if (pairs.isEmpty()) 1.0 else pairs.sumOf { it.cer } / pairs.size
        val startMedianMs: Long get() = percentile(pairs.map { abs(it.startErrMs) }, 0.5)
        val startP90Ms: Long get() = percentile(pairs.map { abs(it.startErrMs) }, 0.9)
        val endMedianMs: Long get() = percentile(pairs.map { abs(it.endErrMs) }, 0.5)
        val endP90Ms: Long get() = percentile(pairs.map { abs(it.endErrMs) }, 0.9)

        /** Each criterion that fails, in plain words; empty = pass. */
        val failures: List<String> get() = buildList {
            if (recall < MIN_RECALL) add("found ${pct(recall)} of the subtitles < ${pct(MIN_RECALL)}")
            if (precision < MIN_PRECISION) add("${pct(precision)} of the cues are subtitles < ${pct(MIN_PRECISION)}")
            if (meanCer > MAX_CER) add("text CER ${"%.3f".format(meanCer)} > $MAX_CER")
            if (pairs.isEmpty()) add("no subtitle found, so no timing")
            else {
                if (startMedianMs > MAX_MEDIAN_MS || endMedianMs > MAX_MEDIAN_MS) add("median start / end error $startMedianMs / $endMedianMs ms > $MAX_MEDIAN_MS ms")
                if (startP90Ms > MAX_P90_MS || endP90Ms > MAX_P90_MS) add("90th-percentile start / end error $startP90Ms / $endP90Ms ms > $MAX_P90_MS ms")
            }
        }
    }

    /** `.srt` text as shown on screen: tags like `<i>` and `{\an8}` removed. */
    fun plain(text: String): String = text.replace(Regex("<[^>]*>|\\{[^}]*}"), "").lines().map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n")

    fun score(truth: List<SrtCue>, ocr: List<SrtCue>, compare: ReadBackCompare = ReadBackCompare()): Score {
        val candidates = truth.flatMap { t ->
            ocr.filter { o -> o.startMs < t.endMs && t.startMs < o.endMs }.map { o -> Match(t, o, compare.compare(plain(t.text), o.text).cer) }
        }.filter { it.cer <= MATCH_CER }.sortedWith(compareBy({ it.cer }, { abs(it.startErrMs) }))
        val usedT = mutableSetOf<SrtCue>()
        val usedO = mutableSetOf<SrtCue>()
        val pairs = mutableListOf<Match>()
        for (c in candidates) if (c.truth !in usedT && c.ocr !in usedO) { pairs += c; usedT += c.truth; usedO += c.ocr }
        return Score(truth.size, ocr.size, pairs.sortedBy { it.truth.startMs }, truth.filter { it !in usedT }, ocr.filter { it !in usedO })
    }

    /** The decision rule: the lowest rate that passes every criterion; null = none, so no Read burned-in subtitles. */
    fun decide(byFps: Map<Double, Score>): Double? = byFps.entries.filter { it.value.failures.isEmpty() }.minOfOrNull { it.key }

    private fun percentile(values: List<Long>, q: Double): Long {
        if (values.isEmpty()) return Long.MAX_VALUE
        val s = values.sorted()
        return s[((s.size - 1) * q).toInt().coerceIn(0, s.lastIndex)]
    }

    private fun pct(v: Double) = "${"%.1f".format(v * 100)} %"

    /** One rate's row of the report table. */
    fun row(fps: Double, s: Score): String =
        "| ${fps.fmt()} | ${s.subtitles} | ${s.cues} | ${s.pairs.size} | ${pct(s.recall)} | ${pct(s.precision)} | ${"%.3f".format(s.meanCer)} | " +
            "${ms(s.startMedianMs)} / ${ms(s.startP90Ms)} | ${ms(s.endMedianMs)} / ${ms(s.endP90Ms)} | ${if (s.failures.isEmpty()) "pass" else "fail: " + s.failures.joinToString("; ")} |"

    private fun ms(v: Long) = if (v == Long.MAX_VALUE) "–" else v.toString()

    const val HEADER = "| fps | subtitles | OCR cues | found | recall | precision | text CER | start error median / p90 (ms) | end error median / p90 (ms) | verdict |\n" +
        "|---|---|---|---|---|---|---|---|---|---|"

    private fun Double.fmt() = if (this % 1.0 == 0.0) toLong().toString() else toString()
}
