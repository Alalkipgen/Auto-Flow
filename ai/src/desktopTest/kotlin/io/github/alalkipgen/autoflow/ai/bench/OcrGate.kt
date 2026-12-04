package io.github.alalkipgen.autoflow.ai.bench

import io.github.alalkipgen.autoflow.core.subtitles.OcrRead
import kotlin.math.abs

/**
 * The on-device OCR gate (criteria fixed before the run in `docs/perf/ocr-on-device.md`): on-device passes a language when
 * its recall is at least [minRecall] (Gemini's − 3 points), ≥ 90 % of the found subtitles start and ≥ 90 % end within
 * ±250 ms, precision ≥ 90 % and the found subtitles' mean text CER ≤ 0.05 (the Gemini bench's floors). Scored by [OcrBench].
 */
object OcrGate {
    const val MARGIN = 0.03
    const val EDGE_MS = 250L
    const val MIN_EDGE_SHARE = 0.90
    const val MIN_PRECISION = 0.90
    const val MAX_CER = 0.05
    /** The Gemini bench's recall floor: zh's bar when its Gemini pass could not be run or left > 10 % of its sheets unanswered. */
    const val FALLBACK_RECALL = 0.95
    /** en's Gemini baseline: the dedupe live run 46947522097 (76 of 76 found, `docs/perf/ocr-dedupe.md`). */
    const val GEMINI_EN_RECALL = 1.0
    /** zh's Gemini pass on the same burn in the on-device OCR gate run 47072783133 (76 of 77 found): the fix round's re-run reuses it, no request. */
    const val GEMINI_ZH_RECALL = 76.0 / 77

    /** The recall on-device needs: Gemini's − [MARGIN], or [FALLBACK_RECALL] when Gemini's pass does not count. */
    fun minRecall(geminiRecall: Double?, sheets: Int = 1, noAnswer: Int = 0, stopped: Boolean = false): Double =
        if (geminiRecall == null || sheets == 0 || noAnswer * 10 > sheets || stopped) FALLBACK_RECALL else geminiRecall - MARGIN

    /** The share of found subtitles whose start (or [end]) is within ±[EDGE_MS]; 0 when none was found. */
    fun edgeShare(s: OcrBench.Score, end: Boolean): Double =
        if (s.pairs.isEmpty()) 0.0 else s.pairs.count { abs(if (end) it.endErrMs else it.startErrMs) <= EDGE_MS }.toDouble() / s.pairs.size

    /** Each criterion [s] fails, in plain words; empty = the language passes. */
    fun failures(s: OcrBench.Score, minRecall: Double): List<String> = buildList {
        if (s.recall < minRecall - 1e-9) add("recall ${pct(s.recall)} < ${pct(minRecall)}")
        val start = edgeShare(s, end = false)
        val end = edgeShare(s, end = true)
        if (start < MIN_EDGE_SHARE) add("${pct(start)} of the found subtitles start within ±$EDGE_MS ms < 90 %")
        if (end < MIN_EDGE_SHARE) add("${pct(end)} of the found subtitles end within ±$EDGE_MS ms < 90 %")
        if (s.precision < MIN_PRECISION) add("precision ${pct(s.precision)} < 90 %")
        if (s.meanCer > MAX_CER) add("text CER ${"%.3f".format(s.meanCer)} > $MAX_CER")
    }

    /** `reads.csv` (`ms,"text"`, quotes doubled, line breaks as `\n`) as both bench halves write it. */
    fun reads(csv: String): List<OcrRead> = csv.lines().drop(1).filter { it.isNotBlank() }.map { line ->
        val comma = line.indexOf(',')
        OcrRead(line.take(comma).toLong(), line.substring(comma + 1).removeSurrounding("\"").replace("\"\"", "\"").replace("\\n", "\n"))
    }

    fun pct(v: Double) = "${"%.1f".format(v * 100)} %"
}
