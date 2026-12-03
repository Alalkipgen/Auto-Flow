package io.github.alalkipgen.autoflow.ai.bench

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.ReadClip
import io.github.alalkipgen.autoflow.ai.SceneSpan
import io.github.alalkipgen.autoflow.ai.VoiceRef
import io.github.alalkipgen.autoflow.ai.config.ModelConfig
import io.github.alalkipgen.autoflow.ai.edge.EdgeTtsProvider
import io.github.alalkipgen.autoflow.ai.edge.KtorEdgeSocket
import io.github.alalkipgen.autoflow.ai.gemini.GeminiJsonWire
import io.github.alalkipgen.autoflow.ai.gemini.GeminiTextProvider
import io.github.alalkipgen.autoflow.ai.gemini.GeminiTranscribeProvider
import io.github.alalkipgen.autoflow.ai.readback.ReadBackReader
import io.github.alalkipgen.autoflow.ai.recap.RecapBrief
import io.github.alalkipgen.autoflow.ai.recap.RecapScriptGenerator
import io.github.alalkipgen.autoflow.ai.recap.SceneBrief
import io.github.alalkipgen.autoflow.ai.retry.Attempt
import io.github.alalkipgen.autoflow.ai.retry.JsonWire
import io.github.alalkipgen.autoflow.ai.retry.ModelChain
import io.github.alalkipgen.autoflow.ai.subtitles.SubtitleTranslator
import io.github.alalkipgen.autoflow.ai.subtitles.TranslateBrief
import io.github.alalkipgen.autoflow.core.config.ToolsConfig
import io.github.alalkipgen.autoflow.core.recap.AudioChunk
import io.github.alalkipgen.autoflow.core.recap.ChunkScene
import io.github.alalkipgen.autoflow.ai.recap.RecapPrompts
import io.github.alalkipgen.autoflow.core.recap.RecapStyle
import io.github.alalkipgen.autoflow.core.recap.RpmPacer
import io.github.alalkipgen.autoflow.core.recap.SceneAudioChunks
import io.github.alalkipgen.autoflow.core.recap.Scenes
import io.github.alalkipgen.autoflow.core.recap.Srt
import io.github.alalkipgen.autoflow.core.recap.SrtCue
import io.github.alalkipgen.autoflow.core.recap.Transcript
import io.github.alalkipgen.autoflow.core.recap.TranscriptLine
import io.github.alalkipgen.autoflow.core.recap.TranscriptRange
import io.github.alalkipgen.autoflow.core.subtitles.MediaChunks
import io.github.alalkipgen.autoflow.media.audio.SceneAudio
import io.github.alalkipgen.autoflow.media.scene.SceneDetect
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import java.io.File
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonElement

/**
 * F2 cost bench (`docs/perf/cost-bench.md`): the first 10 minutes of *Tears of Steel* (CC BY 3.0, English) through
 * Subtitles, Dubbing and Recap with the app's providers, prompts, chunks and batches ([CostBench.Flow]); every answer
 * is counted by [CostMeter]. Real requests: skipped unless `-PliveAi=true` and GEMINI_API_KEY; the film is
 * AUTOFLOW_WATCH_FILM (the live workflow downloads it), AUTOFLOW_COST_SECONDS the part (600). Text requests go on
 * through Chatbox AI (CHATBOX_API_KEY) once every Gemini model is at its usage limit (owner, 2026-12-02). No request
 * that could pass AUTOFLOW_BENCH_MAX_TOKENS (250 000, spec cap 300 000) is sent. Output: `ai/build/cost-bench/`, with
 * each transcribe / read-back answer as it came in `raw/` (G-COST: why an answer was not usable).
 */
