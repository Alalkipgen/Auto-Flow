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
import io.github.alalkipgen.autoflow.core.audio.Pitch
import io.github.alalkipgen.autoflow.core.quality.ReadBackCompare
import io.github.alalkipgen.autoflow.core.recap.RpmPacer
import io.github.alalkipgen.autoflow.media.audio.AudioMeasure
import io.github.alalkipgen.autoflow.media.audio.VoiceStyle
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

/**
 * Elder voice bench (N-18a, D-188). Real requests: skipped unless `-PliveAi=true` and `GEMINI_API_KEY` is set; needs
 * ffmpeg. Kore (Gemini) and the Edge Burmese voices say the five Voice Bench sentences once; each preset of
 * [VoiceStyle] is made locally from that take (no extra TTS); every take gets AudioCheck, its median pitch
 * ([Pitch]) and a read-back CER — one read-back request per voice and style, so a request never hears the same
 * sentence twice. Tokens are counted (upper estimate) against AUTOFLOW_BENCH_MAX_TOKENS (cap 300 000). Output:
 * `ai/build/elder-voice/` (`elder-voice.md`, CSV, takes, one PNG per voice).
 */
class ElderVoiceLiveTest {
    private class Take(val voice: String, val sentence: Int, val style: String, val file: File, var metrics: AudioMetrics? = null,
        var f0: Double? = null, var cer: Double? = null)

    @Test
    fun elderVoice() {
        val key = System.getenv("GEMINI_API_KEY")
        if (System.getProperty("autoflow.liveAi") != "true" || key.isNullOrBlank()) {
            println("ElderVoiceLiveTest skipped (run with -PliveAi=true and GEMINI_API_KEY)")
            return
        }
        val config = assertIs<AiResult.Ok<ModelConfig>>(ModelConfig.parse(File("../config/models.json").readText())).value
        val sentences = File("../docs/perf/voice-bench/sentences.my.txt").readLines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
        val out = File("build/elder-voice").absoluteFile.apply { deleteRecursively(); mkdirs() }
        val takesDir = File(out, "takes").apply { mkdirs() }
        val cap = System.getenv("AUTOFLOW_BENCH_MAX_TOKENS")?.toLongOrNull()?.coerceAtMost(300_000) ?: 250_000
        val voices = listOf(GEMINI_VOICE to null) + config.tts.edge.voicesFor("my").map { it.name to it.id }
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
                val tokens = rates.promptTokensPerRequest + text.length + (rates.audioTokensPerSecond * AudioCheck.syllables(text) / 3.0 * rates.high).toLong()
                if (edgeId == null && spent + tokens > cap) { notes += "Stopped speaking at $name sentence ${i + 1}: the token cap ($cap) was near."; break@speak }
                if (edgeId == null) pacer.pace()
                val r = if (edgeId == null) gemini.speak(text, VoiceRef(name), "my") else edge.speak(text, VoiceRef(edgeId), "my")
                if (edgeId == null) spent += tokens
                if (r !is AiResult.Ok) { notes += "$name sentence ${i + 1}: no take ($r)."; continue }
                val plain = File(takesDir, "$name-${i + 1}-${ElderVoice.PLAIN}.wav").apply { writeBytes(r.value) }
                takes += Take(name, i + 1, ElderVoice.PLAIN, plain)
                for (p in VoiceStyle.PRESETS) {
                    val f = File(takesDir, "$name-${i + 1}-${p.id}.wav")
                    if (BenchIo.ff(*VoiceStyle.args(plain.path, p, f.path).drop(3).toTypedArray())) takes += Take(name, i + 1, p.id, f)
                    else notes += "$name sentence ${i + 1} ${p.id}: ffmpeg failed."
                }
            }
            val measure = AudioMeasure(BenchIo.tools, BenchIo.ffmpeg, BenchIo.fs)
            for (t in takes) {
                val m = measure.measure(t.file.path, takesDir.path, 120_000, syllables = AudioCheck.syllables(sentences[t.sentence - 1]))
                t.metrics = (m as? AudioMeasure.Result.Measured)?.metrics ?: null.also { notes += "${t.file.name}: not measured ($m)." }
                t.f0 = samples16k(t.file)?.let { Pitch.medianF0(it, 16_000) }
            }
            val compare = ReadBackCompare()
            read@ for (batch in takes.groupBy { it.voice to it.style }.values.flatMap { it.chunked(ReadBackReader.DEFAULT_CLIPS_PER_REQUEST) }) {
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
        // AudioCheck: each voice against the median loudness of its own plain takes, as the Voice Bench does.
        val medians = takes.groupBy { it.voice }.mapValues { (_, ts) -> AudioCheck.median(ts.filter { it.style == ElderVoice.PLAIN }.mapNotNull { it.metrics?.lufs }) }
        val bench = takes.map { t ->
            val findings = t.metrics?.let { AudioCheck.findings(it, medianLufs = medians[t.voice]).map { f -> f.kind.name } } ?: listOf("NOT_MEASURED")
            StyleTake(t.voice, t.sentence, t.style, t.metrics?.durationSec ?: 0.0, t.cer, t.f0, findings)
        }
        val results = ElderVoice.results(bench)
        File(out, "elder-voice.csv").writeText(ElderVoice.csv(bench))
        File(out, "elder-voice.md").writeText(ElderVoice.markdown(bench, results, ElderVoice.decide(results), LocalDate.now().toString(), notes))
        val styles = listOf(ElderVoice.PLAIN) + VoiceStyle.PRESETS.map { it.id }
        takes.groupBy { it.voice }.forEach { (v, ts) ->
            BenchIo.waveforms(sentences.indices.map { i -> styles.map { s -> ts.firstOrNull { it.sentence == i + 1 && it.style == s }?.file } }, File(out, "$v.png"))
        }
        println(File(out, "elder-voice.md").readText())
        assertTrue(bench.any { it.cer != null }, "nothing was read back: " + notes.joinToString(" "))
    }

    /** Mono 16 kHz samples of [file] for the pitch; null when ffmpeg fails. */
    private fun samples16k(file: File): FloatArray? {
        val raw = File(file.parentFile, file.name + ".f32")
        if (!BenchIo.ff("-i", file.path, "-ac", "1", "-ar", "16000", "-f", "f32le", raw.path)) return null
        val buf = ByteBuffer.wrap(raw.readBytes().also { raw.delete() }).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        return FloatArray(buf.remaining()).also { buf.get(it) }
    }

    companion object {
        /** Today's default Burmese Gemini voice (Voice Bench, D-149). */
        const val GEMINI_VOICE = "Kore"
    }
}
