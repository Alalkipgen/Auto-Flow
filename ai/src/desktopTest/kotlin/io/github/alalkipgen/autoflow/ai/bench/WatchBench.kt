package io.github.alalkipgen.autoflow.ai.bench

import io.github.alalkipgen.autoflow.ai.Usage
import io.github.alalkipgen.autoflow.ai.usage.CostEstimate
import io.github.alalkipgen.autoflow.ai.watch.BeatLedgerPass
import io.github.alalkipgen.autoflow.core.recap.SrtCue
import io.github.alalkipgen.autoflow.core.watch.Beat
import io.github.alalkipgen.autoflow.core.watch.BeatType
import io.github.alalkipgen.autoflow.core.watch.BeatWindow
import kotlin.math.roundToLong
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

/** The watch bench's scoring and report (the watch levers' two arms), apart from the live run so it is tested offline. */
object WatchBench {
    /** The watch token gate: tokens per 10 minutes of film at 1 fps, LOW resolution. */
    const val GATE_PER_10_MIN = 60_000L

    /**
     * One window's request(s): its beats, beats left out, requests, the tokens Gemini reported, the model, seconds; watch levers:
     * [split] what the tokens paid for, the beats code fixed with no request ([codeFixes]), the repairs sent with the
     * video, the thinking asked and the price ([usd], null when a model has no rate in config).
     */
    data class WindowRun(
        val index: Int, val startMs: Long, val endMs: Long, val beats: Int, val leftOut: Int, val requests: Int,
        val promptTokens: Long, val outputTokens: Long, val thoughtTokens: Long, val model: String, val ms: Long, val shifted: Boolean,
        val split: Split = Split(), val codeFixes: Int = 0, val videoRepairs: Int = 0,
        val thinking: String = "", val usd: Double? = null,
    ) {
        val total: Long get() = promptTokens + outputTokens + thoughtTokens
    }

    /**
     * A window's tokens by what they paid for — the first request's [frames], [sound], [text] prompt, [output] and
     * [thinking], then every token of its repairs (each with the video). [measured] = the prompt split as Gemini reported it
     * (`promptTokensDetails`); otherwise frames and sound are computed from the window's seconds and the config rates.
     * A measured split is never mixed with computed rates: when Gemini itemizes no `AUDIO`, [frames] holds its
     * `VIDEO` count as reported (whether that includes sound is not known), sound is 0 and [soundNotItemized] says so (the watch levers report had taken a computed sound out of the text prompt).
     */
    data class Split(val frames: Long = 0, val sound: Long = 0, val text: Long = 0, val output: Long = 0, val thinking: Long = 0,
        val videoRepair: Long = 0, val measured: Boolean = false,
        val soundNotItemized: Boolean = false) {
        val total: Long get() = frames + sound + text + output + thinking + videoRepair
        operator fun plus(o: Split) = Split(frames + o.frames, sound + o.sound, text + o.text, output + o.output, thinking + o.thinking,
            videoRepair + o.videoRepair, measured && o.measured, soundNotItemized || o.soundNotItemized)
    }

    fun split(calls: List<BeatLedgerPass.Call>, seconds: Double, fps: Double, frameTokens: Int, soundPerSecond: Int): Split {
        val first = calls.firstOrNull { !it.repair }?.usage
        val prompt = (first?.promptTokens ?: 0).toLong()
        val m = first?.promptByModality
        val frames = (if (m != null) m["VIDEO"]?.toLong() ?: 0 else (seconds * fps * frameTokens).roundToLong()).coerceIn(0, prompt)
        val sound = (if (m != null) m["AUDIO"]?.toLong() ?: 0 else (seconds * soundPerSecond).roundToLong()).coerceIn(0, prompt - frames)
        return Split(frames, sound, prompt - frames - sound, (first?.outputTokens ?: 0).toLong(), (first?.thoughtTokens ?: 0).toLong(),
            calls.filter { it.repair }.sumOf { tokens(it.usage) }, m != null, m != null && "AUDIO" !in m && frames > 0)
    }

