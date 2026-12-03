package io.github.alalkipgen.autoflow.ai.bench

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.JsonSchema
import io.github.alalkipgen.autoflow.ai.ReadClip
import io.github.alalkipgen.autoflow.ai.SceneSpan
import io.github.alalkipgen.autoflow.ai.TextProvider
import io.github.alalkipgen.autoflow.ai.TranscribeProvider
import io.github.alalkipgen.autoflow.ai.Transcript
import io.github.alalkipgen.autoflow.ai.TranscriptSegment
import io.github.alalkipgen.autoflow.ai.Usage
import io.github.alalkipgen.autoflow.core.recap.RecapScene
import kotlinx.serialization.json.JsonElement

/**
 * F2 cost bench (Phase 15, `docs/perf/cost-bench.md`): what each flow spends on a 10-min reference — AI requests,
 * tokens and wall time per step, with the app's own providers, prompts, chunking and batching. [CostMeter] counts
 * every answer the steps' providers give ([MeteredText], [MeteredTranscribe]) and refuses a request that could pass
 * the run's token cap; Edge voice requests are counted as free. Pure, so [CostBenchTest] checks it without a key.
 */
object CostBench {
    /** The flows of spec §3.6 that spend AI on a 10-min source, and the steps each one runs (in order). */
    enum class Flow(val label: String, val steps: List<String>) {
        SUBTITLES("Subtitles", listOf(TRANSCRIBE, TRANSLATE_SUBTITLES)),
        DUBBING("Dubbing", listOf(TRANSCRIBE, TRANSLATE_DUB, EDGE_DUB, READ_BACK)),
        RECAP("Recap", listOf(FIND_SCENES, TRANSCRIBE_SCENES, WRITE_SCRIPT, EDGE_RECAP)),
    }

    const val TRANSCRIBE = "Transcribe (whole video)"
    const val TRANSLATE_SUBTITLES = "Translate — Subtitles rules"
    const val TRANSLATE_DUB = "Translate — Dubbing rules"
    const val EDGE_DUB = "Edge voice, every Dubbing line"
    const val READ_BACK = "Read back all"
    const val FIND_SCENES = "Find scenes (ffmpeg)"
    const val TRANSCRIBE_SCENES = "Transcribe picked scenes"
    const val WRITE_SCRIPT = "Write script"
    const val EDGE_RECAP = "Edge voice, the script"

    /** Recap's picks on the reference: every other scene from the first, the nearest the app's 5-min default target gets without a person. */
    fun picks(scenes: List<RecapScene>): List<RecapScene> = scenes.mapIndexed { i, s -> s.copy(picked = i % 2 == 0) }.filter { it.picked }

    /** One flow's total: its steps added up (a step the run did not reach adds nothing). */
    fun total(flow: Flow, steps: Map<String, StepUse>): StepUse =
        flow.steps.mapNotNull { steps[it] }.fold(StepUse(flow.label)) { a, b -> a + b }.copy(name = flow.label)

    const val HEADER = "| Step | AI requests | Failed | Tokens | Prompt (audio) | Output | Thinking | Cached | Edge requests (free) | Time | USD (paid tier) |\n" +
        "|---|---|---|---|---|---|---|---|---|---|---|"

    fun row(s: StepUse, bold: Boolean = false): String {
        val name = if (bold) "**${s.name}**" else s.name
        val usd = s.usd?.let { "%.4f".format(it) } ?: "—"
        return "| $name | ${s.requests} | ${s.failed} | ${s.tokens} | ${s.prompt} (${s.audio}) | ${s.output} | ${s.thinking} | ${s.cached} | ${s.free} | ${seconds(s.ms)} | $usd |"
    }

    /** The run's report: every step, then each flow's total (spec §4 "flow တိုင်း token / request / time"). */
    fun report(date: String, film: String, durationMs: Long, use: Map<String, StepUse>, cap: Long, notes: List<String>): String = buildString {
        append("# Cost bench — ").append(date).append("\n\n")
        append("F2 (Phase 15). ").append(film).append(" (Tears of Steel, Blender Foundation, CC BY 3.0), the first ").append(durationMs / 1000)
        append(" s, through each flow with the app's providers, prompts, chunks and batches. Tokens = prompt + output + thinking (")
        append(use.values.sumOf { it.tokens }).append(" in all, cap ").append(cap).append("); cached = the part of the prompt read from Gemini's cache.\n\n")
        append("## Steps\n\n").append(HEADER).append('\n')
        use.values.forEach { append(row(it)).append('\n') }
        append("\n## Flows (per 10 min of source)\n\n").append(HEADER.replaceFirst("| Step |", "| Flow |")).append('\n')
        Flow.entries.forEach { f -> append(row(total(f, use), bold = true)).append('\n') }
        append("\nSteps a flow runs: ").append(Flow.entries.joinToString("; ") { f -> "${f.label} = " + f.steps.joinToString(" + ") }).append(".\n")
        append("Voice & Audio (Edge voices) and Music Video spend no AI request here: Edge is free, Music Video's lyric timing is the lyric-timing bench.\n\n")
        append("Models that answered: ").append(use.values.fold(StepUse("")) { a, b -> a + b }.models).append(".\n\n")
        append("## Notes\n\n"); notes.forEach { append("- ").append(it).append('\n') }
    }

