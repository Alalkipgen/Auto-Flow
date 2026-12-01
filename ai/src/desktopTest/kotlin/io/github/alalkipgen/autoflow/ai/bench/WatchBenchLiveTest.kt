package io.github.alalkipgen.autoflow.ai.bench

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.config.ModelConfig
import io.github.alalkipgen.autoflow.ai.files.FileUploader
import io.github.alalkipgen.autoflow.ai.gemini.GeminiFiles
import io.github.alalkipgen.autoflow.ai.gemini.GeminiWatchProvider
import io.github.alalkipgen.autoflow.ai.usage.CostEstimate
import io.github.alalkipgen.autoflow.ai.watch.BeatLedgerPass
import io.github.alalkipgen.autoflow.core.config.ToolsConfig
import io.github.alalkipgen.autoflow.core.recap.RpmPacer
import io.github.alalkipgen.autoflow.core.recap.Srt
import io.github.alalkipgen.autoflow.core.watch.Beat
import io.github.alalkipgen.autoflow.core.watch.BeatRules
import io.github.alalkipgen.autoflow.media.watch.WatchProxy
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
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * Watch bench (P13-0, next-level §9): a freely licensed film with dialogue (the workflow downloads Blender's *Tears of
 * Steel*, CC BY 3.0, and its English subtitles) → the Watch Mode proxy (D-171) → one resumable upload (D-172) → the beat
 * ledger window by window (D-173), as the ledger job will run it (P13-3a). Measures the tokens against the estimate and
 * the §9 gate, and compares the ledger with the subtitles alone. Real requests: skipped unless `-PliveAi=true` and
 * GEMINI_API_KEY; the film is AUTOFLOW_WATCH_FILM (AUTOFLOW_WATCH_SRT its subtitles, AUTOFLOW_WATCH_SECONDS only the
 * first part). Tokens are counted against AUTOFLOW_BENCH_MAX_TOKENS (default 250 000, spec cap 300 000).
 * Output: `ai/build/watch-bench/` (report, ledger, upload state); the uploaded file is deleted at the end.
 */
