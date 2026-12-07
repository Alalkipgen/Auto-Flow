package io.github.alalkipgen.autoflow.ai.bench

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.Usage
import io.github.alalkipgen.autoflow.ai.config.ModelConfig
import io.github.alalkipgen.autoflow.ai.config.WatchThinking
import io.github.alalkipgen.autoflow.ai.gemini.GeminiOcrProvider
import io.github.alalkipgen.autoflow.ai.ocr.SheetOcr
import io.github.alalkipgen.autoflow.core.recap.RpmPacer
import io.github.alalkipgen.autoflow.core.recap.Srt
import io.github.alalkipgen.autoflow.core.recap.SrtCue
import io.github.alalkipgen.autoflow.core.subtitles.OcrCues
import io.github.alalkipgen.autoflow.core.subtitles.OcrDedupe
import io.github.alalkipgen.autoflow.core.subtitles.OcrRead
import io.github.alalkipgen.autoflow.media.ocr.OcrSheets
import io.github.alalkipgen.autoflow.media.render.BurnLength
import io.github.alalkipgen.autoflow.media.render.BurnLook
import io.github.alalkipgen.autoflow.media.render.BurnSize
import io.github.alalkipgen.autoflow.media.render.FontInfo
import io.github.alalkipgen.autoflow.media.render.RenderCompiler
import io.github.alalkipgen.autoflow.media.render.SubtitleBurn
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

/**
 * Burned-in subtitles bench (`docs/perf/ocr-subtitles.md`): *Tears of Steel* (CC BY 3.0) with its English `.srt` burned in by
 * our own [SubtitleBurn] (the app's default Clean look, Medium size, every cue whole), so the `.srt` is the ground
 * truth → [OcrSheets] (2 fps, bottom 32 %, 10 strips a sheet) → [SheetOcr] one request per sheet → [OcrCues]. 1 fps is
 * the same readings, every other one, so it costs nothing more. Scored by [OcrBench] against the criteria fixed before
 * the run. Real requests: skipped unless `-PliveAi=true` and GEMINI_API_KEY; the film is AUTOFLOW_WATCH_FILM and its
 * subtitles AUTOFLOW_WATCH_SRT (the live workflow downloads both; AUTOFLOW_OCR_SRT, if set, is read instead — the on-device OCR gate's zh), AUTOFLOW_OCR_SECONDS the part read (570 s: every
 * subtitle). No request is sent that could pass AUTOFLOW_BENCH_MAX_TOKENS (250 000, spec cap 300 000). Output:
 * `ai/build/ocr-subtitles/` (report, both `.srt`, every reading, a few sheets).
 */
class OcrSubtitlesLiveTest {
    @Test
    fun ocrSubtitles() {
        val key = System.getenv("GEMINI_API_KEY")
        if (System.getProperty("autoflow.liveAi") != "true" || key.isNullOrBlank()) {
            println("OcrSubtitlesLiveTest skipped (run with -PliveAi=true and GEMINI_API_KEY)")
            return
        }
        val film = File(System.getenv("AUTOFLOW_WATCH_FILM") ?: error("Set AUTOFLOW_WATCH_FILM")).absoluteFile
        val srt = File(System.getenv("AUTOFLOW_OCR_SRT") ?: System.getenv("AUTOFLOW_WATCH_SRT") ?: error("Set AUTOFLOW_WATCH_SRT")).absoluteFile
        check(film.isFile && srt.isFile) { "No film or subtitles at $film / $srt" }
        val modelsJson = File("../config/models.json").readText()
        val config = assertIs<AiResult.Ok<ModelConfig>>(ModelConfig.parse(modelsJson)).value
        val prices = WatchBench.Prices.parse(modelsJson)
        val out = File("build/ocr-subtitles").absoluteFile.apply { deleteRecursively(); mkdirs() }
        val (fullMs, size) = probe(film)
        val durationMs = minOf(fullMs, (System.getenv("AUTOFLOW_OCR_SECONDS")?.toLongOrNull() ?: 570L) * 1000)
        val truth = Srt.parse(srt.readText()).filter { it.startMs < durationMs }
            .map { it.copy(endMs = minOf(it.endMs, durationMs), text = OcrBench.plain(it.text)) }.filter { it.text.isNotBlank() }
        val cap = System.getenv("AUTOFLOW_BENCH_MAX_TOKENS")?.toLongOrNull()?.coerceAtMost(300_000) ?: 250_000
        val candidates = System.getenv("AUTOFLOW_BENCH_MODELS")?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }?.ifEmpty { null } ?: config.text.candidates
        val notes = mutableListOf<String>()