    fun seconds(ms: Long): String = if (ms < 60_000) "${(ms + 500) / 1000} s" else "${ms / 60_000} min ${(ms % 60_000 + 500) / 1000} s"
}

/** What one step (or flow) used. [usd] is null when a model had no price. */
data class StepUse(
    val name: String,
    val requests: Int = 0,
    val failed: Int = 0,
    val prompt: Long = 0,
    val output: Long = 0,
    val thinking: Long = 0,
    val cached: Long = 0,
    val audio: Long = 0,
    val free: Int = 0,
    val ms: Long = 0,
    val usd: Double? = 0.0,
    val models: Map<String, Int> = emptyMap(),
) {
    val tokens: Long get() = prompt + output + thinking

    operator fun plus(o: StepUse) = StepUse(name, requests + o.requests, failed + o.failed, prompt + o.prompt, output + o.output,
        thinking + o.thinking, cached + o.cached, audio + o.audio, free + o.free, ms + o.ms,
        if (usd == null || o.usd == null) null else usd + o.usd, (models.keys + o.models.keys).associateWith { (models[it] ?: 0) + (o.models[it] ?: 0) })
}

/**
 * Counts per step ([step] is the one running). A request is refused (`Failed("cap")`, nothing sent) when the tokens
 * so far plus 1.5 × the most one request took (first: [firstGuess]) could pass [cap].
 */
class CostMeter(
    private val cap: Long,
    private val price: (Usage) -> Double? = { null },
    private val pace: suspend () -> Unit = {},
    private val firstGuess: Long = 30_000,
) {
    private val steps = linkedMapOf<String, StepUse>()
    var step: String = ""
    var spent = 0L; private set
    private var most = 0L
    val stopped = mutableListOf<String>()

    val use: Map<String, StepUse> get() = steps.toMap()

    private fun add(d: StepUse) { steps[step] = (steps[step] ?: StepUse(step)) + d }

    fun allows(): Boolean = (spent + (if (most == 0L) firstGuess else most * 3 / 2) <= cap).also { if (!it) stopped += step }

    fun answer(r: AiResult<*>) {
        val u = (r as? AiResult.Ok)?.usage
        if (u == null) { add(StepUse(step, requests = if (r is AiResult.Ok) 1 else 0, failed = if (r is AiResult.Ok) 0 else 1)); return }
        val d = StepUse(step, requests = 1, prompt = (u.promptTokens ?: 0).toLong(), output = (u.outputTokens ?: 0).toLong(),
            thinking = (u.thoughtTokens ?: 0).toLong(), cached = (u.cachedTokens ?: 0).toLong(), audio = (u.promptByModality?.get("AUDIO") ?: 0).toLong(),
            usd = price(u), models = mapOf(u.model to 1))
        spent += d.tokens
        most = maxOf(most, d.tokens)
        add(d)
    }

    fun free(n: Int = 1) = add(StepUse(step, free = n))

    /** Runs [block] as step [name]; its wall time is added to the step. */
    suspend fun <T> timed(name: String, block: suspend () -> T): T {
        step = name
        val t0 = System.nanoTime()
        try { return block() } finally { add(StepUse(name, ms = (System.nanoTime() - t0) / 1_000_000)) }
    }

    suspend fun <T> send(call: suspend () -> AiResult<T>): AiResult<T> =
        if (!allows()) AiResult.Failed("cap", "the token cap ($cap) could be passed") else { pace(); call().also { answer(it) } }
}

class MeteredText(private val inner: TextProvider, private val meter: CostMeter) : TextProvider {
    override suspend fun json(prompt: String, schema: JsonSchema, system: String?): AiResult<JsonElement> = meter.send { inner.json(prompt, schema, system) }
}

class MeteredTranscribe(private val inner: TranscribeProvider, private val meter: CostMeter) : TranscribeProvider {
    override suspend fun transcribe(audio: ByteArray, lang: String, mime: String, lines: List<String>): AiResult<Transcript> =
        meter.send { inner.transcribe(audio, lang, mime, lines) }
    override suspend fun transcribeScenes(audio: ByteArray, mime: String, scenes: List<SceneSpan>, lang: String?): AiResult<List<List<TranscriptSegment>>> =
        meter.send { inner.transcribeScenes(audio, mime, scenes, lang) }
    override suspend fun readClips(clips: List<ReadClip>, lang: String, note: String?): AiResult<JsonElement> = meter.send { inner.readClips(clips, lang, note) }
}