class CostBenchLiveTest {
    @Test
    fun costBench() {
        val key = System.getenv("GEMINI_API_KEY")
        if (System.getProperty("autoflow.liveAi") != "true" || key.isNullOrBlank()) {
            println("CostBenchLiveTest skipped (run with -PliveAi=true and GEMINI_API_KEY)")
            return
        }
        val film = File(System.getenv("AUTOFLOW_WATCH_FILM") ?: error("Set AUTOFLOW_WATCH_FILM")).absoluteFile
        check(film.isFile) { "No film at $film" }
        val modelsJson = File("../config/models.json").readText()
        val config = assertIs<AiResult.Ok<ModelConfig>>(ModelConfig.parse(modelsJson)).value
        val tools = ToolsConfig.parse(File("../config/tools.json").readText())
        val prices = WatchBench.Prices.parse(modelsJson)
        val out = File("build/cost-bench").absoluteFile.apply { deleteRecursively(); mkdirs() }
        val durationMs = (System.getenv("AUTOFLOW_COST_SECONDS")?.toLongOrNull() ?: 600L) * 1000
        val cap = System.getenv("AUTOFLOW_BENCH_MAX_TOKENS")?.toLongOrNull()?.coerceAtMost(300_000) ?: 250_000
        val pacer = RpmPacer(System.getenv("AUTOFLOW_BENCH_RPM")?.toIntOrNull() ?: 10)
        val meter = CostMeter(cap, price = { prices.usd(it) }, pace = { pacer.pace() })
        val notes = mutableListOf<String>()
        val http = HttpClient(CIO) { engine { requestTimeout = 0 }; install(HttpTimeout) { requestTimeoutMillis = 300_000 } }
        val voice = config.tts.edge.voicesFor("my").first()
        val edge = EdgeTtsProvider(config.tts.edge, KtorEdgeSocket(), BenchIo::mp3ToWav)
        val edgePacer = RpmPacer(config.tts.edge.rpm)
        var fallback: UsageLimitFallback? = null
        try {
            runBlocking(Dispatchers.IO) {
                // The app's text provider (its chain and C-3 thinking), Chatbox only past every Gemini model's limit.
                val gemini = GeminiTextProvider(http, { key }, config.text.candidates, ModelChain(), thinking = config.text.thinkingByModel)
                fallback = UsageLimitFallback(gemini, UsageLimitFallback.chatbox(http, config, System.getenv("CHATBOX_API_KEY"), config.text.candidates.first(), "minimal"))
                val text = MeteredText(fallback!!, meter)
                val hear = MeteredTranscribe(GeminiTranscribeProvider(http, { key }, config.text.candidates, wire = RawAnswers(GeminiJsonWire(http), File(out, "raw"))), meter)

                // Subtitles and Dubbing share the whole-video transcript (VideoTranscriber: chunks of transcribe.chunkMaxMs).
                val lines = meter.timed(CostBench.TRANSCRIBE) {
                    MediaChunks.plan(durationMs, emptyList(), tools.transcribe.chunkMaxMs, tools.transcribe.silenceWindowMs, tools.transcribe.overlapMs).flatMap { c ->
                        val audio = cut(film, AudioChunk(listOf(ChunkScene(c.startMs, c.endMs, 0))), File(out, "k${c.startMs}.m4a"))
                        when (val r = hear.transcribeScenes(audio, SceneAudio.MIME, listOf(SceneSpan(0, c.durationMs)))) {
                            is AiResult.Ok -> r.value.firstOrNull().orEmpty().map { TranscriptLine(c.startMs + it.startMs, c.startMs + it.endMs, it.text) }
                            else -> emptyList<TranscriptLine>().also { notes += "Transcribe ${c.item}: no answer ($r)." }
                        }
                    }.filter { it.text.isNotBlank() }
                }
                File(out, "transcript.srt").writeText(Srt.write(lines.map { SrtCue(it.startMs, it.endMs, it.text) }))
                val subtitles = meter.timed(CostBench.TRANSLATE_SUBTITLES) { translate(SubtitleTranslator(text), lines, tools, speech = false, notes) }
                val dub = meter.timed(CostBench.TRANSLATE_DUB) { translate(SubtitleTranslator(text), lines, tools, speech = true, notes) }
                File(out, "subtitles-my.srt").writeText(Srt.write(lines.indices.mapNotNull { i -> subtitles[i]?.let { SrtCue(lines[i].startMs, lines[i].endMs, it) } }))
                File(out, "dub-my.srt").writeText(Srt.write(lines.indices.mapNotNull { i -> dub[i]?.let { SrtCue(lines[i].startMs, lines[i].endMs, it) } }))

                val takes = meter.timed(CostBench.EDGE_DUB) { speak(edge, edgePacer, voice.id, dub.toSortedMap().values.toList(), meter, notes) }
                meter.timed(CostBench.READ_BACK) {
                    val clips = takes.mapIndexed { i, wav -> ReadClip(i + 1, wav) }
                    when (val r = ReadBackReader(hear, tools.readBack.clipsPerRequest).read(clips)) {
                        is AiResult.Ok -> if (r.value.unresolved.isNotEmpty()) notes += "Read back: ${r.value.unresolved.size} takes not read (${r.value.unresolved.values.first()})."
                        else -> notes += "Read back: no answer ($r)."
                    }
                }

                // Recap: the app's scene cuts, every other scene picked, their sound transcribed, the script written.
                val scenes = meter.timed(CostBench.FIND_SCENES) { Scenes.fromCuts(cuts(film, durationMs), durationMs) }
                val picks = CostBench.picks(scenes)
                notes += "Recap: ${scenes.size} scenes found (threshold ${Scenes.THRESHOLD_NORMAL}), ${picks.size} picked (${picks.sumOf { it.endMs - it.startMs } / 1000} s)."
                val heard = meter.timed(CostBench.TRANSCRIBE_SCENES) {
                    SceneAudioChunks.plan(picks.map { TranscriptRange(it.startMs, it.endMs) }).withIndex().flatMap { (k, chunk) ->
                        val audio = cut(film, chunk, File(out, "scenes-$k.m4a"))
                        when (val r = hear.transcribeScenes(audio, SceneAudio.MIME, chunk.scenes.map { SceneSpan(it.offsetMs, it.endOffsetMs) })) {
                            is AiResult.Ok -> chunk.scenes.zip(r.value).flatMap { (s, segs) -> segs.map { TranscriptLine(s.toMovieMs(it.startMs), s.toMovieMs(it.endMs), it.text) } }
                            else -> emptyList<TranscriptLine>().also { notes += "Transcribe scenes $k: no answer ($r)." }
                        }
                    }
                }
                val transcript = Transcript(source = Transcript.SOURCE_GEMINI_SCENES, lang = Transcript.LANG_UNKNOWN, lines = heard)
                val brief = RecapBrief("Tears of Steel", "", RecapStyle.PLAIN,
                    picks.map { SceneBrief(it.startMs, it.endMs, transcript.textIn(it.startMs, it.endMs, RecapPrompts.DIALOGUE_CHARS)) })
                val script = meter.timed(CostBench.WRITE_SCRIPT) {
                    when (val r = RecapScriptGenerator(text, config.text.recapScript).write(brief)) {
                        is AiResult.Ok -> r.value
                        else -> emptyList<String>().also { notes += "Write script: no answer ($r)." }
                    }
                }
                File(out, "script.txt").writeText(script.joinToString("\n\n"))
                meter.timed(CostBench.EDGE_RECAP) { speak(edge, edgePacer, voice.id, script, meter, notes) }
            }
        } finally {
            http.close()
        }
        if (fallback?.switched == true) notes += "The Gemini key reached its usage limit on every text model: the text requests after it went through Chatbox AI (marked chatbox:)."
        meter.stopped.distinct().forEach { notes += "$it: a request was not sent — it could pass the token cap ($cap)." }
        val md = CostBench.report(LocalDate.now().toString(), film.name, durationMs, meter.use, cap, notes)
        File(out, "cost-bench.md").writeText(md)
        println(md)
        assertTrue(meter.use[CostBench.TRANSCRIBE]?.requests ?: 0 > 0, "nothing transcribed: " + notes.joinToString(" "))
    }

