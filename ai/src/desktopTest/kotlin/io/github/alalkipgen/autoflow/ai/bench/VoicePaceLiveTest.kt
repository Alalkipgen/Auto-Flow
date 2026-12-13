package io.github.alalkipgen.autoflow.ai.bench

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.VoiceRef
import io.github.alalkipgen.autoflow.ai.config.ModelConfig
import io.github.alalkipgen.autoflow.ai.edge.EdgeTtsProvider
import io.github.alalkipgen.autoflow.ai.edge.KtorEdgeSocket
import io.github.alalkipgen.autoflow.ai.gemini.GeminiTtsProvider
import io.github.alalkipgen.autoflow.core.audio.AudioCheck
import io.github.alalkipgen.autoflow.core.recap.RpmPacer
import io.github.alalkipgen.autoflow.media.audio.PcmWav
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import java.io.File
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

/**
 * Voice pace, the gate. Real requests: skipped unless `-PliveAi=true` and `GEMINI_API_KEY` is set; Edge's takes need
 * ffmpeg. Each voice speaks the 25 Voice Bench lines as the app speaks them (`clone-spoken.my.txt`) once, with the
 * Recap narrator style; each take is measured like a Recap take (its speech without the lead). [VoicePaceGate] scores
 * each voice; the gate needs every measured voice to predict its takes better at its learned rate than at 4.0, and at
 * least one voice measured. A Gemini voice stops at its first refusal (the daily limit), so it may go unmeasured.
 * AUTOFLOW_BENCH_VOICES picks voices by name. Output: `ai/build/voice-pace/report.md`.
 */
class VoicePaceLiveTest {
    @Test
    fun voicePace() {
        val key = System.getenv("GEMINI_API_KEY")
        if (System.getProperty("autoflow.liveAi") != "true" || key.isNullOrBlank()) {
            println("VoicePaceLiveTest skipped (run with -PliveAi=true and GEMINI_API_KEY)")
            return
        }
        val config = assertIs<AiResult.Ok<ModelConfig>>(ModelConfig.parse(File("../config/models.json").readText())).value
        val texts = File("../docs/perf/voice-bench/clone-spoken.my.txt").readLines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
        val out = File("build/voice-pace").absoluteFile.apply { deleteRecursively(); mkdirs() }
        val only = System.getenv("AUTOFLOW_BENCH_VOICES")?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }
        val voices = (GEMINI_VOICES.map { it to null } + config.tts.edge.voicesFor("my").map { it.name to it.id })
            .filter { only == null || it.first in only }
        val http = HttpClient(CIO) { engine { requestTimeout = 0 }; install(HttpTimeout) { requestTimeoutMillis = 180_000 } }
        val gemini = GeminiTtsProvider(http, { key }, config.tts.candidates)
        val edgeSocket = KtorEdgeSocket()
        val edge = EdgeTtsProvider(config.tts.edge, edgeSocket, BenchIo::mp3ToWav)
        val pacer = RpmPacer(System.getenv("AUTOFLOW_BENCH_RPM")?.toIntOrNull() ?: 4)
        val notes = mutableListOf<String>()
        val lines = linkedMapOf<String, MutableList<VoicePaceGate.Line>>()
        runBlocking(Dispatchers.IO) {
            for ((name, edgeId) in voices) {
                val got = lines.getOrPut(name) { mutableListOf() }
                for ((i, text) in texts.withIndex()) {
                    if (edgeId == null) pacer.pace()
                    val r = if (edgeId == null) gemini.speak(text, VoiceRef(name), "my", STYLE) else edge.speak(text, VoiceRef(edgeId), "my", STYLE)
                    if (r !is AiResult.Ok) {
                        notes += "$name line ${i + 1}: no take (${r::class.simpleName})."
                        if (edgeId == null && r is AiResult.RateLimited) { notes += "$name: stopped at its first refusal."; break }
                        continue
                    }
                    val wav = PcmWav.parse(r.value)
                    if (wav == null) { notes += "$name line ${i + 1}: the take is not a WAV."; continue }
                    got += VoicePaceGate.Line(i + 1, AudioCheck.syllables(text), wav.voicedMs()?.second ?: wav.durationMs)
                }
            }
        }
        http.close(); edgeSocket.close()
        val verdicts = lines.map { (voice, ls) -> VoicePaceGate.score(voice, ls) }
        val report = VoicePaceGate.markdown(verdicts, lines, notes)
        File(out, "report.md").writeText(report)
        println(report)
        val measured = verdicts.filter { it.measured }
        assertTrue(measured.isNotEmpty(), "no voice was measured: " + notes.joinToString(" "))
        assertTrue(measured.all { it.passes }, "every measured voice predicts better at its learned rate: " +
            measured.filterNot { it.passes }.joinToString { it.voice })
    }

    companion object {
        /** The Gemini voices with a Voice Bench speed limit. */
        val GEMINI_VOICES = listOf("Kore", "Puck", "Charon")
        /** What Recap's Speak asks of a Plain story's narrator. */
        const val STYLE = "calm, clear movie recap narrator"
    }
}
