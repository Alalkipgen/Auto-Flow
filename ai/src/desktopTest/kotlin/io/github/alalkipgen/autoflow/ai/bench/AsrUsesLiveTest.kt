package io.github.alalkipgen.autoflow.ai.bench

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.ReadClip
import io.github.alalkipgen.autoflow.ai.VoiceRef
import io.github.alalkipgen.autoflow.ai.config.ModelConfig
import io.github.alalkipgen.autoflow.ai.edge.EdgeTtsProvider
import io.github.alalkipgen.autoflow.ai.edge.KtorEdgeSocket
import io.github.alalkipgen.autoflow.ai.gemini.GeminiTranscribeProvider
import io.github.alalkipgen.autoflow.ai.readback.ReadBackReader
import io.github.alalkipgen.autoflow.core.recap.RpmPacer
import io.github.alalkipgen.autoflow.media.render.Atempo
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import java.io.File
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * The uses of on-device Burmese speech after its gate (`docs/perf/on-device-asr-burmese.md`, Uses), the takes and the
 * Gemini half: the Voice Bench sentences spoken by Edge Thiha and Nilar at the Voice Bench speeds (Smart Fit's [Atempo];
 * only the 1.00× take keeps Edge's word boundaries), every take read back by Gemini the app's way (10 clips a request).
 * Output `ai/build/asr-uses/`: the takes, a 16 kHz copy of each for the on-device engine, and `takes.json`; the on-device
 * half and the verdict are `:platform` OnDeviceAsrUsesBenchTest. Skipped unless `-PliveAi=true` and GEMINI_API_KEY;
 * needs ffmpeg. 6 requests, ≈ 10 000 tokens.
 */
class AsrUsesLiveTest {
    private class Take(val voice: String, val sentence: Int, val speed: Double, val file: File, val file16: File, var heard: String? = null)

    @Test
    fun takesAndGeminiReadBack() {
        val key = System.getenv("GEMINI_API_KEY")
        if (System.getProperty("autoflow.liveAi") != "true" || key.isNullOrBlank()) {
            println("AsrUsesLiveTest skipped (run with -PliveAi=true and GEMINI_API_KEY)")
            return
        }
        val config = assertIs<AiResult.Ok<ModelConfig>>(ModelConfig.parse(File("../config/models.json").readText())).value
        val sentences = File("../docs/perf/voice-bench/sentences.my.txt").readLines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
        val out = File("build/asr-uses").absoluteFile.apply { deleteRecursively(); mkdirs() }
        val takesDir = File(out, "takes").apply { mkdirs() }
        val http = HttpClient(CIO) { engine { requestTimeout = 0 }; install(HttpTimeout) { requestTimeoutMillis = 180_000 } }
        val socket = KtorEdgeSocket()
        val edge = EdgeTtsProvider(config.tts.edge, socket, BenchIo::mp3ToWav)
        val reader = ReadBackReader(GeminiTranscribeProvider(http, { key }, config.text.candidates))
        val pacer = RpmPacer(System.getenv("AUTOFLOW_BENCH_RPM")?.toIntOrNull() ?: 4)
        val takes = mutableListOf<Take>()
        val notes = mutableListOf<String>()
        var tokens = 0L
        var requests = 0
        val models = mutableSetOf<String>()
        try {
            runBlocking(Dispatchers.IO) {
                for (voice in VOICES) for ((i, text) in sentences.withIndex()) {
                    val name = voice.removePrefix("my-MM-").removeSuffix("Neural")
                    val r = edge.speak(text, VoiceRef(voice), "my")
                    if (r !is AiResult.Ok) { notes += "$name sentence ${i + 1}: no take ($r)."; continue }
                    val base = File(takesDir, "$name-${i + 1}-1.00.wav").apply { writeBytes(r.value) }
                    for (s in VoiceBenchReport.SPEEDS) {
                        val f = if (s == 1.0) base else File(takesDir, "$name-${i + 1}-${String.format(Locale.ROOT, "%.2f", s)}.wav")
                        if (s != 1.0 && !BenchIo.ff("-i", base.path, "-af", Atempo.chain(s.toFloat()), "-c:a", "pcm_s16le", f.path)) { notes += "${f.name}: atempo failed."; continue }
                        val f16 = File(takesDir, f.nameWithoutExtension + ".16k.wav")
                        if (!BenchIo.ff("-i", f.path, "-ar", "16000", "-ac", "1", "-c:a", "pcm_s16le", f16.path)) { notes += "${f.name}: no 16 kHz copy."; continue }
                        takes += Take(name, i + 1, s, f, f16)
                    }
                }
                for (batch in takes.chunked(ReadBackReader.DEFAULT_CLIPS_PER_REQUEST)) {
                    pacer.pace()
                    val r = reader.read(batch.mapIndexed { k, t -> ReadClip(k + 1, t.file.readBytes()) })
                    if (r !is AiResult.Ok) { notes += "Read back failed at ${batch.first().file.name} ($r)."; continue }
                    requests += r.value.requests
                    r.value.usage?.let { u -> tokens += (u.promptTokens ?: 0).toLong() + (u.outputTokens ?: 0) + (u.thoughtTokens ?: 0); models += u.model }
                    batch.forEachIndexed { k, t -> t.heard = r.value.texts[k + 1] }
                }
            }
        } finally {
            http.close()
            socket.close()
        }
        val json = buildJsonObject {
            put("model", models.joinToString(", "))
            put("requests", requests)
            put("tokens", tokens)
            putJsonArray("notes") { notes.forEach { add(it) } }
            putJsonArray("takes") {
                takes.forEach { t ->
                    add(buildJsonObject {
                        put("voice", t.voice); put("sentence", t.sentence); put("speed", t.speed)
                        put("file", t.file.name); put("file16", t.file16.name); put("text", sentences[t.sentence - 1])
                        t.heard?.let { put("gemini", it) }
                    })
                }
            }
        }
        File(out, "takes.json").writeText(json.toString())
        println("AsrUsesLiveTest: ${takes.size} takes, ${takes.count { it.heard != null }} read back by Gemini ($requests requests, $tokens tokens). " + notes.joinToString(" "))
        assertTrue(takes.any { it.heard != null }, "nothing was read back: " + notes.joinToString(" "))
    }

    private companion object {
        val VOICES = listOf("my-MM-ThihaNeural", "my-MM-NilarNeural")
    }
}