    /** Every line in batches of `translate.batchLines` with the `translate.contextLines` before it (SubtitleTranslateJob). */
    private suspend fun translate(t: SubtitleTranslator, lines: List<TranscriptLine>, tools: ToolsConfig, speech: Boolean, notes: MutableList<String>): Map<Int, String> {
        val my = sortedMapOf<Int, String>()
        for (batch in lines.indices.chunked(tools.translate.batchLines.coerceAtLeast(1))) {
            val first = batch.first()
            val context = (maxOf(0, first - tools.translate.contextLines) until first).map { lines[it].text to my[it] }
            val brief = TranslateBrief(null, tools.translate.style, context = context, lines = batch.map { "l${it + 1}" to lines[it].text },
                speech = speech, slotsMs = batch.associate { "l${it + 1}" to lines[it].endMs - lines[it].startMs })
            when (val r = t.translate(brief)) {
                is AiResult.Ok -> r.value.forEach { (id, text) -> my[id.drop(1).toInt() - 1] = text }
                else -> notes += "Translate (${if (speech) "Dubbing" else "Subtitles"}) lines ${first + 1}–${batch.last() + 1}: no answer ($r)."
            }
        }
        return my
    }

    /** One Edge request a text (free), at Edge's own pace; the WAV takes. */
    private suspend fun speak(edge: EdgeTtsProvider, pacer: RpmPacer, voice: String, texts: List<String>, meter: CostMeter, notes: MutableList<String>): List<ByteArray> =
        texts.filter { it.isNotBlank() }.mapNotNull { text ->
            pacer.pace()
            meter.free()
            when (val r = edge.speak(text, VoiceRef(voice), "my")) {
                is AiResult.Ok -> r.value
                else -> null.also { notes += "Edge: no take ($r)." }
            }
        }

