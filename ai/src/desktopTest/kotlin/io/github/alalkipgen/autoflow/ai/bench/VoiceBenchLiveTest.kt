package io.github.alalkipgen.autoflow.ai.bench

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.ReadClip
import io.github.alalkipgen.autoflow.ai.VoiceRef
import io.github.alalkipgen.autoflow.ai.config.ModelConfig
import io.github.alalkipgen.autoflow.ai.edge.EdgeTtsProvider
import io.github.alalkipgen.autoflow.ai.edge.KtorEdgeSocket
import io.github.alalkipgen.autoflow.ai.gemini.GeminiTranscribeProvider
import io.github.alalkipgen.autoflow.ai.gemini.GeminiTtsProvider
import io.github.alalkipgen.autoflow.ai.readback.ReadBackReader
import io.github.alalkipgen.autoflow.ai.usage.CostEstimate
import io.github.alalkipgen.autoflow.core.audio.AudioCheck
import io.github.alalkipgen.autoflow.core.audio.AudioMetrics
import io.github.alalkipgen.autoflow.core.config.SpeechConfig
import io.github.alalkipgen.autoflow.core.quality.ReadBackCompare
import io.github.alalkipgen.autoflow.core.recap.RpmPacer
import io.github.alalkipgen.autoflow.core.text.NumberSpeech
import io.github.alalkipgen.autoflow.media.audio.AudioMeasure
import io.github.alalkipgen.autoflow.media.render.Atempo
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

/**
 * Voice Bench (P11-4, next-level §6.6). Real requests: skipped unless `-PliveAi=true` and `GEMINI_API_KEY` is set;
 * needs ffmpeg. Each voice speaks the five sentences once; the speeds are made locally with Smart Fit's [Atempo]
 * (no extra TTS); every take gets AudioCheck and a read-back CER; the report goes to `ai/build/voice-bench/`.
 * Gemini tokens are counted (upper estimate) against AUTOFLOW_BENCH_MAX_TOKENS (default 250 000, spec cap 300 000);
 * the bench stops asking when the next request could pass it and reports what it has.
 */
class VoiceBenchLiveTest {
    private class Take(val voice: String, val sentence: Int, val speed: Double, val file: File, var metrics: AudioMetrics? = null, var cer: Double? = null)

