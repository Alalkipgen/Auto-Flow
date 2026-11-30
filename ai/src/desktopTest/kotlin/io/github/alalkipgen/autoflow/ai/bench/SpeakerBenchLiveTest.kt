package io.github.alalkipgen.autoflow.ai.bench

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.VoiceRef
import io.github.alalkipgen.autoflow.ai.codec.Wav
import io.github.alalkipgen.autoflow.ai.config.EdgeVoice
import io.github.alalkipgen.autoflow.ai.config.ModelConfig
import io.github.alalkipgen.autoflow.ai.edge.EdgeTtsProvider
import io.github.alalkipgen.autoflow.ai.edge.KtorEdgeSocket
import io.github.alalkipgen.autoflow.ai.gemini.GeminiTranscribeProvider
import io.github.alalkipgen.autoflow.ai.speakers.KnownSpeaker
import io.github.alalkipgen.autoflow.ai.speakers.SpeakerPass
import io.github.alalkipgen.autoflow.core.model.CastGender
import io.github.alalkipgen.autoflow.core.recap.RpmPacer
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import java.io.File
import java.time.LocalDate
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

/**
 * Speaker bench (P12-0, next-level §8). Each script under `docs/perf/speaker-bench/` is spoken line by line with its
 * Edge voices (free, no key) and joined on a timeline with gaps and a little noise, so who speaks each line is known
 * without listening; then the speaker pass ([SpeakerPass], prompt v1) runs chunk by chunk with the speakers so far, as
 * the Dubbing job will (P12-2). Real requests: skipped unless `-PliveAi=true`; `AUTOFLOW_BENCH_PART=clips` only makes
 * the clips (no key). Gemini tokens are counted against AUTOFLOW_BENCH_MAX_TOKENS (default 250 000, spec cap 300 000).
 */
class SpeakerBenchLiveTest {
    private class Made(val clip: BenchClip, val pcm: ShortArray, val lines: List<SpeakerPass.Line>)

    @Test
    fun speakerBench() {
        val key = System.getenv("GEMINI_API_KEY")
        val clipsOnly = System.getenv("AUTOFLOW_BENCH_PART") == "clips"
        if (System.getProperty("autoflow.liveAi") != "true" || (key.isNullOrBlank() && !clipsOnly)) {
            println("SpeakerBenchLiveTest skipped (run with -PliveAi=true and GEMINI_API_KEY)")
            return
        }
        val config = assertIs<AiResult.Ok<ModelConfig>>(ModelConfig.parse(File("../config/models.json").readText())).value
        val clips = File("../docs/perf/speaker-bench").listFiles { f -> f.extension == "txt" }.orEmpty().sortedBy { it.name }
            .map { SpeakerBench.parse(it.nameWithoutExtension, it.readText()) }
        val out = File("build/speaker-bench").absoluteFile.apply { deleteRecursively(); mkdirs() }
        val notes = mutableListOf<String>()
        val made = runBlocking(Dispatchers.IO) { makeClips(clips, config, out, notes) }
        if (clipsOnly) { println("Speaker bench clips: " + made.joinToString { "${it.clip.name} ${it.pcm.size / RATE} s" } + " " + notes); return }

        val cap = System.getenv("AUTOFLOW_BENCH_MAX_TOKENS")?.toLongOrNull()?.coerceAtMost(300_000) ?: 250_000
        val rates = config.cost
        val http = HttpClient(CIO) { engine { requestTimeout = 0 }; install(HttpTimeout) { requestTimeoutMillis = 180_000 } }
        val pass = SpeakerPass(GeminiTranscribeProvider(http, { key }, config.text.candidates))
        val pacer = RpmPacer(System.getenv("AUTOFLOW_BENCH_RPM")?.toIntOrNull() ?: 4)
        var spent = 0L
        var requests = 0
        val models = linkedSetOf<String>()
        val scores = mutableListOf<SpeakerScore>()
        val perLine = mutableListOf<List<String>>()
        val answers = StringBuilder()
        runBlocking(Dispatchers.IO) {
            clip@ for (m in made) {
                var known = emptyList<KnownSpeaker>()
                val speakerOf = mutableMapOf<String, String?>()
                var unresolved = 0
                for ((ci, chunk) in SpeakerPass.plan(m.lines, maxMs = CHUNK_MS).withIndex()) {
                    val from = (chunk.startMs * RATE / 1000).toInt().coerceIn(0, m.pcm.size)
                    val to = (chunk.endMs * RATE / 1000).toInt().coerceIn(from, m.pcm.size)
                    val wav = Wav.pcm16Mono(m.pcm.copyOfRange(from, to), RATE)
                    val est = rates.promptTokensPerRequest + 600 + chunk.lines.sumOf { it.text.length } +
                        (rates.audioTokensPerSecond * (to - from) / RATE.toDouble() * rates.high).toLong()
                    if (spent + est * (1 + 2) > cap) { notes += "Stopped at ${m.clip.name} part ${ci + 1}: the token cap ($cap) was near."; break@clip }
                    pacer.pace()
                    when (val r = pass.run(wav, "audio/wav", chunk, known, m.clip.lang)) {
                        is AiResult.Ok -> {
                            known = r.value.speakers
                            speakerOf.putAll(r.value.lines)
                            unresolved += r.value.unresolved.size
                            requests += r.value.requests
                            r.value.usage?.model?.let { models += it }
                            spent += r.value.usage?.let { (it.promptTokens ?: 0).toLong() + (it.outputTokens ?: 0) + (it.thoughtTokens ?: 0) }?.takeIf { it > 0 } ?: (est * r.value.requests)
                            answers.append(m.clip.name).append(" part ").append(ci + 1).append(": ").append(r.value.lines).append(" unresolved=")
                                .append(r.value.unresolved).append(" speakers=").append(r.value.speakers).append('\n')
                        }
                        else -> { notes += "${m.clip.name} part ${ci + 1}: no answer ($r)."; unresolved += chunk.lines.size; requests++; spent += est }
                    }
                }
                val predicted = m.lines.map { speakerOf[it.id] }
                val genders = known.associate { it.id to it.gender }
                val s = SpeakerBench.score(m.clip, predicted, genders, unresolved, known.size)
                scores += s
                m.clip.lines.forEachIndexed { i, (truth, _) ->
                    val p = predicted[i]
                    val g = p?.let { genders[it] }?.name ?: "–"
                    perLine += listOf(m.clip.name, (i + 1).toString(), truth, p?.let { "$it → ${s.mapping[it] ?: "?"}" } ?: "unsure / none", g,
                        if (p != null && s.mapping[p] == truth) "yes" else "no")
                }
            }
        }
        http.close()
        notes += "Clips: the bench scripts spoken by Edge voices (one voice per person) on a timeline with gaps and light noise — " +
            "clean studio voices, easier than a film's sound with music and effects; real-film accuracy shows when the user confirms speakers (P12-3)."
        notes += "Parts of at most ${CHUNK_MS / 1000} s of lines (the app uses ${SpeakerPass.DEFAULT_CHUNK_MS / 1000} s): speakers carry over between parts in every clip — the harder case."
        notes += "Models that answered: ${models.joinToString().ifEmpty { "none" }}; $requests requests; Gemini tokens (upper estimate where the answer gave no usage): $spent of the $cap cap."
        File(out, "answers.txt").writeText(answers.toString())
        val md = SpeakerBench.markdown(scores, perLine, LocalDate.now().toString(), models.joinToString().ifEmpty { "none" }, notes)
        File(out, "speaker-bench.md").writeText(md)
        println(md)
        assertTrue(scores.any { it.speakerRight > 0 }, "nothing was answered: " + notes.joinToString(" "))
    }