    /** One window's [o]utcome as a report row, [ms] its time, priced by each request's model. */
    fun window(w: BeatWindow, o: BeatLedgerPass.Outcome, ms: Long, fps: Double, frameTokens: Int, soundPerSecond: Int, prices: Prices): WindowRun {
        val u = o.usage
        val usd = o.calls.map { prices.usd(it.usage) }.let { p -> if (p.any { it == null }) null else p.sumOf { it ?: 0.0 } }
        return WindowRun(w.index, w.startMs, w.endMs, o.beats.size, o.unresolved.size, o.requests, (u?.promptTokens ?: 0).toLong(),
            (u?.outputTokens ?: 0).toLong(), (u?.thoughtTokens ?: 0).toLong(), u?.model.orEmpty(), ms, o.shifted,
            split(o.calls, (w.endMs - w.startMs) / 1000.0, fps, frameTokens, soundPerSecond), o.fixed.size,
            o.calls.count { it.repair },
            o.calls.firstOrNull()?.usage?.thinking.orEmpty(), usd)
    }

    fun tokens(u: Usage?): Long = (u?.promptTokens ?: 0).toLong() + (u?.outputTokens ?: 0) + (u?.thoughtTokens ?: 0)

    /** Paid-tier USD per 1M tokens of a model (output includes thinking). */
    @Serializable
    data class Rate(val input: Double, val output: Double)

    /** `config/models.json` `prices`: the published rates by model, [asOf] a date, from [source]. */
    @Serializable
    data class Prices(val asOf: String = "", val source: String = "", val usdPerMillion: Map<String, Rate> = emptyMap()) {
        /** One request's price; null when its model has no rate. */
        fun usd(u: Usage?): Double? {
            if (u == null) return 0.0
            val r = usdPerMillion[u.model] ?: return null
            return ((u.promptTokens ?: 0) * r.input + ((u.outputTokens ?: 0) + (u.thoughtTokens ?: 0)) * r.output) / 1_000_000
        }

        companion object {
            private val json = Json { ignoreUnknownKeys = true }
            fun parse(modelsJson: String): Prices = Json.parseToJsonElement(modelsJson).jsonObject["prices"]?.let { json.decodeFromJsonElement(serializer(), it) } ?: Prices()
        }
    }

    /**
     * The ledger next to the subtitles alone: [covered] of [cues] cues have their middle in a DIALOGUE / MIXED beat (±1 s);
     * [wordRecall] = the share of the subtitles' words found in the beats' dialogue; [visual] VISUAL beats are what
     * subtitles cannot give at all.
     */
    data class SubtitleScore(val cues: Int, val covered: Int, val wordRecall: Double, val visual: Int, val beats: Int)

    fun score(ledger: List<Beat>, cues: List<SrtCue>): SubtitleScore {
        val talk = ledger.filter { it.type != BeatType.VISUAL }
        val covered = cues.count { c -> val mid = (c.startMs + c.endMs) / 2; talk.any { mid in it.startMs - 1_000..it.endMs + 1_000 } }
        val said = ledger.flatMap { words(it.dialogue) }.toSet()
        val subtitleWords = cues.flatMap { words(it.text) }
        val recall = if (subtitleWords.isEmpty()) 0.0 else subtitleWords.count { it in said }.toDouble() / subtitleWords.size
        return SubtitleScore(cues.size, covered, recall, ledger.count { it.type == BeatType.VISUAL }, ledger.size)
    }

    fun words(text: String): List<String> = text.lowercase().split(Regex("[^\\p{L}\\p{N}']+")).filter { it.length > 1 }

    /** [tokens] for a film [durationMs] long, scaled to 10 minutes. */
    fun per10Min(tokens: Long, durationMs: Long): Long = if (durationMs <= 0) 0 else tokens * 600_000 / durationMs

