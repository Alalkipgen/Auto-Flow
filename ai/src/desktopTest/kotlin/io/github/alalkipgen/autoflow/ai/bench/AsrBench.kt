package io.github.alalkipgen.autoflow.ai.bench

import io.github.alalkipgen.autoflow.core.ondevice.AsrScore

/**
 * One language of the on-device speech gate run: both engines' raw and number-free counts, who answered for Gemini, the cue
 * timing (clips with a line starting within ±300 ms of the speech start, of the clips whose start was found) and the
 * script guard's count over the on-device text ([AsrScore.script]).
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
    val script: Pair<Int, Int>? = null,
) {
    val accuracyPasses: Boolean get() = baseline && AsrScore.passes(onDeviceFree, geminiFree)
    val timingPasses: Boolean get() = AsrBenchReport.timingPasses(timing)
    val passes: Boolean get() = accuracyPasses && timingPasses && scriptPasses

    /** The bar in percent: Gemini's number-free error + 3 points. */
    val barPct: Double get() = geminiFree.rate * 100 + 3.0
    val scriptPasses: Boolean get() = AsrScore.scriptPasses(script)

    /** Under the bar but within the floor on error and timing, with the script guard passed: a labeled choice. */
    val belowPasses: Boolean get() = !passes && baseline && scriptPasses && AsrScore.withinFloor(onDeviceFree, geminiFree) &&
        AsrBenchReport.timingPasses(timing, AsrBenchReport.TIMING_FLOOR)

    /** Within 1.5 points of the bar or the floor on fewer than 50 clips: 25 more clips decide it. */
    val onEdge: Boolean get() = baseline && clips < AsrBenchReport.EDGE_CLIPS && AsrScore.onEdge(onDeviceFree.rate * 100, barPct)
}

/** The on-device speech gate report (`docs/perf/on-device-asr.md`): per language, then speed, the 60-min passes and the film (information). */
object AsrBenchReport {
    const val TIMING_BAR = 0.90
    /** A choice below the bar still has at least 75 % of its lines within ±300 ms. */
    const val TIMING_FLOOR = 0.75
    /** A verdict on the edge is made on this many clips. */
    const val EDGE_CLIPS = 50
    /** The speed guard: 10 min of sound read in at most 10 min on the runner (no faster than real time fails). */
    const val SPEED_MAX_MS = 600_000L

    private fun pct(c: AsrScore.Count) = "%.1f %%".format(c.rate * 100)
    private fun share(t: Pair<Int, Int>) = "${t.first} / ${t.second}"

    fun timingPasses(t: Pair<Int, Int>, bar: Double = TIMING_BAR): Boolean = t.second > 0 && t.first.toDouble() / t.second >= bar

    /** The speed guard; an unmeasured speed is not judged here. */
    fun speedPasses(tenMinWallMs: Long?): Boolean = tenMinWallMs == null || tenMinWallMs <= SPEED_MAX_MS

    /** The verdict for [r] as `config/models.json` writes it: pass, below, or null (not shown / not judged). */
    fun verdict(r: AsrRow, tenMinWallMs: Long?): String? = when {
        !speedPasses(tenMinWallMs) -> null
        r.passes -> "pass"
        r.belowPasses -> "below"
        else -> null
    }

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
        appendLine("| Language | Clips | Unit | On-device (number-free) | Gemini (number-free) | Bar / floor | On-device raw | Gemini raw | Gemini model | Accuracy | Timing ±300 ms (on-device) | Timing (Gemini, info) | Script | Gate |")
        appendLine("|---|---|---|---|---|---|---|---|---|---|---|---|---|---|")
        val fast = speedPasses(tenMinWallMs)
        for (r in rows) {
            val unit = if (r.lang in AsrScore.SYLLABLE_LANGS) "SER" else if (r.lang in AsrScore.CHARACTER_LANGS) "CER" else "WER"
            val floorOk = AsrScore.withinFloor(r.onDeviceFree, r.geminiFree)
            val accuracy = when { !r.baseline -> "no baseline"; r.accuracyPasses -> "PASS"; floorOk -> "⚠ floor"; else -> "FAIL" }
            val timingOk = timingPasses(r.timing, TIMING_FLOOR)
            val timing = "${share(r.timing)} ${if (r.timingPasses) "PASS" else if (timingOk) "⚠ floor" else "FAIL"}"
            val script = r.script?.let { (own, all) -> "${if (all == 0) "—" else "%.0f %%".format(own * 100.0 / all)} ${if (r.scriptPasses) "PASS" else "FAIL"}" } ?: "—"
            val verdict = when {
                !r.baseline -> "not judged"
                !fast -> "FAIL (speed)"
                r.passes -> "**PASS**"
                r.belowPasses -> "⚠ below the bar"
                else -> "FAIL"
            } + if (r.onEdge) " · edge: run 25 more clips" else ""
            appendLine("| ${r.lang} | ${r.clips} | $unit | ${pct(r.onDeviceFree)} | ${pct(r.geminiFree)} | ${"%.1f / %.1f %%".format(r.barPct, AsrScore.floor(r.barPct))} | ${pct(r.onDevice)} | ${pct(r.gemini)} | ${r.model} | $accuracy | $timing | ${r.geminiTiming?.let(::share) ?: "—"} | $script | $verdict |")
        }
        appendLine()
        appendLine("- Speed: 10 min of sound in " + (tenMinWallMs?.let { "%.1f s on the runner (guard ≤ 600 s: %s)".format(it / 1000.0, if (fast) "PASS" else "FAIL") } ?: "—") + "; phone ≤ 5 min: PHONE_PENDING")
        appendLine("- 60 min: " + (passes?.let { (done, want) -> "$done / $want passes of 10 min with one engine, no crash" + (peakRssKb?.let { ", peak RSS ${it.toLong() / 1024} MB" } ?: "") } ?: "not measured") + "; on a phone: PHONE_PENDING")
        appendLine("- 2 min of silence + 2 min of music: " + (quietLines?.let { if (it == 0L) "no text, PASS" else "$it lines, FAIL" } ?: "not measured"))
        appendLine("- Film (information — its cues are timed to 0.5 s): " + (film?.let { (h, n) -> "$h / $n Tears of Steel cue starts with an on-device line within ±300 ms" } ?: "not measured"))
        appendLine("- Gemini: $requests requests, $tokens tokens")
        appendLine()
        val ship = rows.filter { verdict(it, tenMinWallMs) == "pass" }.map { it.lang }
        val below = rows.filter { verdict(it, tenMinWallMs) == "below" }.map { it.lang }
        appendLine("Languages that pass the gate on the runner: ${ship.ifEmpty { listOf("none") }.joinToString(", ")}. On-device is offered for them once the phone checks pass.")
        appendLine("Below the bar but within the floor (a labeled choice): ${below.ifEmpty { listOf("none") }.joinToString(", ")}.")
        rows.filter { it.onEdge }.takeIf { it.isNotEmpty() }?.let { e -> appendLine("On the edge (within 1.5 points of the bar or floor; run 25 more clips, judge on 50): ${e.joinToString(", ") { it.lang }}.") }
    }
}
