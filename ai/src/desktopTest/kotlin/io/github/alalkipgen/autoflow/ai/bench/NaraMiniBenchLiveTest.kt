package io.github.alalkipgen.autoflow.ai.bench

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.ReadClip
import io.github.alalkipgen.autoflow.ai.VoiceRef
import io.github.alalkipgen.autoflow.ai.config.ModelConfig
import io.github.alalkipgen.autoflow.ai.edge.EdgeTtsProvider
import io.github.alalkipgen.autoflow.ai.edge.KtorEdgeSocket
import io.github.alalkipgen.autoflow.ai.gemini.GeminiTranscribeProvider
import io.github.alalkipgen.autoflow.ai.readback.ReadBackReader
import io.github.alalkipgen.autoflow.ai.usage.CostEstimate
import io.github.alalkipgen.autoflow.core.audio.AudioCheck
import io.github.alalkipgen.autoflow.core.audio.AudioMetrics
import io.github.alalkipgen.autoflow.core.audio.Pitch
import io.github.alalkipgen.autoflow.core.quality.ReadBackCompare
import io.github.alalkipgen.autoflow.core.recap.RpmPacer
import io.github.alalkipgen.autoflow.media.audio.AudioMeasure
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import java.io.File
import java.time.LocalDate
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * The on-device Burmese voice gate (`docs/perf/nara-mini.md`). Real requests: skipped unless `-PliveAi=true`,
 * `GEMINI_API_KEY` and AUTOFLOW_TTS_TAKES (the folder `tools/nara-mini-takes.py` wrote: `takes/<voice>-<n>.wav` and
 * `nara-mini.json`); needs ffmpeg. Edge Thiha and Nilar speak the same 25 lines at 1.00×; every take gets AudioCheck,
 * its median pitch and pace, and Gemini's Read back the app's way (10 clips a request); [TtsGate] gives each Nara Mini
 * voice its verdict. Output: `ai/build/tts-my/` (report.md, takes.csv, the Edge takes). Takes whose JSON says
 * `gate: clone` (`tools/voice-clone-takes.py`, `docs/perf/voice-clone.md`) get [CloneGate]'s verdicts instead.
 */
class NaraMiniBenchLiveTest {
    private class Take(val voice: String, val n: Int, val file: File, var metrics: AudioMetrics? = null, var f0: Double? = null, var heard: String? = null)