    /** One arm of a run: its fps, proxy and upload, windows, estimate before it, ledger and subtitle score. */
    class Arm(
        val name: String, val fps: Double, val proxyBytes: Long, val proxyEstimate: Long, val proxyMs: Long, val uploadMs: Long, val chunks: Int,
        val windows: List<WindowRun>, val estimate: CostEstimate, val subtitles: SubtitleScore?, val ledger: List<Beat>,
    ) {
        val label: String get() = "Arm $name, ${num(fps)} fps"
        val coveredMs: Long get() = (windows.maxOfOrNull { it.endMs } ?: 0L) - (windows.minOfOrNull { it.startMs } ?: 0L)
        val total: Long get() = windows.sumOf { it.total }
        val split: Split get() = windows.fold(Split(measured = windows.isNotEmpty())) { a, w -> a + w.split }
        val usd: Double? get() = if (windows.any { it.usd == null }) null else windows.sumOf { it.usd ?: 0.0 }
    }

    /** [baseline] = the watch bench ledger (`docs/perf/watch-bench/ledger.json`) for F / F4; null = not compared. */
    class Run(val date: String, val film: String, val durationMs: Long, val arms: List<Arm>, val notes: List<String>, val round: String = "",
        val setup: String = "", val baseline: List<Beat>? = null)

    /**
     * The watch gate (criteria in `docs/perf/watch-bench.md`, set before the run): one arm against the watch levers
     * coverage bars and the watch token gate — every token per 10 min ≤ [GATE_PER_10_MIN], cue coverage ≥ 70 %, word
     * coverage ≥ 83 %, VISUAL beats ≥ 28 (the watch levers' bar on this film), gaps ≤ 1 per 10 min. Null when the arm has no
     * subtitle score.
     */
    fun gWatch(a: Arm): List<Pair<String, Boolean>>? {
        val s = a.subtitles ?: return null
        val per10 = per10Min(a.total, a.coveredMs)
        val gaps = a.windows.sumOf { it.leftOut } * 600_000.0 / a.coveredMs.coerceAtLeast(1)
        return listOf(
            "Tokens per 10 min ≤ ${n(GATE_PER_10_MIN)}: ${n(per10)}" to (per10 <= GATE_PER_10_MIN),
            "Cue coverage ≥ 70 %: ${pct(s.covered, s.cues)}" to (s.cues > 0 && s.covered * 100 >= 70 * s.cues),
            "Word coverage ≥ 83 %: ${"%.0f".format(s.wordRecall * 100)} %" to (s.wordRecall >= 0.83),
            "VISUAL beats ≥ 28: ${s.visual}" to (s.visual >= 28),
            "Gaps ≤ 1 per 10 min: ${"%.1f".format(gaps)}" to (gaps <= 1.0),
        )
    }

