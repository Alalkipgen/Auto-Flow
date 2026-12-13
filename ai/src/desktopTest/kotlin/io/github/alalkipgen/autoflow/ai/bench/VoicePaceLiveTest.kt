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
 * least one voice measured. Gemini's free tier refuses often (the first run lost most Gemini takes to it): a refusal
 * with a retry delay of at most 90 s is waited out and the line asked again (three times at most); any other refusal
 * moves to the other key (`KEY_PRIMARY` / `KEY_SECOND`, when set), and when every key refuses, the Gemini voices stop
 * and may go unmeasured. Every refusal is noted with its message.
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
        // The picked key first, then the other one (each free key has its own limits).
        val keys = listOf(key, System.getenv("KEY_PRIMARY"), System.getenv("KEY_SECOND")).filterNotNull().map { it.trim() }
            .filter { it.isNotEmpty() }.distinct()
        var keyAt = 0
        val gemini = GeminiTtsProvider(http, { keys[keyAt] }, config.tts.candidates)
        val edgeSocket = KtorEdgeSocket()
        val edge = EdgeTtsProvider(config.tts.edge, edgeSocket, BenchIo::mp3ToWav)
        val pacer = RpmPacer(System.getenv("AUTOFLOW_BENCH_RPM")?.toIntOrNull() ?: 3)
        val notes = mutableListOf<String>()
        val lines = linkedMapOf<String, MutableList<VoicePaceGate.Line>>()
        runBlocking(Dispatchers.IO) {
            var geminiSpent = false
            for ((name, edgeId) in voices) {
                if (edgeId == null && geminiSpent) { notes += "$name: not asked, every key refused."; continue }
                val got = lines.getOrPut(name) { mutableListOf() }
                for ((i, text) in texts.withIndex()) {
                    var r: AiResult<ByteArray>
                    var waits = 0
                    while (true) {
                        if (edgeId == null) pacer.pace()
                        r = if (edgeId == null) gemini.speak(text, VoiceRef(name), "my", STYLE) else edge.speak(text, VoiceRef(edgeId), "my", STYLE)
                        if (edgeId != null || r !is AiResult.RateLimited) break
                        val delay = r.retryAfterMs
                        notes += "$name line ${i + 1}: refused (key ${keyAt + 1}, retry ${delay?.let { "${it / 1000} s" } ?: "—"}): ${r.message.take(160)}"
                        if (delay != null && delay in 1..90_000 && waits < 3) { waits++; kotlinx.coroutines.delay(delay + 2_000); continue }
                        if (keyAt < keys.size - 1) { keyAt++; waits = 0; notes += "$name line ${i + 1}: on to key ${keyAt + 1}."; continue }
                        geminiSpent = true
                        break
                    }
                    // Edge voices never stop for Gemini's keys (the second run lost Thiha and Nilar to that).
                    if (edgeId == null && geminiSpent) { notes += "$name: stopped, every key refused."; break }
                    if (r !is AiResult.Ok) {
                        notes += "$name line ${i + 1}: no take (${r::class.simpleName})."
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
