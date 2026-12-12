package io.github.alalkipgen.autoflow.ai.bench

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.SceneSpan
import io.github.alalkipgen.autoflow.ai.chatbox.ChatCompletionsWire
import io.github.alalkipgen.autoflow.ai.config.ModelConfig
import io.github.alalkipgen.autoflow.ai.config.WatchThinking
import io.github.alalkipgen.autoflow.ai.gemini.GeminiTranscribeProvider
import io.github.alalkipgen.autoflow.core.ondevice.AsrScore
import io.github.alalkipgen.autoflow.core.recap.RpmPacer
import io.github.alalkipgen.autoflow.media.audio.SceneAudio
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertTrue
import org.junit.FixMethodOrder
import org.junit.runners.MethodSorters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.longOrNull

/**
 * The on-device speech gate, the Gemini half and the verdict (`docs/perf/on-device-asr.md`, criteria fixed before the run).
 * The same FLEURS clips (AUTOFLOW_ASR_CLIPS) go to Gemini as the app sends a Subtitles chunk — one Transcribe request a
 * language, the clips joined with 1 s of silence as scenes, the language given, the first `text.candidates` model
 * (Chatbox AI's Gemini only past its usage limit) — then both engines are scored by [AsrScore] and judged per language,
 * with the on-device timing, speed and 60-min passes from `platform/build/asr-bench/on-device.json`
 * (AUTOFLOW_ASR_ON_DEVICE). Gemini's line starts are measured against the same speech starts, for comparison only.
 * Skipped unless `-PliveAi=true` and GEMINI_API_KEY. ≈ 4 requests, ≈ 60 000 tokens. Output: `ai/build/asr-bench/`.
 */