    fun markdown(run: Run): String = buildString {
        val models = run.arms.flatMap { a -> a.windows.map { it.model } }.filter { it.isNotEmpty() }.distinct()
        appendLine("# Watch bench${if (run.round.isEmpty()) "" else " (${run.round})"} — ${run.date}").appendLine()
        appendLine("Film: ${run.film}, ${clock(run.durationMs)}. Models: ${models.joinToString().ifEmpty { "none" }}; prompt `docs/prompts/watch-ledger.md` v1; " +
            "media resolution LOW; ${run.arms.joinToString { "${if (run.arms.size > 1) "Arm ${it.name} " else ""}proxy ${num(it.fps)} fps" }}." +
            if (run.setup.isEmpty()) "" else " ${run.setup}.").appendLine()
        appendLine("## Gates").appendLine()
        appendLine("| Gate | Target | Measured | Result |")
        appendLine("|---|---|---|---|")
        run.arms.forEach { a ->
            val per10 = per10Min(a.total, a.coveredMs)
            val holds = a.total in a.estimate.lowTokens..a.estimate.highTokens
            appendLine("| Tokens per 10-min part (prompt + output + thinking), ${a.label} | ≤ ${n(GATE_PER_10_MIN)} | ${n(per10)} " +
                "(prompt only ${n(per10Min(a.windows.sumOf { it.promptTokens }, a.coveredMs))}) | ${if (per10 <= GATE_PER_10_MIN) "PASS" else "FAIL"} |")
            appendLine("| The estimate range holds, ${a.label} | ${n(a.estimate.lowTokens)}–${n(a.estimate.highTokens)} | ${n(a.total)} | ${if (holds) "PASS" else "FAIL"} |")
        }
        appendLine("| Phone upload | — | PHONE_PENDING | non-blocking |").appendLine()
        appendLine("## Arms").appendLine()
        appendLine("| | ${run.arms.joinToString(" | ") { it.label }} |")
        appendLine("|---|${run.arms.joinToString("") { "---|" }}")
        fun row(name: String, cell: (Arm) -> String) = appendLine("| $name | ${run.arms.joinToString(" | ") { cell(it) }} |")
        fun per10(a: Arm, v: (Split) -> Long) = n(per10Min(v(a.split), a.coveredMs))
        row("Tokens per 10 min") { n(per10Min(it.total, it.coveredMs)) }
        val video = run.arms.any { it.split.soundNotItemized }
        row(if (video) "– VIDEO tokens (as Gemini reports them)" else "– frames") { a -> per10(a) { s -> s.frames } }
        row("– sound") { a -> if (a.split.soundNotItemized) "not itemized separately" else per10(a) { s -> s.sound } }
        row("– text prompt") { per10(it) { s -> s.text } }
        row("– repairs (with the video)") { per10(it) { s -> s.videoRepair } }
        row("– output") { per10(it) { s -> s.output } }
        row("– thinking") { per10(it) { s -> s.thinking } }
        row("Prompt split") { if (it.split.measured) "measured" else "computed" }
        row("USD per 10 min (paid tier)") { a -> a.usd?.let { usd(it * 600_000 / a.coveredMs.coerceAtLeast(1)) } ?: "–" }
        row("USD per 2-hour film") { a -> a.usd?.let { usd(it * 7_200_000 / a.coveredMs.coerceAtLeast(1)) } ?: "–" }
        row("Requests") { "${it.windows.sumOf { w -> w.requests }}" }
        row("Beats fixed in code · repairs sent") { a -> "${a.windows.sumOf { it.codeFixes }} · ${a.windows.sumOf { it.videoRepairs }}" }
        row("Gaps (beats left out)") { a -> a.windows.sumOf { it.leftOut }.let { "$it (${"%.1f".format(it * 600_000.0 / a.coveredMs.coerceAtLeast(1))} per 10 min)" } }
        row("Beats") { "${it.ledger.size}" }
        row("VISUAL beats") { "${it.ledger.count { b -> b.type == BeatType.VISUAL }}" }
        row("Cue coverage") { a -> a.subtitles?.let { pct(it.covered, it.cues) } ?: "–" }
        row("Word coverage") { a -> a.subtitles?.let { "${"%.0f".format(it.wordRecall * 100)} %" } ?: "–" }
        row("Time of the requests") { "${it.windows.sumOf { w -> w.ms } / 1000} s" }
        row("Thinking asked") { a -> a.windows.map { "${it.model.ifEmpty { "–" }}: ${it.thinking.ifEmpty { "–" }}" }.distinct().joinToString("; ") }
        appendLine()
        run.arms.mapNotNull { a -> gWatch(a)?.let { a to it } }.takeIf { it.isNotEmpty() }?.let { rows ->
            appendLine("## Watch gate").appendLine()
            appendLine("| Criterion | ${rows.joinToString(" | ") { it.first.label }} |")
            appendLine("|---|${rows.joinToString("") { "---|" }}")
            rows.first().second.indices.forEach { i ->
                appendLine("| ${rows.first().second[i].first.substringBefore(':')} | ${rows.joinToString(" | ") { (_, r) -> "${r[i].first.substringAfter(": ")} ${if (r[i].second) "PASS" else "FAIL"}" }} |")
            }
            appendLine("| **All** | ${rows.joinToString(" | ") { (_, r) -> if (r.all { it.second }) "**PASS**" else "**FAIL**" }} |").appendLine()
        }
        if (models.size > 1) {
            appendLine("## By model (the model that answered each window)").appendLine()
            appendLine("| Arm | Model | Windows | Tokens per 10 min watched | Beats per window | Left out |")
            appendLine("|---|---|---|---|---|---|")
            run.arms.forEach { a ->
                a.windows.groupBy { it.model }.forEach { (m, ws) ->
                    appendLine("| ${a.name} | ${m.ifEmpty { "–" }} | ${ws.size} | ${n(per10Min(ws.sumOf { it.total }, ws.sumOf { it.endMs - it.startMs }))} | " +
                        "${"%.1f".format(ws.sumOf { it.beats }.toDouble() / ws.size)} | ${ws.sumOf { it.leftOut }} |")
                }
            }
            appendLine()
        }
        append(WatchAgreement.markdown(run.baseline, run.arms.firstOrNull { it.name == "A" }?.ledger, run.arms.firstOrNull { it.name == "B" }?.ledger))
        run.arms.forEach { a -> arm(a) }
        if (run.notes.isNotEmpty()) {
            appendLine("## Notes").appendLine()
            run.notes.forEach { appendLine("- $it") }
        }
    }