        // The burn: the app's own .ass and command, a TrueType font of this machine. On-device OCR gate: AUTOFLOW_OCR_BURNED = a
        // film already burned the same way (`:platform` `OnDeviceOcrBenchTest`'s zh burn), so both engines read one file.
        val given = System.getenv("AUTOFLOW_OCR_BURNED")?.let(::File)?.absoluteFile?.also { check(it.isFile) { "No burned film at $it" } }
        val burned = given ?: File(out, "burned.mp4")
        val burnedWith = if (given != null) "the given burn ${given.path}" else {
            val font = fonts().firstOrNull { FontInfo.parse(it.readBytes()) != null } ?: error("no TrueType font for the burn")
            val info = FontInfo.parse(font.readBytes())!!
            val burnDir = File(out, "burn").apply { mkdirs() }
            File(burnDir, "fonts").mkdirs(); font.copyTo(File(burnDir, "fonts/${font.name}"))
            val ass = File(burnDir, "tos.ass").apply { writeText(SubtitleBurn.ass(truth, size.first, size.second, info.family, BurnLook.CLEAN, BurnSize.MEDIUM, BurnLength.LONG, info.assScale)) }
            val burnArgs = SubtitleBurn.args(film.path, ass.path, File(burnDir, "fonts").path, "pcm", "veryfast", 20)
            ff(burnArgs.take(2) + listOf("-t", RenderCompiler.sec(durationMs)) + burnArgs.drop(2).dropLast(1) + burned.path)
            "${info.family} (${font.name})"
        }
        val sheets = OcrSheets()
        val sheetDir = File(out, "sheets").apply { mkdirs() }
        // The app's scan and dedupe — only the first strip of each run is sent (AUTOFLOW_OCR_DEDUPE=off: every strip).
        val strips = ((durationMs * sheets.fps + 999) / 1000).toInt()
        val dedupe = System.getenv("AUTOFLOW_OCR_DEDUPE") != "off"
        val (reps, faint) = if (!dedupe) (0 until strips).toList() to emptySet() else {
            val (w, h) = OcrDedupe.size(size.first, size.second, sheets.bottomShare)
            val gray = File(out, "scan.gray")
            ff(sheets.scanArgs(burned.path, 0, durationMs, w, h, gray.path))
            val bytes = gray.readBytes().also { gray.delete() }
            val d = OcrDedupe(w, h)
            val got = bytes.size / (w * h)
            for (i in 0 until strips) d.add(bytes, minOf(i, got - 1) * w * h)
            d.reps to d.faint.toSet()
        }
        val withoutDedupe = sheets.sheets(durationMs)
        notes += "Burned with $burnedWith, Clean look, Medium size; ${truth.size} subtitles in the first ${durationMs / 1000} s; " +
            "$strips strips at ${sheets.fps} fps (${sheets.width} px wide, bottom ${(sheets.bottomShare * 100).toInt()} %), ${sheets.rows} a sheet; " +
            (if (dedupe) "Changed-strips dedupe: ${reps.size} strips to read (${reps.size * 100 / strips} %), ≈ ${(reps.size + sheets.rows - 1) / sheets.rows} sheets instead of $withoutDedupe." else "no dedupe.")

