package io.github.alalkipgen.autoflow.ai.bench

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.config.ModelConfig
import io.github.alalkipgen.autoflow.ai.config.WatchLevers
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
import kotlin.random.Random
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
 * ledger window by window (D-173), as the ledger job runs it (P13-3a). P13-0b (D-180): two arms with the three levers on
 * (`watch.levers` thinking, repairByKind, edgeByFps) — Arm A at `watch.fps` (1), Arm B at `watch.slowFps` (0.5, the
 * app's slow proxy) — the same film, proxy settings apart from fps, model chain and prompt v1; windows in turn A1, B1,
 * A2, B2 …, each arm with its own upload, ledger and context. AUTOFLOW_BENCH_PART = a or b runs one arm only. Measures
 * the tokens against the estimate and the §9 gate, and compares each ledger with the subtitles alone. Real requests:
 * skipped unless `-PliveAi=true` and GEMINI_API_KEY; the film is AUTOFLOW_WATCH_FILM (AUTOFLOW_WATCH_SRT its subtitles,
 * AUTOFLOW_WATCH_SECONDS only the first part). No request is sent that could pass AUTOFLOW_BENCH_MAX_TOKENS (default
 * 250 000, spec cap 300 000) by the high estimate. Output: `ai/build/watch-bench/` (report, ledgers, upload states); the
 * uploaded files are deleted at the end.
 */
class WatchBenchLiveTest {
    private class Side(val name: String, val fps: Double, val slow: Boolean) {
        var file: io.github.alalkipgen.autoflow.ai.files.RemoteFile? = null
        var proxyBytes = 0L
        var proxyMs = 0L
        var uploadMs = 0L
        var ledger = emptyList<Beat>()
        val runs = mutableListOf<WatchBench.WindowRun>()
    }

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
        val modelsJson = File("../config/models.json").readText()
        val config = assertIs<AiResult.Ok<ModelConfig>>(ModelConfig.parse(modelsJson)).value
        val prices = WatchBench.Prices.parse(modelsJson)
        val tools = ToolsConfig.parse(File("../config/tools.json").readText()).watch
        val out = File("build/watch-bench").absoluteFile.apply { deleteRecursively(); mkdirs() }
        val fullMs = duration(film)
        val durationMs = System.getenv("AUTOFLOW_WATCH_SECONDS")?.toLongOrNull()?.times(1000)?.coerceAtMost(fullMs) ?: fullMs
        val notes = mutableListOf<String>()
        val cap = System.getenv("AUTOFLOW_BENCH_MAX_TOKENS")?.toLongOrNull()?.coerceAtMost(300_000) ?: 250_000
        val candidates = System.getenv("AUTOFLOW_BENCH_MODELS")?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }?.ifEmpty { null } ?: config.text.candidates
        val part = System.getenv("AUTOFLOW_BENCH_PART")?.trim()?.lowercase().orEmpty()
        val sides = listOf(false, true).map { slow -> Side(if (slow) "B" else "A", WatchProxy.fps(tools, slow), slow) }.filter { part !in setOf("a", "b") || it.name.lowercase() == part }
        val levers = WatchLevers(thinking = true, repairByKind = true, edgeByFps = true)
        val watch = config.watch.copy(levers = levers)
        val http = HttpClient(CIO) { engine { requestTimeout = 0 }; install(HttpTimeout) { requestTimeoutMillis = 180_000 } }
        val windows = BeatRules.windows(durationMs)
        val uploader = FileUploader(GeminiFiles(http, { key }), BenchIo.fs, watch)
        fun state(s: Side) = File(out, "upload-${s.name.lowercase()}.json").path
        var spent = 0L
        try {
            runBlocking(Dispatchers.IO) {
                for (s in sides) {
                    var t = System.currentTimeMillis()
                    val proxy = assertIs<WatchProxy.Result.Made>(
                        WatchProxy(BenchIo.tools, BenchIo.ffmpeg, BenchIo.fs).make(film.path, "${film.length()}-$fullMs", fullMs, out.path, tools, slow = s.slow),
                    )
                    s.proxyMs = System.currentTimeMillis() - t
                    s.proxyBytes = proxy.bytes
                    t = System.currentTimeMillis()
                    s.file = assertIs<AiResult.Ok<io.github.alalkipgen.autoflow.ai.files.RemoteFile>>(
                        uploader.ensure(proxy.path, "${film.length()}-$fullMs-${s.fps}", WatchProxy.MIME, state(s)),
                    ).value
                    s.uploadMs = System.currentTimeMillis() - t
                }
                val pass = BeatLedgerPass(GeminiWatchProvider(http, { key }, candidates, mediaResolution = watch.mediaResolution, thinking = watch.thinkingByModel), levers = levers)
                val pacer = RpmPacer(System.getenv("AUTOFLOW_BENCH_RPM")?.toIntOrNull() ?: 4)
                run@ for (w in windows) for (s in sides) {
                    val est = CostEstimate.watch(listOf(w), s.fps, watch.frameTokens, 0, config.cost).highTokens
                    if (spent + est > cap) { notes += "Stopped before Arm ${s.name} part ${w.index + 1}: it could pass the token cap ($cap; $spent used)."; break@run }
                    pacer.pace()
                    val started = System.currentTimeMillis()
                    var capped = false
                    val allow = { _: Int, tokens: Long? -> (spent + (tokens ?: est) + est <= cap).also { if (!it) capped = true } }
                    when (val r = pass.run(s.file!!, w, s.fps, earlier = s.ledger, allow = allow)) {
                        is AiResult.Ok -> {
                            val o = r.value
                            s.ledger = BeatRules.merge(s.ledger, o.beats)
                            val run = WatchBench.window(w, o, System.currentTimeMillis() - started, s.fps, watch.frameTokens, config.cost.audioTokensPerSecond, prices)
                            s.runs += run
                            spent += run.total.takeIf { it > 0 } ?: (est * o.requests)
                            if (o.unresolved.isNotEmpty()) notes += "Arm ${s.name} part ${w.index + 1} left out: ${o.unresolved}"
                            if (o.fixed.isNotEmpty()) notes += "Arm ${s.name} part ${w.index + 1} fixed in code: ${o.fixed}"
                            if (capped) { notes += "Stopped after Arm ${s.name} part ${w.index + 1}: a repair could pass the token cap ($cap)."; break@run }
                        }
                        else -> { notes += "Arm ${s.name} part ${w.index + 1}: no answer ($r)."; spent += est }
                    }
                }
            }
        } finally {
            runBlocking(Dispatchers.IO) {
                sides.filter { it.file != null }.forEach { s ->
                    uploader.release(state(s)).let { if (it !is AiResult.Ok) notes += "Arm ${s.name}'s uploaded file was not deleted ($it); Gemini deletes it after 48 h." }
                }
            }
            http.close()
        }
        notes += "Models tried in order: ${candidates.joinToString()}; thinking asked: ${candidates.joinToString { "$it ${watch.thinkingByModel?.invoke(it)?.label}" }}; " +
            "windows of ${BeatRules.WINDOW_MS / 1000} s with ${BeatRules.OVERLAP_MS / 1000} s overlap, in turn ${sides.joinToString(", ") { "${it.name}1" }} …"
        notes += "Prices: ${prices.source} as of ${prices.asOf} (paid tier; the free tier is free of charge)."
        notes += "Tokens counted against the cap: $spent of $cap."
        notes += "The subtitle comparison counts only what subtitles can show; a blind reading of the ledger against a subtitle-only one is the owner's (optional)."
        val arms = sides.map { s ->
            val watched = windows.filter { w -> s.runs.any { it.index == w.index } }
            File(out, "ledger-${s.name.lowercase()}.json").writeText(Json { prettyPrint = true }.encodeToString(ListSerializer(Beat.serializer()), s.ledger))
            WatchBench.Arm(s.name, s.fps, s.proxyBytes, WatchProxy.estimateBytes(fullMs, tools), s.proxyMs, s.uploadMs,
                ((s.proxyBytes + watch.chunkBytes - 1) / watch.chunkBytes).toInt(), s.runs, CostEstimate.watch(watched, s.fps, watch.frameTokens, s.proxyBytes, config.cost),
                cues?.filter { it.startMs < durationMs }?.let { WatchBench.score(s.ledger, it) }, s.ledger)
        }
        val baseline = File("../docs/perf/watch-bench/ledger.json").takeIf { it.isFile }
            ?.let { Json { ignoreUnknownKeys = true }.decodeFromString(ListSerializer(Beat.serializer()), it.readText()) }
            ?.filter { it.startMs < durationMs }
        val armA = arms.firstOrNull { it.name == "A" }
        val armB = arms.firstOrNull { it.name == "B" }
        if (armA != null && armB != null) {
            val (blind, blindKey) = WatchAgreement.blind(armA.label to armA.ledger, armB.label to armB.ledger, Random(System.nanoTime()))
            File(out, "blind.md").writeText(blind)
            File(out, "blind-key.txt").writeText(blindKey)
            notes += "Blind reading: blind.md (ledgers X and Y in a random order); the key is in blind-key.txt — open it after reading."
        }
        val run = WatchBench.Run(LocalDate.now().toString(), "${film.name} (Tears of Steel, Blender Foundation, CC BY 3.0)", durationMs, arms, notes,
            card = "P13-0b", levers = "thinking, repairs by kind, edge by fps — all on", baseline = baseline)
        val md = WatchBench.markdown(run)
        File(out, "watch-bench.md").writeText(md)
        println(md)
        assertTrue(sides.all { it.ledger.isNotEmpty() }, "no beats: " + notes.joinToString(" "))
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