    @Test
    fun naraMiniGate() {
        val key = System.getenv("GEMINI_API_KEY")
        val made = System.getenv("AUTOFLOW_TTS_TAKES")?.let(::File)?.takeIf { File(it, "nara-mini.json").isFile }
        if (System.getProperty("autoflow.liveAi") != "true" || key.isNullOrBlank() || made == null) {
            println("NaraMiniBenchLiveTest skipped (run with -PliveAi=true, GEMINI_API_KEY and AUTOFLOW_TTS_TAKES)")
            return
        }
        val config = assertIs<AiResult.Ok<ModelConfig>>(ModelConfig.parse(File("../config/models.json").readText())).value
        fun lines(name: String) = File("../docs/perf/voice-bench/$name").readLines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
        val texts = lines("sentences.my.txt") + lines("tts-lines.my.txt")
        check(texts.size == TtsGate.LINES.count()) { "the gate has ${TtsGate.LINES.count()} lines, found ${texts.size}" }
        val run = Json.parseToJsonElement(File(made, "nara-mini.json").readText()).jsonObject
        val voices = run.getValue("voices").jsonObject
        val out = File("build/tts-my").absoluteFile.apply { deleteRecursively(); mkdirs() }
        val edgeDir = File(out, "takes").apply { mkdirs() }
        val cap = System.getenv("AUTOFLOW_BENCH_MAX_TOKENS")?.toLongOrNull()?.coerceAtMost(300_000) ?: 250_000
        val notes = mutableListOf<String>()
        val takes = mutableListOf<Take>()
        for (v in voices.keys) for (n in TtsGate.LINES) File(made, "takes/$v-$n.wav").takeIf { it.isFile }?.let { takes += Take(v, n, it) }
        val edgeVoices = config.tts.edge.voicesFor("my")
        val http = HttpClient(CIO) { engine { requestTimeout = 0 }; install(HttpTimeout) { requestTimeoutMillis = 180_000 } }
        val socket = KtorEdgeSocket()
        val edge = EdgeTtsProvider(config.tts.edge, socket, BenchIo::mp3ToWav)
        val reader = ReadBackReader(GeminiTranscribeProvider(http, { key }, config.text.candidates))
        val pacer = RpmPacer(System.getenv("AUTOFLOW_BENCH_RPM")?.toIntOrNull() ?: 4)
        var spent = 0L
        val rates = config.cost
        runBlocking(Dispatchers.IO) {
            for (e in edgeVoices) for ((i, text) in texts.withIndex()) {
                val r = edge.speak(text, VoiceRef(e.id), "my")
                if (r !is AiResult.Ok) { notes += "${e.name} line ${i + 1}: no take ($r)."; continue }
                takes += Take(e.name, i + 1, File(edgeDir, "${e.name}-${i + 1}.wav").apply { writeBytes(r.value) })
            }
            val measure = AudioMeasure(BenchIo.tools, BenchIo.ffmpeg, BenchIo.fs)
            for (t in takes) {
                val m = measure.measure(t.file.path, out.path, 120_000, syllables = AudioCheck.syllables(texts[t.n - 1]))
                t.metrics = (m as? AudioMeasure.Result.Measured)?.metrics ?: null.also { notes += "${t.voice}-${t.n}: not measured ($m)." }
                t.f0 = pcm16k(t.file)?.let { Pitch.medianF0(it, 16_000) }
            }
            read@ for (batch in takes.chunked(ReadBackReader.DEFAULT_CLIPS_PER_REQUEST)) {
                val est = CostEstimate.readBack(batch.map { ((it.metrics?.durationSec ?: 10.0) * 1000).toLong() to it.file.length() }, ReadBackReader.DEFAULT_CLIPS_PER_REQUEST, rates)
                if (spent + est.highTokens > cap) { notes += "Stopped reading back at ${batch.first().voice}-${batch.first().n}: the token cap ($cap) was near."; break@read }
                pacer.pace()
                val r = reader.read(batch.mapIndexed { k, t -> ReadClip(k + 1, t.file.readBytes()) })
                spent += (r as? AiResult.Ok)?.value?.usage?.let { (it.promptTokens ?: 0).toLong() + (it.outputTokens ?: 0) + (it.thoughtTokens ?: 0) }?.takeIf { it > 0 } ?: est.highTokens
                if (r !is AiResult.Ok) { notes += "Read back failed at ${batch.first().voice}-${batch.first().n} ($r)."; continue }
                batch.forEachIndexed { k, t -> t.heard = r.value.texts[k + 1] }
            }
        }
        http.close(); socket.close()
        notes += "Gemini tokens (upper estimate where the answer gave no usage): $spent of the $cap cap."
        val compare = ReadBackCompare()
        val medians = takes.groupBy { it.voice }.mapValues { (_, ts) -> AudioCheck.median(ts.mapNotNull { it.metrics?.lufs }) }
        val found = takes.map { t -> t.metrics?.let { AudioCheck.findings(it, medianLufs = medians[t.voice]) } }
        val scored = takes.mapIndexed { i, t ->
            val m = t.metrics
            TtsTake(t.voice, t.n, t.heard?.let { compare.compare(texts[t.n - 1], it).cer },
                found[i]?.size ?: 1, t.f0,
                m?.durationSec?.takeIf { it > 0 }?.let { AudioCheck.syllables(texts[t.n - 1]) / it })
        }
        val stability = run["stability"] as? JsonObject
        val stable = stability?.get("ok")?.jsonPrimitive?.booleanOrNull == true &&
            (stability["audioSec"]?.jsonPrimitive?.doubleOrNull ?: 0.0) >= TtsGate.STABILITY_SEC
        File(out, "takes.csv").writeText(buildString {
            appendLine("voice,line,cer,findings,f0,rate,heard")
            for ((t, s) in takes.zip(scored)) appendLine(listOf(t.voice, t.n, s.cer?.let { f3(it) }.orEmpty(), s.findings, s.f0?.let { f3(it) }.orEmpty(),
                s.rate?.let { f3(it) }.orEmpty(), "\"" + (t.heard ?: "").replace("\"", "'") + "\"").joinToString(","))
        })
        if (run["gate"]?.jsonPrimitive?.content == "clone") {
            cloneReport(run, scored, edgeVoices.map { it.name }, stable, takes.indices.filter { found[it]?.isNotEmpty() != false }.map { i -> takes[i].voice to "line ${takes[i].n} " +
                (found[i]?.joinToString(" ") { "${it.kind}${it.value?.let { v -> " $v" }.orEmpty()}" } ?: "not measured") }, notes, out)
            assertTrue(scored.any { it.cer != null }, "nothing was read back: " + notes.joinToString(" "))
            return
        }
        val verdicts = voices.keys.map { v ->
            TtsGate.verdict(scored, v, edgeVoices.map { it.name }, (voices[v] as? JsonObject)?.get("rtf")?.jsonPrimitive?.doubleOrNull, stable)
        }
        val report = buildString {
            appendLine("# On-device Burmese voice gate — ${LocalDate.now()}")
            appendLine()
            appendLine("| Voice | Voice Bench (bar) | Numbers (bar) | Latin, information (bar) | AudioCheck (bar) | Pitch | Pace (range) | RTF | Verdict |")
            appendLine("|---|---|---|---|---|---|---|---|---|")
            for (v in verdicts) appendLine("| ${v.voice} | ${TtsGate.pct(v.voiceBench.cer)} (${TtsGate.pct(v.voiceBench.bar)}) | ${TtsGate.pct(v.numbers.cer)} (${TtsGate.pct(v.numbers.bar)}) | " +
                "${TtsGate.pct(v.latin.cer)} (${TtsGate.pct(v.latin.bar)}) | ${v.findings} (${v.findingsBar}) | ${if (v.f0) "ok" else "out"} | " +
                "${v.rate?.let { f3(it) } ?: "—"} (${v.rateRange?.let { "${f3(it.start)}–${f3(it.endInclusive)}" } ?: "—"}) | ${v.rtf ?: "—"} | ${if (v.pass) "**PASS**" else "FAIL"} |")
            for (e in edgeVoices) appendLine("| Edge ${e.name} | ${TtsGate.pct(TtsGate.meanCer(scored, e.name, TtsGate.VOICE_BENCH))} | ${TtsGate.pct(TtsGate.meanCer(scored, e.name, TtsGate.NUMBERS))} | " +
                "${TtsGate.pct(TtsGate.meanCer(scored, e.name, TtsGate.LATIN))} | ${scored.filter { it.voice == e.name }.sumOf { it.findings }} | | | | |")
            appendLine()
            for (v in verdicts) appendLine(TtsGate.line(v))
            appendLine()
            appendLine("- Engine: onnxruntime ${run["onnxruntime"]?.jsonPrimitive?.content}, ${run["threads"]} threads on ${run["cores"]} cores")
            appendLine("- 10 minutes: ${stability ?: "not run"}")
            for (v in voices.keys) appendLine("- $v: ${voices[v]}")
            for ((voice, idx) in takes.indices.groupBy { takes[it].voice }) {
                val list = idx.filter { found[it] == null || found[it]!!.isNotEmpty() }.map { i ->
                    "line ${takes[i].n} " + (found[i]?.joinToString(" ") { "${it.kind}${it.value?.let { v -> " $v" }.orEmpty()}" } ?: "not measured")
                }
                if (list.isNotEmpty()) appendLine("- AudioCheck $voice: " + list.joinToString("; "))
            }
            for (n in notes) appendLine("- $n")
        }
        File(out, "report.md").writeText(report)
        println(report)
        assertTrue(scored.any { it.cer != null }, "nothing was read back: " + notes.joinToString(" "))
    }