class WatchBenchLiveTest {
    @Test
    fun watchBench() {
        val key = System.getenv("GEMINI_API_KEY")
        if (System.getProperty("autoflow.liveAi") != "true" || key.isNullOrBlank()) {
            println("WatchBenchLiveTest skipped (run with -PliveAi=true and GEMINI_API_KEY)")
            return
        }
        val film = File(System.getenv("AUTOFLOW_WATCH_FILM") ?: error("Set AUTOFLOW_WATCH_FILM (the live workflow downloads Tears of Steel)")).absoluteFile
        check(film.isFile) { "No film at $film" }
        val cues = System.getenv("AUTOFLOW_WATCH_SRT")?.let(::File)?.takeIf { it.isFile }?.let { Srt.parse(it.readText()) }
        val config = assertIs<AiResult.Ok<ModelConfig>>(ModelConfig.parse(File("../config/models.json").readText())).value
        val tools = ToolsConfig.parse(File("../config/tools.json").readText()).watch
        val out = File("build/watch-bench").absoluteFile.apply { deleteRecursively(); mkdirs() }
        val fullMs = duration(film)
        val durationMs = System.getenv("AUTOFLOW_WATCH_SECONDS")?.toLongOrNull()?.times(1000)?.coerceAtMost(fullMs) ?: fullMs
        val notes = mutableListOf<String>()
        val cap = System.getenv("AUTOFLOW_BENCH_MAX_TOKENS")?.toLongOrNull()?.coerceAtMost(300_000) ?: 250_000
        val candidates = System.getenv("AUTOFLOW_BENCH_MODELS")?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }?.ifEmpty { null } ?: config.text.candidates
        val http = HttpClient(CIO) { engine { requestTimeout = 0 }; install(HttpTimeout) { requestTimeoutMillis = 180_000 } }
        val windows = BeatRules.windows(durationMs)
        val runs = mutableListOf<WatchBench.WindowRun>()
        var ledger = emptyList<Beat>()
        var proxyBytes = 0L
        var proxyMs = 0L
        var uploadMs = 0L
        val state = File(out, "upload.json").path
        val uploader = FileUploader(GeminiFiles(http, { key }), BenchIo.fs, config.watch)
        try {
            runBlocking(Dispatchers.IO) {
                var t = System.currentTimeMillis()
                val proxy = assertIs<WatchProxy.Result.Made>(
                    WatchProxy(BenchIo.tools, BenchIo.ffmpeg, BenchIo.fs).make(film.path, "${film.length()}-$fullMs", fullMs, out.path, tools),
                )
                proxyMs = System.currentTimeMillis() - t
                proxyBytes = proxy.bytes
                t = System.currentTimeMillis()
                val file = assertIs<AiResult.Ok<io.github.alalkipgen.autoflow.ai.files.RemoteFile>>(
                    uploader.ensure(proxy.path, "${film.length()}-$fullMs", WatchProxy.MIME, state),
                ).value
                uploadMs = System.currentTimeMillis() - t
                val pass = BeatLedgerPass(GeminiWatchProvider(http, { key }, candidates, mediaResolution = config.watch.mediaResolution))
                val pacer = RpmPacer(System.getenv("AUTOFLOW_BENCH_RPM")?.toIntOrNull() ?: 4)
                var spent = 0L
                for (w in windows) {
                    val est = CostEstimate.watch(listOf(w), tools.fps, config.watch.frameTokens, 0, config.cost).highTokens
                    if (spent + est * 3 > cap) { notes += "Stopped before part ${w.index + 1}: the token cap ($cap) was near."; break }
                    pacer.pace()
                    val started = System.currentTimeMillis()
                    when (val r = pass.run(file, w, tools.fps, earlier = ledger)) {
                        is AiResult.Ok -> {
                            val u = r.value.usage
                            ledger = BeatRules.merge(ledger, r.value.beats)
                            val run = WatchBench.WindowRun(w.index, w.startMs, w.endMs, r.value.beats.size, r.value.unresolved.size, r.value.requests,
                                (u?.promptTokens ?: 0).toLong(), (u?.outputTokens ?: 0).toLong(), (u?.thoughtTokens ?: 0).toLong(), u?.model.orEmpty(),
                                System.currentTimeMillis() - started, r.value.shifted)
                            runs += run
                            spent += run.total.takeIf { it > 0 } ?: (est * r.value.requests)
                            if (r.value.unresolved.isNotEmpty()) notes += "Part ${w.index + 1} left out: ${r.value.unresolved}"
                        }
                        else -> { notes += "Part ${w.index + 1}: no answer ($r)."; spent += est }
                    }
                }
            }
        } finally {
            runBlocking(Dispatchers.IO) { uploader.release(state).let { if (it !is AiResult.Ok) notes += "The uploaded file was not deleted ($it); Gemini deletes it after 48 h." } }
            http.close()
        }
        val watched = windows.take(runs.size)
        val estimate = CostEstimate.watch(watched, tools.fps, config.watch.frameTokens, proxyBytes, config.cost)
        notes += "Models tried in order: ${candidates.joinToString()}; windows of ${BeatRules.WINDOW_MS / 1000} s with ${BeatRules.OVERLAP_MS / 1000} s overlap."
        notes += "The subtitle comparison counts only what subtitles can show; a blind reading of the ledger against a subtitle-only one is the owner's (optional)."
        val chunks = ((proxyBytes + config.watch.chunkBytes - 1) / config.watch.chunkBytes).toInt()
        val run = WatchBench.Run(LocalDate.now().toString(), "${film.name} (Tears of Steel, Blender Foundation, CC BY 3.0)", durationMs, proxyBytes,
            WatchProxy.estimateBytes(fullMs, tools), proxyMs, uploadMs, chunks, runs, estimate, cues?.filter { it.startMs < durationMs }?.let { WatchBench.score(ledger, it) },
            ledger, notes)
        File(out, "ledger.json").writeText(Json { prettyPrint = true }.encodeToString(ListSerializer(Beat.serializer()), ledger))
        val md = WatchBench.markdown(run)
        File(out, "watch-bench.md").writeText(md)
        println(md)
        assertTrue(ledger.isNotEmpty(), "no beats: " + notes.joinToString(" "))
    }

    /** The film's length from ffmpeg's `Duration:` line. */
    private fun duration(film: File): Long {
        val p = ProcessBuilder(BenchIo.ffmpeg, "-hide_banner", "-i", film.path).redirectErrorStream(true).start()
        val text = p.inputStream.bufferedReader().readText()
        p.waitFor()
        val m = Regex("""Duration: (\d+):(\d+):(\d+)\.(\d+)""").find(text) ?: error("no duration in: ${text.take(400)}")
        val (h, mi, s, f) = m.destructured
        return ((h.toLong() * 60 + mi.toLong()) * 60 + s.toLong()) * 1000 + (f.padEnd(3, '0').take(3).toLong())
    }
}
