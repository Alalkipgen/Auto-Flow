package io.github.alalkipgen.autoflow.ai.bench

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.config.ModelConfig
import io.github.alalkipgen.autoflow.ai.gemini.GeminiTranscribeProvider
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertIs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

/** One `[mm:ss.xx] text` line of an `.lrc` file. */
data class LrcLine(val startMs: Long, val text: String)

/** Time-synced lyrics: lines with a time tag, in time order; metadata tags (`[ar:…]`) and blank lines are skipped. */
object Lrc {
    private val TAG = Regex("""^\[(\d{1,2}):(\d{2})(?:[.:](\d{1,3}))?]\s*(.*)$""")

    fun parse(text: String): List<LrcLine> = text.lines().mapNotNull { line ->
        val m = TAG.find(line.trim()) ?: return@mapNotNull null
        val (mm, ss, frac, words) = m.destructured
        if (words.isBlank()) return@mapNotNull null
        val ms = if (frac.isEmpty()) 0 else frac.padEnd(3, '0').toLong()
        LrcLine((mm.toLong() * 60 + ss.toLong()) * 1000 + ms, words.trim())
    }.sortedBy { it.startMs }
}

/**
 * S7 lyric timing (P11-4, next-level §6.6): ✨ Suggest timings' request (the song as 16 kHz mono WAV + the lines) on
 * a song under `docs/perf/lyric-timing/` that ships with a time-synced `.lrc` under a free licence; per-line start
 * error against S7's threshold (good = within 0.5 s). No such song in the repository → S7 stays open (it blocks nothing).
 */
class LyricTimingLiveTest {
    @Test
    fun lyricTiming() {
        val key = System.getenv("GEMINI_API_KEY")
        if (System.getProperty("autoflow.liveAi") != "true" || key.isNullOrBlank()) {
            println("LyricTimingLiveTest skipped (run with -PliveAi=true and GEMINI_API_KEY)")
            return
        }
        val out = File("build/lyric-timing").apply { deleteRecursively(); mkdirs() }
        val songs = File("../docs/perf/lyric-timing").listFiles().orEmpty()
            .filter { it.extension.lowercase() in setOf("mp3", "wav", "ogg", "flac", "m4a") && File(it.parentFile, it.nameWithoutExtension + ".lrc").exists() }
        val report = StringBuilder("# Lyric timing (S7) — next-level §6.6\n\n")
        if (songs.isEmpty()) {
            report.append("No free-licence song with a time-synced `.lrc` under `docs/perf/lyric-timing/` — S7 stays open; it blocks nothing.\n")
            File(out, "lyric-timing.md").writeText(report.toString()); println(report)
            return
        }
        val config = assertIs<AiResult.Ok<ModelConfig>>(ModelConfig.parse(File("../config/models.json").readText())).value
        val http = HttpClient(CIO) { engine { requestTimeout = 0 }; install(HttpTimeout) { requestTimeoutMillis = 300_000 } }
        val provider = GeminiTranscribeProvider(http, { key }, config.text.candidates)
        report.append("| Song | Lines | Median error | Worst error | Within ${THRESHOLD_SEC} s |\n|---|---|---|---|---|\n")
        for (song in songs) {
            val lines = Lrc.parse(File(song.parentFile, song.nameWithoutExtension + ".lrc").readText())
            val wav = File(out, song.nameWithoutExtension + ".wav")
            if (!BenchIo.ff("-i", song.path, "-ac", "1", "-ar", "16000", "-c:a", "pcm_s16le", wav.path)) { report.append("| ${song.name} | ffmpeg failed | | | |\n"); continue }
            val r = runBlocking(Dispatchers.IO) { provider.transcribe(wav.readBytes(), "my", "audio/wav", lines.map { it.text }) }
            if (r !is AiResult.Ok) { report.append("| ${song.name} | no answer ($r) | | | |\n"); continue }
            val errors = lines.zip(r.value.segments).map { (l, s) -> abs(s.startMs - l.startMs) / 1000.0 }.sorted()
            val median = errors.getOrNull(errors.size / 2) ?: Double.NaN
            val ok = errors.size == lines.size && errors.all { it <= THRESHOLD_SEC }
            report.append("| ${song.name} | ${errors.size} / ${lines.size} | ${f2(median)} s | ${f2(errors.lastOrNull() ?: Double.NaN)} s | ${if (ok) "yes" else "no"} |\n")
        }
        http.close()
        File(out, "lyric-timing.md").writeText(report.toString()); println(report)
    }

    private fun f2(d: Double) = String.format(Locale.ROOT, "%.2f", d)

    companion object {
        /** S7: "good = within ~0.5 s" per line. */
        const val THRESHOLD_SEC = 0.5
    }
}