    private fun StringBuilder.arm(a: Arm) {
        appendLine("## ${a.label}").appendLine()
        appendLine("Proxy ${mb(a.proxyBytes)} (estimate ${mb(a.proxyEstimate)}), made in ${a.proxyMs / 1000} s, uploaded in ${a.uploadMs / 1000} s in ${a.chunks} chunk(s). " +
            "Estimate before the run: ${n(a.estimate.lowTokens)}–${n(a.estimate.highTokens)} tokens, ${a.estimate.requests} requests (repairs not included); " +
            "watched ${clock(a.windows.sumOf { it.endMs - it.startMs })} (overlap included).").appendLine()
        appendLine("| # | Part | Beats | Left out | Requests | Fixed in code | Repairs | Prompt | Output | Thinking | Model | Asked | Seconds |")
        appendLine("|---|---|---|---|---|---|---|---|---|---|---|---|---|")
        a.windows.forEach { w ->
            appendLine("| ${w.index + 1} | ${clock(w.startMs)}–${clock(w.endMs)}${if (w.shifted) " (moved)" else ""} | ${w.beats} | ${w.leftOut} | ${w.requests} | " +
                "${w.codeFixes} | ${w.videoRepairs} | ${n(w.promptTokens)} | ${n(w.outputTokens)} | ${n(w.thoughtTokens)} | ${w.model.ifEmpty { "–" }} | " +
                "${w.thinking.ifEmpty { "–" }} | ${w.ms / 1000} |")
        }
        appendLine()
        a.subtitles?.let { s ->
            appendLine("Ledger vs subtitles only: ${s.covered} of ${s.cues} cues have their middle in a DIALOGUE / MIXED beat (${pct(s.covered, s.cues)}); " +
                "${"%.0f".format(s.wordRecall * 100)} % of the subtitle words are in the ledger's dialogue; ${s.visual} of ${s.beats} beats are VISUAL (subtitles alone cannot give them).").appendLine()
        }
        appendLine("| Id | Time | Type | Imp. | Seen (Burmese) | Said |")
        appendLine("|---|---|---|---|---|---|")
        a.ledger.forEach { b -> appendLine("| ${b.id} | ${clock(b.startMs)}–${clock(b.endMs)} | ${b.type} | ${b.importance} | ${cell(b.visualMy)} | ${cell(b.dialogue)} |") }
        appendLine()
    }

    private fun cell(s: String) = s.replace('|', '/').replace('\n', ' ').take(160)
    private fun n(v: Long) = "%,d".format(v).replace(',', ' ')
    private fun mb(b: Long) = "%.1f MB".format(b / 1_000_000.0)
    private fun pct(a: Int, b: Int) = if (b == 0) "–" else "${a * 100 / b} %"
    private fun usd(v: Double) = "$" + "%.4f".format(v)
    private fun num(v: Double) = if (v % 1.0 == 0.0) v.toLong().toString() else v.toString()
    fun clock(ms: Long): String = "${ms / 60_000}:${(ms / 1000 % 60).toString().padStart(2, '0')}"
}