@FixMethodOrder(MethodSorters.NAME_ASCENDING) // asrBench empties build/asr-bench first, then thinkingAb adds its report
class AsrBenchLiveTest {
    @Test
    fun asrBench() {
        val key = System.getenv("GEMINI_API_KEY")
        if (System.getProperty("autoflow.liveAi") != "true" || key.isNullOrBlank()) {
            println("AsrBenchLiveTest skipped (run with -PliveAi=true and GEMINI_API_KEY)")
            return
        }
        val clips = File(System.getenv("AUTOFLOW_ASR_CLIPS") ?: error("Set AUTOFLOW_ASR_CLIPS"))
        val onDevice = Json.parseToJsonElement(File(System.getenv("AUTOFLOW_ASR_ON_DEVICE") ?: "../platform/build/asr-bench/on-device.json").readText()).jsonObject
        val modelsJson = File("../config/models.json").readText()
        val config = assertIs<AiResult.Ok<ModelConfig>>(ModelConfig.parse(modelsJson)).value
        val prices = WatchBench.Prices.parse(modelsJson)
        val out = File("build/asr-bench").absoluteFile.apply { deleteRecursively(); mkdirs() }
        val cap = System.getenv("AUTOFLOW_BENCH_MAX_TOKENS")?.toLongOrNull()?.coerceAtMost(300_000) ?: 250_000
        val pacer = RpmPacer(System.getenv("AUTOFLOW_BENCH_RPM")?.toIntOrNull() ?: 10)
        val meter = CostMeter(cap, price = { prices.usd(it) }, pace = { pacer.pace() })
        val http = HttpClient(CIO) { engine { requestTimeout = 0 }; install(HttpTimeout) { requestTimeoutMillis = 300_000 } }
        val refs = (Json.parseToJsonElement(File(clips, "refs.json").readText()) as JsonArray).map { it.jsonObject }
        val gemini = GeminiTranscribeProvider(http, { key }, listOf(config.text.candidates.first()))
        val chatbox = System.getenv("CHATBOX_API_KEY")?.trim()?.takeIf { it.isNotEmpty() }?.let { ck ->
            GeminiTranscribeProvider(http, { ck }, config.chatbox.transcribeModels.filter { it.startsWith("gemini") }.take(1),
                wire = ChatCompletionsWire(http, config.chatbox.baseUrl))
        }
        val heard = mutableMapOf<String, String>() // file → Gemini's text
        val heardStarts = mutableMapOf<String, List<Long>>() // file → Gemini's line starts in the clip's own time
        val answered = mutableMapOf<String, String>() // lang → model
        try {
            runBlocking(Dispatchers.IO) {
                for ((lang, group) in refs.groupBy { it.str("lang") }) {
                    meter.step = lang
                    val (audio, scenes) = joined(group.map { File(clips, it.str("file")) }, File(out, "$lang.m4a"))
                    var r = meter.send { gemini.transcribeScenes(audio, SceneAudio.MIME, scenes, lang) }
                    if (r !is AiResult.Ok && chatbox != null) r = meter.send { chatbox.transcribeScenes(audio, SceneAudio.MIME, scenes, lang) }
                    if (r is AiResult.Ok) {
                        answered[lang] = r.usage?.model ?: "?"
                        group.forEachIndexed { i, c ->
                            val lines = r.value.getOrNull(i).orEmpty()
                            heard[c.str("file")] = lines.joinToString(" ") { it.text }
                            heardStarts[c.str("file")] = lines.map { it.startMs - scenes[i].startMs }
                        }
                    } else answered[lang] = "no answer: $r"
                }
            }
        } finally {
            http.close()
        }
        val odClips = (onDevice["clips"] as JsonArray).map { it.jsonObject }.associateBy { it.str("file") }
        val rows = refs.groupBy { it.str("lang") }.map { (lang, group) ->
            fun sum(hyp: (JsonObject) -> String, free: Boolean) = group.fold(AsrScore.Count(0, 0)) { a, c -> a + AsrScore.count(c.str("text"), hyp(c), lang, free) }
            val od = { c: JsonObject -> odClips[c.str("file")]?.str("hyp").orEmpty() }
            val gm = { c: JsonObject -> heard[c.str("file")].orEmpty() }
            val model = answered[lang].orEmpty()
            val odLang = (onDevice["langs"] as JsonObject).getValue(lang).jsonObject
            val timed = group.filter { it["onsetMs"]?.jsonPrimitive?.longOrNull != null }
            val gmHits = timed.count { c -> AsrScore.cueHits(listOf(c.long("onsetMs")), heardStarts[c.str("file")].orEmpty(), 300) == 1 }
            AsrRow(lang, group.size, sum(od, false), sum(od, true), sum(gm, false), sum(gm, true), model, baseline = model.startsWith("gemini") && "lite" !in model,
                timing = odLang.long("timingHits").toInt() to odLang.long("timingClips").toInt(),
                geminiTiming = (gmHits to timed.size).takeIf { group.any { it.str("file") in heardStarts } },
                script = AsrScore.script(group.joinToString(" ") { od(it) }, lang))
        }
        val film = onDevice["film"]?.jsonObject
        val stability = onDevice["stability"]?.jsonObject
        val report = AsrBenchReport.markdown(rows, film?.let { it.long("hits") to it.long("refCues") }, film?.long("wallMs"),
            stability?.let { (it["wallMs"] as JsonArray).size to it.long("passes") }, stability?.get("peakRssKb")?.jsonPrimitive?.content,
            onDevice.str("engine"), meter.use.values.sumOf { it.tokens }, meter.use.values.sumOf { it.requests },
            quietLines = onDevice["quiet"]?.jsonObject?.long("lines"))
        File(out, "report.md").writeText(report)
        File(out, "gemini.json").writeText(Json { prettyPrint = true }.encodeToString(JsonObject.serializer(), JsonObject(
            heard.mapValues { kotlinx.serialization.json.JsonPrimitive(it.value) } + answered.mapKeys { "model:${it.key}" }.mapValues { kotlinx.serialization.json.JsonPrimitive(it.value) } +
                heardStarts.mapKeys { "starts:${it.key}" }.mapValues { kotlinx.serialization.json.JsonPrimitive(it.value.joinToString(",")) },
        )))
        println(report)
        assertTrue(rows.all { it.baseline }, "Gemini did not answer every language with a Flash model: $answered")
    }