        val http = HttpClient(CIO) { engine { requestTimeout = 0 }; install(HttpTimeout) { requestTimeoutMillis = 180_000 } }
        val thinking = { model: String -> WatchThinking.parse(config.watch.thinking[model]) }
        val ocr = SheetOcr(GeminiOcrProvider(http, { key }, candidates, thinking = thinking))
        val pacer = RpmPacer(System.getenv("AUTOFLOW_BENCH_RPM")?.toIntOrNull() ?: 8)
        val read = sortedMapOf<Int, String>()
        val tried = mutableSetOf<Int>()
        var all = !dedupe
        val usages = mutableListOf<Usage>()
        var spent = 0L
        var requests = 0
        var sent = 0
        var unresolved = 0
        var high = 4_000L // a sheet's tokens before any answer; then 1.5 × the most a sheet took
        var most = 0L
        var stopped = false
        try {
            runBlocking(Dispatchers.IO) {
                var k = 0
                while (true) {
                    val group = (if (all) (0 until strips).toList() else reps).filter { it !in tried }.take(sheets.rows)
                    if (group.isEmpty()) break
                    if (spent + high > cap) { notes += "Stopped before sheet ${k + 1}: it could pass the token cap ($cap; $spent used)."; stopped = true; break }
                    val f = File(sheetDir, "%04d.jpg".format(k + 1))
                    val first = group.first()
                    ff(sheets.args(burned.path, first * sheets.stepMs, (group.last() - first + 1) * sheets.stepMs, f.path, group.map { it - first }))
                    tried += group
                    pacer.pace()
                    sent++
                    k++
                    when (val r = ocr.read(f.readBytes(), sheets.rows)) {
                        is AiResult.Ok -> {
                            val o = r.value
                            requests += o.requests
                            unresolved += o.unresolved.size
                            o.usage?.let { u -> usages += u }
                            val tokens = o.usage?.let { (it.promptTokens ?: 0) + (it.outputTokens ?: 0) + (it.thoughtTokens ?: 0) }?.toLong() ?: (high * o.requests)
                            spent += tokens
                            most = maxOf(most, tokens)
                            high = maxOf(1_000L, most * 3 / 2)
                            if (o.unresolved.isNotEmpty()) notes += "Sheet $k: strips ${o.unresolved.keys.sorted()} not read (${o.unresolved.values.first()})."
                            group.forEachIndexed { i, strip -> o.texts[i + 1]?.let { read[strip] = it } }
                            if (!all && group.any { it in faint && !read[it].isNullOrBlank() }) { all = true; notes += "Sheet $k: text where the scan saw none — every strip read from here." }
                        }
                        else -> { notes += "Sheet $k: no answer ($r)."; spent += high; requests++ }
                    }
                }
            }
        } finally {
            http.close()
        }

