package io.github.alalkipgen.autoflow.ai.bench

import io.github.alalkipgen.autoflow.ai.usage.CostEstimate
import io.github.alalkipgen.autoflow.core.recap.SrtCue
import io.github.alalkipgen.autoflow.core.watch.Beat
import io.github.alalkipgen.autoflow.core.watch.BeatType

/** The watch bench's scoring and report (P13-0, next-level §9), apart from the live run so it is tested offline. */
object WatchBench {
    /** The §9 gate: tokens per 10 minutes of film at 1 fps, LOW resolution. */
    const val GATE_PER_10_MIN = 60_000L

    /** One window's request(s): its beats, beats left out, requests, the tokens Gemini reported, the model, seconds. */
    data class WindowRun(
        val index: Int, val startMs: Long, val endMs: Long, val beats: Int, val leftOut: Int, val requests: Int,
        val promptTokens: Long, val outputTokens: Long, val thoughtTokens: Long, val model: String, val ms: Long, val shifted: Boolean,
    ) {
        val total: Long get() = promptTokens + outputTokens + thoughtTokens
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

    class Run(
        val date: String, val film: String, val durationMs: Long, val proxyBytes: Long, val proxyEstimate: Long, val proxyMs: Long,
        val uploadMs: Long, val chunks: Int, val windows: List<WindowRun>, val estimate: CostEstimate, val subtitles: SubtitleScore?,
        val ledger: List<Beat>, val notes: List<String>,
    )

    fun markdown(run: Run): String = buildString {
        val prompt = run.windows.sumOf { it.promptTokens }
        val output = run.windows.sumOf { it.outputTokens }
        val thought = run.windows.sumOf { it.thoughtTokens }
        val total = prompt + output + thought
        val watchedMs = run.windows.sumOf { it.endMs - it.startMs }.coerceAtLeast(1)
        val coveredMs = (run.windows.maxOfOrNull { it.endMs } ?: 0L) - (run.windows.minOfOrNull { it.startMs } ?: 0L)
        val per10 = per10Min(total, coveredMs)
        val holds = total in run.estimate.lowTokens..run.estimate.highTokens
        appendLine("# Watch bench (P13-0) — ${run.date}").appendLine()
        appendLine("Film: ${run.film}, ${clock(run.durationMs)}. Models: ${run.windows.map { it.model }.filter { it.isNotEmpty() }.distinct().joinToString().ifEmpty { "none" }}; " +
            "prompt `docs/prompts/watch-ledger.md` v1; media resolution LOW; proxy 1 fps.").appendLine()
        appendLine("## Gates").appendLine()
        appendLine("| Gate | Target | Measured | Result |")
        appendLine("|---|---|---|---|")
        appendLine("| Tokens per 10-min part (prompt + output + thinking) | ≤ ${n(GATE_PER_10_MIN)} | ${n(per10)} (prompt only ${n(per10Min(prompt, coveredMs))}) | ${if (per10 <= GATE_PER_10_MIN) "PASS" else "FAIL"} |")
        appendLine("| The estimate range holds | ${n(run.estimate.lowTokens)}–${n(run.estimate.highTokens)} | ${n(total)} | ${if (holds) "PASS" else "FAIL"} |")
        appendLine("| Phone upload | — | PHONE_PENDING | non-blocking |").appendLine()
        appendLine("## Proxy and upload").appendLine()
        appendLine("| Proxy size | Estimate | Made in | Uploaded in | Chunks |")
        appendLine("|---|---|---|---|---|")
        appendLine("| ${mb(run.proxyBytes)} | ${mb(run.proxyEstimate)} | ${run.proxyMs / 1000} s | ${run.uploadMs / 1000} s | ${run.chunks} |").appendLine()
        appendLine("## Tokens").appendLine()
        appendLine("| Prompt | Output | Thinking | Total | Requests | Watched (overlap included) |")
        appendLine("|---|---|---|---|---|---|")
        appendLine("| ${n(prompt)} | ${n(output)} | ${n(thought)} | ${n(total)} | ${run.windows.sumOf { it.requests }} | ${clock(watchedMs)} |").appendLine()
        appendLine("Estimate before the run: ${n(run.estimate.lowTokens)}–${n(run.estimate.highTokens)} tokens, ${run.estimate.requests} requests (repairs not included).").appendLine()
        appendLine("## Windows").appendLine()
        appendLine("| # | Part | Beats | Left out | Requests | Prompt | Output | Thinking | Model | Seconds |")
        appendLine("|---|---|---|---|---|---|---|---|---|---|")
        run.windows.forEach { w ->
            appendLine("| ${w.index + 1} | ${clock(w.startMs)}–${clock(w.endMs)}${if (w.shifted) " (moved)" else ""} | ${w.beats} | ${w.leftOut} | ${w.requests} | " +
                "${n(w.promptTokens)} | ${n(w.outputTokens)} | ${n(w.thoughtTokens)} | ${w.model.ifEmpty { "–" }} | ${w.ms / 1000} |")
        }
        appendLine()
        run.subtitles?.let { s ->
            appendLine("## Ledger vs subtitles only").appendLine()
            appendLine("- Subtitle cues: ${s.cues}; with their middle in a DIALOGUE / MIXED beat: ${s.covered} (${pct(s.covered, s.cues)}).")
            appendLine("- Subtitle words found in the ledger's dialogue: ${"%.0f".format(s.wordRecall * 100)} %.")
            appendLine("- VISUAL beats (subtitles alone cannot give them): ${s.visual} of ${s.beats}.").appendLine()
        }
        appendLine("## Ledger").appendLine()
        appendLine("| Id | Time | Type | Imp. | Seen (Burmese) | Said |")
        appendLine("|---|---|---|---|---|---|")
        run.ledger.forEach { b ->
            appendLine("| ${b.id} | ${clock(b.startMs)}–${clock(b.endMs)} | ${b.type} | ${b.importance} | ${cell(b.visualMy)} | ${cell(b.dialogue)} |")
        }
        if (run.notes.isNotEmpty()) {
            appendLine().appendLine("## Notes").appendLine()
            run.notes.forEach { appendLine("- $it") }
        }
    }

    private fun cell(s: String) = s.replace('|', '/').replace('\n', ' ').take(160)
    private fun n(v: Long) = "%,d".format(v).replace(',', ' ')
    private fun mb(b: Long) = "%.1f MB".format(b / 1_000_000.0)
    private fun pct(a: Int, b: Int) = if (b == 0) "–" else "${a * 100 / b} %"
    fun clock(ms: Long): String = "${ms / 60_000}:${(ms / 1000 % 60).toString().padStart(2, '0')}"
}