    /**
     * Whether Transcribe may ask the first text model to think less (`docs/perf/transcribe-thinking.md`, criteria fixed
     * before the run): each language's clips go to the app's scene transcription three times — with nothing sent (the
     * model's default, today), with `text.thinking` for the model and with `low` — and each answer is scored like the
     * Gemini column of [asrBench] (number-free error rate, line starts within ±300 ms) with its prompt, output and
     * thinking tokens. An arm holds when in every language its rate is at most 1 point above the default's and it
     * times at most 1 clip fewer; the cheapest arm that holds is adopted, none = Transcribe keeps sending nothing.
     * ≈ 12 requests. Output: `ai/build/asr-bench/thinking.md`.
     */
    @Test
    fun thinkingAb() {
        val key = System.getenv("GEMINI_API_KEY")
        if (System.getProperty("autoflow.liveAi") != "true" || key.isNullOrBlank()) {
            println("AsrBenchLiveTest skipped (run with -PliveAi=true and GEMINI_API_KEY)")
            return
        }
        val clips = File(System.getenv("AUTOFLOW_ASR_CLIPS") ?: error("Set AUTOFLOW_ASR_CLIPS"))
        val modelsJson = File("../config/models.json").readText()
        val config = assertIs<AiResult.Ok<ModelConfig>>(ModelConfig.parse(modelsJson)).value
        val prices = WatchBench.Prices.parse(modelsJson)
        val out = File("build/asr-bench").absoluteFile.apply { mkdirs() }
        val cap = System.getenv("AUTOFLOW_BENCH_MAX_TOKENS")?.toLongOrNull()?.coerceAtMost(300_000) ?: 250_000
        val pacer = RpmPacer(System.getenv("AUTOFLOW_BENCH_RPM")?.toIntOrNull() ?: 10)
        val meter = CostMeter(cap, price = { prices.usd(it) }, pace = { pacer.pace() })
        val model = config.text.candidates.first()
        val arms = listOf(WatchThinking.Default, config.text.thinkingByModel(model), WatchThinking.Level("low")).distinct()
        val http = HttpClient(CIO) { engine { requestTimeout = 0 }; install(HttpTimeout) { requestTimeoutMillis = 300_000 } }
        val refs = (Json.parseToJsonElement(File(clips, "refs.json").readText()) as JsonArray).map { it.jsonObject }
        val runs = mutableListOf<ThinkingRun>()
        try {
            runBlocking(Dispatchers.IO) {
                for ((lang, group) in refs.groupBy { it.str("lang") }) {
                    val (audio, scenes) = joined(group.map { File(clips, it.str("file")) }, File(out, "$lang-thinking.m4a"))
                    for (arm in arms) {
                        meter.step = "$lang ${arm.label}"
                        val provider = GeminiTranscribeProvider(http, { key }, listOf(model), thinking = { arm })
                        val r = meter.send { provider.transcribeScenes(audio, SceneAudio.MIME, scenes, lang) }
                        val ok = r as? AiResult.Ok
                        val heard = group.mapIndexed { i, _ -> ok?.value?.getOrNull(i).orEmpty() }
                        val score = group.foldIndexed(AsrScore.Count(0, 0)) { i, a, c -> a + AsrScore.count(c.str("text"), heard[i].joinToString(" ") { it.text }, lang, true) }
                        val timed = group.withIndex().filter { it.value["onsetMs"]?.jsonPrimitive?.longOrNull != null }
                        val hits = timed.count { (i, c) -> AsrScore.cueHits(listOf(c.long("onsetMs")), heard[i].map { it.startMs - scenes[i].startMs }, 300) == 1 }
                        val u = ok?.usage
                        runs += ThinkingRun(lang, arm.label, ok != null, score, hits, timed.size, (u?.promptTokens ?: 0).toLong(), (u?.outputTokens ?: 0).toLong(),
                            (u?.thoughtTokens ?: 0).toLong(), u?.latencyMs ?: 0, u?.let { prices.usd(it) }, if (ok == null) "$r".take(160) else null)
                    }
                }
            }
        } finally {
            http.close()
        }
        val report = ThinkingRun.markdown(model, arms.map { it.label }, runs)
        File(out, "thinking.md").writeText(report)
        println(report)
        assertTrue(runs.all { it.answered }, "every arm must answer every language for the decision: ${runs.filter { !it.answered }}")
    }