        // Each strip not sent takes the reading of its run's first strip, as in the app.
        var run = -1
        var r = 0
        val reads = (0 until strips).mapNotNull { n ->
            while (r < reps.size && reps[r] <= n) run = reps[r++]
            (read[n] ?: if (n in tried || all) null else read[run])?.let { OcrRead(n * sheets.stepMs, it) }
        }
        val files = sheetDir.listFiles()!!.filter { it.name.endsWith(".jpg") }.sortedBy { it.name }
        val cues2 = OcrCues.cues(reads, sheets.stepMs)
        val cues1 = OcrCues.cues(reads.filter { (it.atMs / sheets.stepMs) % 2 == 0L }, sheets.stepMs * 2)
        // Stopped early: only the subtitles that start inside the part read are scored.
        val readUntil = (reads.maxOfOrNull { it.atMs } ?: 0L) + sheets.stepMs
        val scored = if (stopped) truth.filter { it.startMs < readUntil }.also { notes += "Scored ${it.size} of ${truth.size} subtitles (those starting before ${readUntil / 1000} s)." } else truth
        val score2 = OcrBench.score(scored, cues2)
        val score1 = OcrBench.score(scored, cues1)
        val decision = OcrBench.decide(mapOf(2.0 to score2, 1.0 to score1))
        val prompt = usages.sumOf { it.promptTokens ?: 0 }
        val output = usages.sumOf { it.outputTokens ?: 0 }
        val thought = usages.sumOf { it.thoughtTokens ?: 0 }
        val usd = usages.map { prices.usd(it) }
        val per10 = 600_000.0 / durationMs
        File(out, "ocr-2fps.srt").writeText(Srt.write(cues2))
        File(out, "ocr-1fps.srt").writeText(Srt.write(cues1))
        File(out, "reads.csv").writeText("ms,text\n" + reads.sortedBy { it.atMs }.joinToString("") { "${it.atMs},\"${it.text.replace("\"", "\"\"").replace("\n", "\\n")}\"\n" })
        files.take(3).forEach { it.copyTo(File(out, "sample-${it.name}"), overwrite = true) }
        val md = buildString {
            append("# Burned-in subtitle OCR bench — ").append(LocalDate.now()).append("\n\n")
            append(film.name).append(" (Tears of Steel, Blender Foundation, CC BY 3.0), the first ")
            append(durationMs / 1000).append(" s, its subtitles (").append(srt.name).append(") burned in by `SubtitleBurn`; 1 fps = every other 2 fps reading.\n\n")
            append(OcrBench.HEADER).append('\n').append(OcrBench.row(2.0, score2)).append('\n').append(OcrBench.row(1.0, score1)).append("\n\n")
            append("Requests: ").append(requests).append(" (").append(sent).append(" sheets — ").append(withoutDedupe).append(" without the dedupe; repairs ").append(requests - sent).append("); strips not read: ").append(unresolved).append(".\n")
            append("Tokens: prompt ").append(prompt).append(", output ").append(output).append(", thinking ").append(thought).append(" — ")
            append((prompt + output + thought).toLong()).append(" counted against the ").append(cap).append(" cap; ≈ ").append(((prompt + output + thought) * per10).toLong()).append(" per 10 min of video.\n")
            if (usd.none { it == null }) append("Price (paid tier, ").append(prices.source).append(" as of ").append(prices.asOf).append("): USD ")
                .append("%.4f".format(usd.sumOf { it ?: 0.0 })).append(" — ≈ USD ").append("%.4f".format(usd.sumOf { it ?: 0.0 } * per10)).append(" per 10 min.\n")
            append("Models tried in order: ").append(candidates.joinToString()).append("; models that answered: ").append(usages.groupingBy { it.model }.eachCount()).append("; thinking asked: ")
            append(candidates.joinToString { "$it ${thinking(it).label}" }).append(".\n\n")
            append("**Decision rule:** the app reads at the lowest rate that passes every criterion; none → Gemini reads the strips. Result: ")
            append(decision?.let { "**${it.toLong()} fps passes** → the app reads at ${it.toLong()} fps." } ?: "**no rate passes** → the feature is not offered.").append("\n\n")
            listOf(2.0 to score2, 1.0 to score1).forEach { (fps, s) ->
                append("## ").append(fps.toLong()).append(" fps — subtitles not found (").append(s.missed.size).append(")\n\n")
                s.missed.forEach { append("- ").append(Srt.stamp(it.startMs)).append(' ').append(it.text.replace("\n", " / ")).append('\n') }
                append("\n## ").append(fps.toLong()).append(" fps — cues that are no subtitle (").append(s.extra.size).append(")\n\n")
                s.extra.forEach { append("- ").append(Srt.stamp(it.startMs)).append(' ').append(it.text.replace("\n", " / ")).append('\n') }
                append('\n')
            }
            append("## Notes\n\n"); notes.forEach { append("- ").append(it).append('\n') }
        }
        File(out, "ocr-subtitles.md").writeText(md)
        // What `OcrGateLiveTest` needs to know about this pass.
        File(out, "run.json").writeText("{\"sheets\":$sent,\"noAnswer\":${notes.count { "no answer" in it }},\"stopped\":$stopped,\"requests\":$requests,\"tokens\":${prompt + output + thought}}")
        println(md)
        assertTrue(reads.any { it.text.isNotEmpty() }, "nothing read: " + notes.joinToString(" "))
    }

    private fun fonts(): List<File> = listOf("/usr/share/fonts", "/usr/local/share/fonts", "C:/Windows/Fonts").map(::File).filter { it.isDirectory }
        .flatMap { d -> d.walkTopDown().filter { it.isFile && it.name.endsWith(".ttf", true) }.toList() }
        .sortedBy { f -> listOf("DejaVuSans.ttf", "LiberationSans-Regular.ttf", "arial.ttf").indexOf(f.name).let { if (it < 0) 99 else it } }

    private fun ff(args: List<String>) {
        val p = ProcessBuilder(listOf(BenchIo.ffmpeg, "-hide_banner") + args).redirectErrorStream(true).start()
        val text = p.inputStream.bufferedReader().readText()
        check(p.waitFor() == 0) { "ffmpeg failed: ${text.takeLast(1500)}" }
    }

    /** The film's length and picture size from ffmpeg's `Duration:` and video stream lines. */
    private fun probe(film: File): Pair<Long, Pair<Int, Int>> {
        val p = ProcessBuilder(BenchIo.ffmpeg, "-hide_banner", "-i", film.path).redirectErrorStream(true).start()
        val text = p.inputStream.bufferedReader().readText()
        p.waitFor()
        val d = Regex("""Duration: (\d+):(\d+):(\d+)\.(\d+)""").find(text) ?: error("no duration in: ${text.take(400)}")
        val (h, mi, s, f) = d.destructured
        val v = Regex("""Video: .*?, (\d{2,5})x(\d{2,5})""").find(text) ?: error("no picture size in: ${text.take(600)}")
        return (((h.toLong() * 60 + mi.toLong()) * 60 + s.toLong()) * 1000 + f.padEnd(3, '0').take(3).toLong()) to
            (v.groupValues[1].toInt() to v.groupValues[2].toInt())
    }
}