    @Test
    fun voiceBench() {
        val key = System.getenv("GEMINI_API_KEY")
        if (System.getProperty("autoflow.liveAi") != "true" || key.isNullOrBlank()) {
            println("VoiceBenchLiveTest skipped (run with -PliveAi=true and GEMINI_API_KEY)")
            return
        }
        if (!part("voices")) { println("Voice Bench: the voices part was not picked (AUTOFLOW_BENCH_PART)"); return }
        val config = assertIs<AiResult.Ok<ModelConfig>>(ModelConfig.parse(File("../config/models.json").readText())).value
        val sentences = File("../docs/perf/voice-bench/sentences.my.txt").readLines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
        // Absolute: AudioMeasure runs ffmpeg inside the work folder, where a relative path is not found.
        val out = File("build/voice-bench").absoluteFile.apply { deleteRecursively(); mkdirs() }
        val takesDir = File(out, "takes").apply { mkdirs() }
        val cap = System.getenv("AUTOFLOW_BENCH_MAX_TOKENS")?.toLongOrNull()?.coerceAtMost(300_000) ?: 250_000
        val only = System.getenv("AUTOFLOW_BENCH_VOICES")?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }
        val voices = (GEMINI_VOICES.map { it to null } + config.tts.edge.voicesFor("my").map { it.name to it.id })
            .filter { only == null || it.first in only }
        val rates = config.cost
        var spent = 0L
        val notes = mutableListOf<String>()
        val http = HttpClient(CIO) { engine { requestTimeout = 0 }; install(HttpTimeout) { requestTimeoutMillis = 180_000 } }
        val gemini = GeminiTtsProvider(http, { key }, config.tts.candidates)
        val edgeSocket = KtorEdgeSocket()
        val edge = EdgeTtsProvider(config.tts.edge, edgeSocket, BenchIo::mp3ToWav)
        val reader = ReadBackReader(GeminiTranscribeProvider(http, { key }, config.text.candidates))
        val pacer = RpmPacer(System.getenv("AUTOFLOW_BENCH_RPM")?.toIntOrNull() ?: 4)
        val takes = mutableListOf<Take>()
        runBlocking(Dispatchers.IO) {
            speak@ for ((name, edgeId) in voices) for ((i, text) in sentences.withIndex()) {
                val guessSec = AudioCheck.syllables(text) / 3.0
                val tokens = rates.promptTokensPerRequest + text.length + (rates.audioTokensPerSecond * guessSec * rates.high).toLong()
                if (edgeId == null && spent + tokens > cap) { notes += "Stopped speaking at $name sentence ${i + 1}: the token cap ($cap) was near."; break@speak }
                if (edgeId == null) pacer.pace()
                val r = if (edgeId == null) gemini.speak(text, VoiceRef(name), "my") else edge.speak(text, VoiceRef(edgeId), "my")
                if (edgeId == null) spent += tokens
                if (r !is AiResult.Ok) { notes += "$name sentence ${i + 1}: no take ($r)."; continue }
                val base = File(takesDir, "$name-${i + 1}-1.00.wav").apply { writeBytes(r.value) }
                takes += Take(name, i + 1, 1.0, base)
                for (s in VoiceBenchReport.SPEEDS.drop(1)) {
                    val f = File(takesDir, "$name-${i + 1}-${String.format(Locale.ROOT, "%.2f", s)}.wav")
                    if (BenchIo.ff("-i", base.path, "-af", Atempo.chain(s.toFloat()), "-c:a", "pcm_s16le", f.path)) takes += Take(name, i + 1, s, f)
                    else notes += "$name sentence ${i + 1} at $s×: atempo failed."
                }
            }
            val measure = AudioMeasure(BenchIo.tools, BenchIo.ffmpeg, BenchIo.fs)
            for (t in takes) {
                val m = measure.measure(t.file.path, takesDir.path, 120_000, syllables = AudioCheck.syllables(sentences[t.sentence - 1]))
                t.metrics = (m as? AudioMeasure.Result.Measured)?.metrics ?: null.also { notes += "${t.file.name}: not measured ($m)." }
            }
            val compare = ReadBackCompare()
            read@ for (batch in takes.chunked(ReadBackReader.DEFAULT_CLIPS_PER_REQUEST)) {
                val clips = batch.mapIndexed { k, t -> ReadClip(k + 1, t.file.readBytes()) }
                val est = CostEstimate.readBack(batch.map { ((it.metrics?.durationSec ?: 10.0) * 1000).toLong() to it.file.length() }, ReadBackReader.DEFAULT_CLIPS_PER_REQUEST, rates)
                if (spent + est.highTokens > cap) { notes += "Stopped reading back at ${batch.first().file.name}: the token cap ($cap) was near."; break@read }
                pacer.pace()
                val r = reader.read(clips)
                spent += (r as? AiResult.Ok)?.value?.usage?.let { (it.promptTokens ?: 0).toLong() + (it.outputTokens ?: 0) + (it.thoughtTokens ?: 0) }
                    ?.takeIf { it > 0 } ?: est.highTokens
                if (r !is AiResult.Ok) { notes += "Read-back failed at ${batch.first().file.name} ($r)."; continue }
                batch.forEachIndexed { k, t -> r.value.texts[k + 1]?.let { heard -> t.cer = compare.compare(sentences[t.sentence - 1], heard).cer } }
            }
        }
        http.close(); edgeSocket.close()
        notes += "Gemini tokens (upper estimate where the answer gave no usage): $spent of the $cap cap."
        val bench = report(takes, sentences, out, notes)
        assertTrue(bench.any { it.cer != null }, "nothing was read back: " + notes.joinToString(" "))
    }

    /** AudioCheck findings (each voice against its own median take at 1.00×), the decision, CSV, `voice-bench.md`, PNGs. */
    private fun report(takes: List<Take>, sentences: List<String>, out: File, notes: List<String>): List<BenchTake> {
        val medians = takes.groupBy { it.voice }.mapValues { (_, ts) -> AudioCheck.median(ts.filter { it.speed == 1.0 }.mapNotNull { it.metrics?.lufs }) }
        val bench = takes.map { t ->
            val findings = t.metrics?.let { AudioCheck.findings(it, medianLufs = medians[t.voice]).map { f -> f.kind.name } } ?: listOf("NOT_MEASURED")
            BenchTake(t.voice, t.sentence, t.speed, t.metrics?.durationSec ?: 0.0, t.cer, findings)
        }
        val decision = VoiceBenchReport.decide(bench, CURRENT_VOICE)
        File(out, "voice-bench.csv").writeText(VoiceBenchReport.csv(bench))
        File(out, "voice-bench.md").writeText(VoiceBenchReport.markdown(bench, decision, CURRENT_VOICE, LocalDate.now().toString(), notes))
        takes.groupBy { it.voice }.forEach { (v, ts) ->
            BenchIo.waveforms(sentences.indices.map { i -> VoiceBenchReport.SPEEDS.map { s -> ts.firstOrNull { it.sentence == i + 1 && it.speed == s }?.file } }, File(out, "$v.png"))
        }
        println(File(out, "voice-bench.md").readText())
        return bench
    }

    /**
     * Scores a finished run again from its artifact, with no request: AUTOFLOW_BENCH_RESCORE = the downloaded
     * `voice-bench` folder (CSV, `voice-bench.md`, `takes/`). AudioCheck is measured again on the same takes; the CER
     * comes from the run's CSV; the run's "no take" notes are kept, shortened. Needs ffmpeg. Output: `ai/build/voice-bench/`.
     */
    @Test
    fun rescore() {
        val dir = System.getenv("AUTOFLOW_BENCH_RESCORE")?.trim()?.takeIf { it.isNotEmpty() }?.let { File(it).absoluteFile }
            ?: run { println("Voice Bench rescore: AUTOFLOW_BENCH_RESCORE is not set"); return }
        val sentences = File("../docs/perf/voice-bench/sentences.my.txt").readLines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
        val out = File("build/voice-bench").absoluteFile.apply { deleteRecursively(); mkdirs() }
        val notes = mutableListOf("Scored again from ${System.getenv("AUTOFLOW_BENCH_RESCORE_RUN") ?: "a finished run"}: AudioCheck measured on the run's takes, CER from its read-back.")
        val noTake = Regex("""^- (\S+) sentence (\d+): no take \((\w+)""")
        File(dir, "voice-bench.md").takeIf { it.isFile }?.readLines()?.forEach { l -> noTake.find(l)?.let { m -> notes += "${m.groupValues[1]} sentence ${m.groupValues[2]}: no take (${m.groupValues[3]})." } }
        val takes = File(dir, "voice-bench.csv").readLines().drop(1).filter { it.isNotBlank() }.map { it.split(',') }.mapNotNull { c ->
            val file = File(dir, "takes/${c[0]}-${c[1]}-${c[2]}.wav")
            if (file.isFile) Take(c[0], c[1].toInt(), c[2].toDouble(), file, cer = c[4].toDoubleOrNull()) else null.also { notes += "${file.name}: missing." }
        }
        val measure = AudioMeasure(BenchIo.tools, BenchIo.ffmpeg, BenchIo.fs)
        runBlocking(Dispatchers.IO) {
            for (t in takes) {
                val m = measure.measure(t.file.path, out.path, 120_000, syllables = AudioCheck.syllables(sentences[t.sentence - 1]))
                t.metrics = (m as? AudioMeasure.Result.Measured)?.metrics ?: null.also { notes += "${t.file.name}: not measured ($m)." }
            }
        }
        val bench = report(takes, sentences, out, notes)
        assertTrue(bench.none { "NOT_MEASURED" in it.findings }, "every take is measured: " + notes.joinToString(" "))
    }

    /**
     * The P11-5 numbers default gate (§6.2): [voice] speaks each line of `numbers.my.txt` with digits as written and
     * with numbers as words; every take gets AudioCheck and a read-back; [NumbersGate] scores the number spans. The
     * voice is AUTOFLOW_BENCH_NUMBERS_VOICE (the bench's default voice), else today's [CURRENT_VOICE]. Output:
     * `ai/build/voice-bench-numbers/numbers-gate.md`. Ten short takes and one read-back request — far below the cap.
     */
    @Test
    fun numbersGate() {
        val key = System.getenv("GEMINI_API_KEY")
        if (System.getProperty("autoflow.liveAi") != "true" || key.isNullOrBlank()) {
            println("VoiceBenchLiveTest skipped (run with -PliveAi=true and GEMINI_API_KEY)")
            return
        }
        if (!part("numbers")) { println("Voice Bench: the numbers part was not picked (AUTOFLOW_BENCH_PART)"); return }
        val config = assertIs<AiResult.Ok<ModelConfig>>(ModelConfig.parse(File("../config/models.json").readText())).value
        val numbers = NumberSpeech(SpeechConfig.parse(File("../config/speech.json").readText()).numbers)
        val lines = File("../docs/perf/voice-bench/numbers.my.txt").readLines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
        val out = File("build/voice-bench-numbers").absoluteFile.apply { deleteRecursively(); mkdirs() }
        val voice = System.getenv("AUTOFLOW_BENCH_NUMBERS_VOICE")?.trim()?.takeIf { it.isNotEmpty() } ?: CURRENT_VOICE
        val edgeId = config.tts.edge.voicesFor("my").firstOrNull { it.name == voice }?.id
        val notes = mutableListOf<String>()
        val http = HttpClient(CIO) { engine { requestTimeout = 0 }; install(HttpTimeout) { requestTimeoutMillis = 180_000 } }
        val edgeSocket = KtorEdgeSocket()
        val gemini = GeminiTtsProvider(http, { key }, config.tts.candidates)
        val edge = EdgeTtsProvider(config.tts.edge, edgeSocket, BenchIo::mp3ToWav)
        val reader = ReadBackReader(GeminiTranscribeProvider(http, { key }, config.text.candidates))
        val pacer = RpmPacer(System.getenv("AUTOFLOW_BENCH_RPM")?.toIntOrNull() ?: 4)
        val files = mutableMapOf<Pair<Int, NumbersGate.Variant>, File>()
        val heard = mutableMapOf<Pair<Int, NumbersGate.Variant>, String>()
        val findings = mutableMapOf<Pair<Int, NumbersGate.Variant>, List<String>>()
        runBlocking(Dispatchers.IO) {
            for ((i, line) in lines.withIndex()) for (v in NumbersGate.Variant.entries) {
                val text = NumbersGate.text(line, v, numbers)
                if (edgeId == null) pacer.pace()
                val r = if (edgeId == null) gemini.speak(text, VoiceRef(voice), "my") else edge.speak(text, VoiceRef(edgeId), "my")
                if (r !is AiResult.Ok) { notes += "line ${i + 1} ${v.name.lowercase()}: no take ($r)."; continue }
                files[i + 1 to v] = File(out, "${i + 1}-${v.name.lowercase()}.wav").apply { writeBytes(r.value) }
            }
            val measure = AudioMeasure(BenchIo.tools, BenchIo.ffmpeg, BenchIo.fs)
            val metrics = files.mapValues { (k, f) ->
                val m = measure.measure(f.path, out.path, 120_000, syllables = AudioCheck.syllables(NumbersGate.text(lines[k.first - 1], k.second, numbers)))
                (m as? AudioMeasure.Result.Measured)?.metrics ?: null.also { notes += "${f.name}: not measured ($m)." }
            }
            val median = AudioCheck.median(metrics.values.mapNotNull { it?.lufs })
            metrics.forEach { (k, m) -> findings[k] = m?.let { AudioCheck.findings(it, medianLufs = median).map { f -> f.kind.name } } ?: listOf("NOT_MEASURED") }
            val keys = files.keys.toList()
            for (batch in keys.chunked(ReadBackReader.DEFAULT_CLIPS_PER_REQUEST)) {
                pacer.pace()
                val r = reader.read(batch.mapIndexed { k, key -> ReadClip(k + 1, files.getValue(key).readBytes()) })
                if (r !is AiResult.Ok) { notes += "Read-back failed ($r)."; continue }
                batch.forEachIndexed { k, key -> r.value.texts[k + 1]?.let { heard[key] = it } }
                r.value.usage?.let { notes += "Read-back tokens: ${(it.promptTokens ?: 0) + (it.outputTokens ?: 0) + (it.thoughtTokens ?: 0)}." }
            }
        }
        http.close(); edgeSocket.close()
        val takes = files.keys.map { k -> GateTake(k.first, k.second, heard[k], findings[k].orEmpty()) }
        val decision = NumbersGate.decide(lines, takes, numbers)
        File(out, "numbers-gate.md").writeText(NumbersGate.markdown(lines, takes, decision, voice, LocalDate.now().toString(), notes, numbers))
        println(File(out, "numbers-gate.md").readText())
        assertTrue(heard.isNotEmpty(), "nothing was read back: " + notes.joinToString(" "))
    }

    /** AUTOFLOW_BENCH_PART: `all` (default), `voices` (the §6.6 bench) or `numbers` (the P11-5 gate). */
    private fun part(name: String) = (System.getenv("AUTOFLOW_BENCH_PART")?.trim()?.ifEmpty { null } ?: "all").let { it == "all" || it == name }

    companion object {
        /** The Gemini voices the app offers (`RecapModel.TTS_VOICES`, same order). */
        val GEMINI_VOICES = listOf("Charon", "Kore", "Puck", "Zephyr", "Fenrir", "Aoede")
        /** Today's default Burmese voice (`RecapModel`: `lock?.voice ?: "Kore"`); a CER tie keeps it. */
        const val CURRENT_VOICE = "Kore"
    }
}