    /** One language transcribed with one thinking setting. */
    data class ThinkingRun(val lang: String, val arm: String, val answered: Boolean, val score: AsrScore.Count, val hits: Int, val timed: Int,
        val prompt: Long, val output: Long, val thought: Long, val ms: Long, val usd: Double?, val error: String?) {
        companion object {
            /** The table per language and arm, and the verdict by the rule fixed before the run (see [thinkingAb]). */
            fun markdown(model: String, arms: List<String>, runs: List<ThinkingRun>): String = buildString {
                appendLine("# Transcribe thinking A/B ($model)")
                appendLine()
                appendLine("| Language | Arm | Error rate (number-free) | Starts ±300 ms | Prompt | Output | Thinking | Time | USD |")
                appendLine("|---|---|---|---|---|---|---|---|---|")
                for (r in runs) appendLine("| ${r.lang} | ${r.arm} | ${pct(r.score.rate)} | ${r.hits} / ${r.timed} | ${r.prompt} | ${r.output} | ${r.thought} | ${r.ms / 1000} s | " +
                    "${r.usd?.let { "%.4f".format(it) } ?: "?"} |" + (r.error?.let { " $it" } ?: ""))
                appendLine()
                val base = arms.first()
                val holds = arms.drop(1).filter { arm ->
                    runs.groupBy { it.lang }.values.all { lang ->
                        val d = lang.firstOrNull { it.arm == base }
                        val a = lang.firstOrNull { it.arm == arm }
                        d != null && a != null && d.answered && a.answered && a.score.rate * 100 <= d.score.rate * 100 + 1.0 && a.hits >= d.hits - 1
                    }
                }
                for (arm in arms) {
                    val mine = runs.filter { it.arm == arm }
                    appendLine("- $arm: ${mine.sumOf { it.prompt + it.output + it.thought }} tokens (thinking ${mine.sumOf { it.thought }}), " +
                        "${mine.sumOf { it.ms } / 1000} s" + (if (arm == base) " — the default" else if (arm in holds) " — holds" else " — does not hold"))
                }
                val cheapest = holds.minByOrNull { arm -> runs.filter { it.arm == arm }.sumOf { it.output + it.thought } }
                appendLine()
                appendLine("**Verdict:** " + (cheapest?.let { "adopt `$it` for Transcribe" } ?: "keep sending nothing (no arm holds)"))
            }

            private fun pct(rate: Double) = "%.1f %%".format(rate * 100)
        }
    }

    private fun JsonObject.str(k: String) = getValue(k).jsonPrimitive.content
    private fun JsonObject.long(k: String) = getValue(k).jsonPrimitive.long

    /** The clips one after another with 1 s of silence between, as the app's AAC (m4a), and their spans. */
    private fun joined(files: List<File>, m4a: File): Pair<ByteArray, List<SceneSpan>> {
        val raw = File(m4a.path + ".pcm")
        val scenes = mutableListOf<SceneSpan>()
        var at = 0L
        raw.outputStream().buffered().use { o ->
            files.forEachIndexed { i, f ->
                val pcm = dataChunk(f)
                if (i > 0) { o.write(ByteArray(GAP_MS.toInt() * 32)); at += GAP_MS }
                o.write(pcm)
                val ms = pcm.size / 32L
                scenes += SceneSpan(at, at + ms)
                at += ms
            }
        }
        check(BenchIo.ff("-f", "s16le", "-ar", "16000", "-ac", "1", "-i", raw.path, "-c:a", "aac", "-b:a", "48k", "-f", "mp4", m4a.path)) { "ffmpeg could not encode ${m4a.name}" }
        raw.delete()
        return m4a.readBytes() to scenes
    }

    /** The PCM bytes of a 16-bit mono 16 kHz WAV. */
    private fun dataChunk(f: File): ByteArray {
        val bytes = f.readBytes()
        val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        var p = 12
        while (p + 8 <= bytes.size) {
            val size = b.getInt(p + 4)
            if (String(bytes, p, 4) == "data") return bytes.copyOfRange(p + 8, minOf(bytes.size, p + 8 + size))
            p += 8 + size + (size and 1)
        }
        error("${f.name}: no data chunk")
    }

    private companion object {
        const val GAP_MS = 1_000L
    }
}