    /** Each line spoken by its name's Edge voice, as 16 kHz mono, placed on [SpeakerBench.timeline]; WAVs saved in `clips/`. */
    private suspend fun makeClips(clips: List<BenchClip>, config: ModelConfig, out: File, notes: MutableList<String>): List<Made> {
        val extra = clips.flatMap { c -> c.voices.values.map { v -> EdgeVoice(v.edgeId, v.edgeId, v.gender.name.lowercase(), c.lang) } }
        val socket = KtorEdgeSocket()
        val edge = EdgeTtsProvider(config.tts.edge.copy(voices = config.tts.edge.voices + extra), socket, BenchIo::mp3ToWav)
        val pacer = RpmPacer(config.tts.edge.rpm)
        val dir = File(out, "clips").apply { mkdirs() }
        val made = mutableListOf<Made>()
        try {
            for (c in clips) {
                val takes = mutableListOf<ShortArray>()
                for ((i, line) in c.lines.withIndex()) {
                    pacer.pace()
                    val r = edge.speak(line.second, VoiceRef(c.voices.getValue(line.first).edgeId), c.lang)
                    val take = (r as? AiResult.Ok)?.value?.let { to16k(it, File(dir, "${c.name}-${i + 1}")) }
                    if (take == null || take.isEmpty()) { notes += "${c.name} line ${i + 1}: no take ($r) — the clip is left out."; break }
                    takes += take
                }
                if (takes.size != c.lines.size) continue
                val times = SpeakerBench.timeline(takes.map { it.size * 1000L / RATE })
                val total = ((times.last().second + 800) * RATE / 1000).toInt()
                val random = Random(c.name.hashCode())
                val pcm = ShortArray(total) { (random.nextInt(-NOISE, NOISE + 1)).toShort() }
                takes.forEachIndexed { i, t ->
                    val at = (times[i].first * RATE / 1000).toInt()
                    for (k in t.indices) if (at + k < total) pcm[at + k] = (pcm[at + k] + t[k]).coerceIn(-32768, 32767).toShort()
                }
                File(dir, "${c.name}.wav").writeBytes(Wav.pcm16Mono(pcm, RATE))
                made += Made(c, pcm, c.lines.mapIndexed { i, (_, words) -> SpeakerPass.Line("L${i + 1}", times[i].first, times[i].second, words) })
            }
        } finally { socket.close() }
        return made
    }

    /** A take as 16 kHz mono samples (ffmpeg) without the voice's leading and trailing silence, or null. */
    private fun to16k(wav: ByteArray, base: File): ShortArray? {
        val src = File(base.path + ".wav").apply { writeBytes(wav) }
        val raw = File(base.path + ".pcm")
        val ok = BenchIo.ff("-i", src.path, "-ac", "1", "-ar", RATE.toString(), "-f", "s16le", raw.path)
        src.delete()
        if (!ok) return null
        val b = raw.readBytes().also { raw.delete() }
        return SpeakerBench.trim(ShortArray(b.size / 2) { i -> ((b[2 * i].toInt() and 0xFF) or (b[2 * i + 1].toInt() shl 8)).toShort() }, RATE)
    }

    companion object {
        private const val RATE = 16_000

        /** Half the app's chunk ([SpeakerPass.DEFAULT_CHUNK_MS]): every clip has two or more parts, so speakers must carry over. */
        private const val CHUNK_MS = 30_000L

        /** Light white noise, about −50 dBFS. */
        private const val NOISE = 100
    }
}
