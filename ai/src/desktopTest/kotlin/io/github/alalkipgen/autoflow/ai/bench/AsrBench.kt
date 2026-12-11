package io.github.alalkipgen.autoflow.ai.bench

import io.github.alalkipgen.autoflow.core.ondevice.AsrScore

/**
 * One language of the on-device speech gate run: both engines' raw and number-free counts, who answered for Gemini, and the cue
 * timing (clips with a line starting within ±300 ms of the speech start, of the clips whose start was found).
 */
data class AsrRow(
    val lang: String,
    val clips: Int,
    val onDevice: AsrScore.Count,
    val onDeviceFree: AsrScore.Count,
    val gemini: AsrScore.Count,
    val geminiFree: AsrScore.Count,
    val model: String,
    /** Gemini answered with a Flash model (not Lite): the comparison counts. */
    val baseline: Boolean,
    val timing: Pair<Int, Int>,
    val geminiTiming: Pair<Int, Int>? = null,
) {
    val accuracyPasses: Boolean get() = baseline && AsrScore.passes(onDeviceFree, geminiFree)
    val timingPasses: Boolean get() = AsrBenchReport.timingPasses(timing)
    val passes: Boolean get() = accuracyPasses && timingPasses
}

/** The on-device speech gate report (`docs/perf/on-device-asr.md`): per language, then speed, the 60-min passes and the film (information). */
object AsrBenchReport {
    const val TIMING_BAR = 0.90

    private fun pct(c: AsrScore.Count) = "%.1f %%".format(c.rate * 100)
    private fun share(t: Pair<Int, Int>) = "${t.first} / ${t.second}"

    fun timingPasses(t: Pair<Int, Int>): Boolean = t.second > 0 && t.first.toDouble() / t.second >= TIMING_BAR

    fun markdown(
        rows: List<AsrRow>,
        film: Pair<Long, Long>?,
        tenMinWallMs: Long?,
        passes: Pair<Int, Long>?,
        peakRssKb: String?,
        engine: String,
        tokens: Long,
        requests: Int,
        quietLines: Long? = null,
    ): String = buildString {
        appendLine("# On-device transcription gate ($engine)")
        appendLine()
        appendLine("| Language | Clips | Unit | On-device (number-free) | Gemini (number-free) | On-device raw | Gemini raw | Gemini model | Accuracy | Timing ±300 ms (on-device) | Timing (Gemini, info) | Gate |")
        appendLine("|---|---|---|---|---|---|---|---|---|---|---|---|")
        for (r in rows) {
            val unit = if (r.lang in AsrScore.SYLLABLE_LANGS) "SER" else if (r.lang in AsrScore.CHARACTER_LANGS) "CER" else "WER"
            val accuracy = when { !r.baseline -> "no baseline"; r.accuracyPasses -> "PASS"; else -> "FAIL" }
            val timing = "${share(r.timing)} ${if (r.timingPasses) "PASS" else "FAIL"}"
            val verdict = when { !r.baseline -> "not judged"; r.passes -> "**PASS**"; else -> "FAIL" }
            appendLine("| ${r.lang} | ${r.clips} | $unit | ${pct(r.onDeviceFree)} | ${pct(r.geminiFree)} | ${pct(r.onDevice)} | ${pct(r.gemini)} | ${r.model} | $accuracy | $timing | ${r.geminiTiming?.let(::share) ?: "—"} | $verdict |")
        }
        appendLine()
        appendLine("- Speed: 10 min of sound in " + (tenMinWallMs?.let { "%.1f s on the runner".format(it / 1000.0) } ?: "—") + "; phone ≤ 5 min: PHONE_PENDING")
        appendLine("- 60 min: " + (passes?.let { (done, want) -> "$done / $want passes of 10 min with one engine, no crash" + (peakRssKb?.let { ", peak RSS ${it.toLong() / 1024} MB" } ?: "") } ?: "not measured") + "; on a phone: PHONE_PENDING")
        appendLine("- 2 min of silence + 2 min of music: " + (quietLines?.let { if (it == 0L) "no text, PASS" else "$it lines, FAIL" } ?: "not measured"))
        appendLine("- Film (information — its cues are timed to 0.5 s): " + (film?.let { (h, n) -> "$h / $n Tears of Steel cue starts with an on-device line within ±300 ms" } ?: "not measured"))
        appendLine("- Gemini: $requests requests, $tokens tokens")
        appendLine()
        val ship = rows.filter { it.passes }.map { it.lang }
        appendLine("Languages that pass the gate on the runner: ${ship.ifEmpty { listOf("none") }.joinToString(", ")}. On-device is offered for them once the phone checks pass.")
    }
}