    /**
     * The voice clone gate's report ([CloneGate]): the takes' JSON (`tools/voice-clone-takes.py`) says `gate: clone` and
     * holds each reference voice's voice match and peak memory, and the 10 minutes of every CPU build.
     */
    private fun cloneReport(run: JsonObject, scored: List<TtsTake>, edge: List<String>, stable: Boolean,
                            warned: List<Pair<String, String>>, notes: List<String>, out: File) {
        fun num(o: JsonObject?, key: String) = o?.get(key)?.jsonPrimitive?.doubleOrNull
        val voices = run.getValue("voices").jsonObject
        val match = run["match"] as? JsonObject
        val verdicts = voices.keys.map { v ->
            val m = match?.get(v) as? JsonObject
            val info = voices[v] as? JsonObject
            CloneGate.verdict(scored, v, edge, CloneGate.Match(num(m, "take"), num(m, "same"), num(m, "different")),
                num(info, "peakRssMb")?.toInt(), num(info, "rtf"), stable)
        }
        val report = buildString {
            appendLine("# Voice clone gate — ${LocalDate.now()}: ${CloneGate.overall(verdicts)}")
            appendLine()
            appendLine("| Voice | Voice Bench (bar) | Numbers | Latin | AudioCheck (bar) | Voice match (bar) | Peak MB | RTF | Verdict |")
            appendLine("|---|---|---|---|---|---|---|---|---|")
            for (v in verdicts) appendLine("| ${v.voice} | ${TtsGate.pct(v.words.cer)} (${TtsGate.pct(v.words.bar)}) | ${TtsGate.pct(v.numbers)} | " +
                "${TtsGate.pct(v.latin)} | ${v.findings} (${v.findingsBar}) | ${v.match.take?.let { f3(it) } ?: "—"} (${v.match.bar?.let { f3(it) } ?: "—"}) | " +
                "${v.peakRamMb ?: "—"} | ${v.rtf ?: "—"} | **${v.result}** |")
            for (e in edge) appendLine("| Edge $e | ${TtsGate.pct(TtsGate.meanCer(scored, e, TtsGate.VOICE_BENCH))} | ${TtsGate.pct(TtsGate.meanCer(scored, e, TtsGate.NUMBERS))} | " +
                "${TtsGate.pct(TtsGate.meanCer(scored, e, TtsGate.LATIN))} | ${scored.filter { it.voice == e }.sumOf { it.findings }} | | | | |")
            appendLine()
            for (v in verdicts) appendLine(CloneGate.line(v))
            appendLine()
            appendLine("- Engine: ${run["engine"]?.jsonPrimitive?.content}, ${run["threads"]} threads on ${run["cores"]} cores; model ${run["model"]?.jsonPrimitive?.content}")
            appendLine("- 10 minutes: ${run["stability"] ?: "not run"}")
            for (v in voices.keys) appendLine("- $v: ${voices[v]}")
            for ((voice, list) in warned.groupBy({ it.first }, { it.second })) appendLine("- AudioCheck $voice: " + list.joinToString("; "))
            for (n in notes) appendLine("- $n")
        }
        File(out, "report.md").writeText(report)
        println(report)
    }

    /** [file] as 16 kHz mono floats (ffmpeg), null when it cannot be read. */
    private fun pcm16k(file: File): FloatArray? {
        val raw = File(file.parentFile, file.name + ".f0.pcm")
        if (!BenchIo.ff("-i", file.path, "-ac", "1", "-ar", "16000", "-f", "s16le", raw.path)) return null
        val b = raw.readBytes().also { raw.delete() }
        return FloatArray(b.size / 2) { i -> ((b[2 * i].toInt() and 0xFF) or (b[2 * i + 1].toInt() shl 8)).toShort() / 32768f }
    }

    private fun f3(d: Double) = String.format(Locale.ROOT, "%.3f", d)
}