    private fun cut(film: File, chunk: AudioChunk, out: File): ByteArray {
        ff(SceneAudio.args(film.path, chunk, out.path))
        return out.readBytes()
    }

    /** The app's scene cuts (SceneDetect, normal threshold) on the first [durationMs] of the film. */
    private fun cuts(film: File, durationMs: Long): List<Long> {
        val args = SceneDetect.args(film.path, Scenes.THRESHOLD_NORMAL).toMutableList()
        args.add(args.indexOf("-i"), "-t"); args.add(args.indexOf("-i"), SceneAudio.secs(durationMs))
        val p = ProcessBuilder(listOf(BenchIo.ffmpeg) + args).redirectErrorStream(true).start()
        val cuts = p.inputStream.bufferedReader().lineSequence().mapNotNull { Scenes.cutMs(it) }.toList()
        check(p.waitFor() == 0) { "scene detection failed" }
        return cuts.distinct().sorted()
    }

    private fun ff(args: List<String>) {
        val p = ProcessBuilder(listOf(BenchIo.ffmpeg) + args).redirectErrorStream(true).start()
        val text = p.inputStream.bufferedReader().readText()
        check(p.waitFor() == 0) { "ffmpeg failed: ${text.takeLast(1500)}" }
    }

    /** Every answer of [inner] as it came, in [dir] (`n-model.json`); a failed attempt as its kind and message. */
    private class RawAnswers(private val inner: JsonWire, private val dir: File) : JsonWire by inner {
        private var n = 0

        override suspend fun post(model: String, key: String, body: String): Attempt<JsonElement> = inner.post(model, key, body).also { a ->
            dir.mkdirs()
            File(dir, "${++n}-$model.json").writeText(if (a is Attempt.Success) a.value.toString() else a.toString())
        }
    }
}
