package io.github.alalkipgen.autoflow.platform

import io.github.alalkipgen.autoflow.core.ondevice.RgbImage
import io.github.alalkipgen.autoflow.core.recap.Srt
import io.github.alalkipgen.autoflow.core.subtitles.OcrDedupe
import io.github.alalkipgen.autoflow.media.ocr.OcrSheets
import io.github.alalkipgen.autoflow.media.render.BurnLook
import io.github.alalkipgen.autoflow.media.render.BurnSize
import io.github.alalkipgen.autoflow.media.render.FontInfo
import io.github.alalkipgen.autoflow.media.render.RenderCompiler
import io.github.alalkipgen.autoflow.media.render.SubtitleBurn
import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * G-OCR, the on-device half (Phase 15 F4c, criteria in `docs/perf/ocr-on-device.md`, fixed before the run). No key, no
 * request. Skipped unless AUTOFLOW_ON_DEVICE_MODELS, AUTOFLOW_WATCH_FILM, AUTOFLOW_WATCH_SRT (en), AUTOFLOW_OCR_ZH_SRT
 * and AUTOFLOW_OCR_ZH_FONT are set (the live workflow's `ocr-bench` suite sets them). Per language: the film's first
 * AUTOFLOW_OCR_SECONDS (570) with the `.srt` burned in as `OcrSubtitlesLiveTest` does (Clean, Medium, every cue whole,
 * x264 CRF 20) → the app's C-1 scan (`OcrDedupe`) → `PaddleOcr` reads the first strip of each run at the film's width
 * (every strip after the blind fallback) → each strip takes its run's reading. Output `platform/build/ocr-bench/<lang>/`
 * (`burned.mp4`, `reads.csv`, `run.json`); `:ai` `OcrGateLiveTest` scores and judges, after Gemini reads the zh burn.
 */
class OnDeviceOcrBenchTest {
    @Test
    fun onDeviceOcrBench() {
        val env = listOf("AUTOFLOW_ON_DEVICE_MODELS", "AUTOFLOW_WATCH_FILM", "AUTOFLOW_WATCH_SRT", "AUTOFLOW_OCR_ZH_SRT", "AUTOFLOW_OCR_ZH_FONT").associateWith { System.getenv(it)?.let(::File) }
        if (env.values.any { it?.exists() != true }) { println("OnDeviceOcrBench skipped (set ${env.keys.joinToString()})"); return }
        val models = env.getValue("AUTOFLOW_ON_DEVICE_MODELS")!!
        val film = env.getValue("AUTOFLOW_WATCH_FILM")!!.absoluteFile
        val out = File("build/ocr-bench").absoluteFile.apply { deleteRecursively(); mkdirs() }
        val ocr = PaddleOcr(File(models, "ppocrv5_det.onnx").path, File(models, "ppocrv5_rec.onnx").path, File(models, "ppocrv5_dict.txt").path)
        val (fullMs, size) = probe(film)
        val durationMs = minOf(fullMs, (System.getenv("AUTOFLOW_OCR_SECONDS")?.toLongOrNull() ?: 570L) * 1000)
        val en = fonts().firstOrNull { FontInfo.parse(it.readBytes()) != null } ?: error("no TrueType font for the burn")
        try {
            for ((lang, srt, font) in listOf(Triple("en", env.getValue("AUTOFLOW_WATCH_SRT")!!, en), Triple("zh", env.getValue("AUTOFLOW_OCR_ZH_SRT")!!, env.getValue("AUTOFLOW_OCR_ZH_FONT")!!))) {
                val dir = File(out, lang).apply { mkdirs() }
                val info = FontInfo.parse(font.readBytes()) ?: error("${font.name}: not a font the burn reads")
                val truth = Srt.parse(srt.readText()).filter { it.startMs < durationMs }
                    .map { it.copy(endMs = minOf(it.endMs, durationMs), text = plain(it.text)) }.filter { it.text.isNotBlank() }
                File(dir, "fonts").mkdirs(); font.copyTo(File(dir, "fonts/${font.name}"), overwrite = true)
                val ass = File(dir, "burn.ass").apply { writeText(SubtitleBurn.ass(truth, size.first, size.second, info.family, BurnLook.CLEAN, BurnSize.MEDIUM, 42, info.assScale)) }
                val burned = File(dir, "burned.mp4")
                val burnArgs = SubtitleBurn.args(film.path, ass.path, File(dir, "fonts").path, "pcm", "veryfast", 20)
                ff(burnArgs.take(2) + listOf("-t", RenderCompiler.sec(durationMs)) + burnArgs.drop(2).dropLast(1) + burned.path)

                val sheets = OcrSheets()
                val strips = ((durationMs * sheets.fps + 999) / 1000).toInt()
                val t0 = System.nanoTime()
                val (sw, sh) = OcrDedupe.size(size.first, size.second, sheets.bottomShare)
                val gray = File(dir, "scan.gray")
                ff(sheets.scanArgs(burned.path, 0, durationMs, sw, sh, gray.path))
                val d = OcrDedupe(sw, sh)
                gray.readBytes().also { gray.delete() }.let { b -> val got = b.size / (sw * sh); for (i in 0 until strips) d.add(b, minOf(i, got - 1) * sw * sh) }
                val reps = d.reps.toSet()
                val faint = d.faint.toSet()
                val scanMs = (System.nanoTime() - t0) / 1_000_000

                // The band at the film's width, as RGB, every strip streamed; only the picked ones are read.
                val w = size.first
                val h = (size.second * sheets.bottomShare).toInt() / 2 * 2
                val p = ProcessBuilder(listOf(ffmpeg, "-hide_banner", "-loglevel", "error", "-nostdin", "-t", RenderCompiler.sec(durationMs), "-i", burned.path,
                    "-an", "-sn", "-vf", sheets.scanFilter(w, h).replace("format=gray", "format=rgb24"), "-f", "rawvideo", "-")).redirectError(ProcessBuilder.Redirect.INHERIT).start()
                val read = sortedMapOf<Int, String>()
                var all = false
                var fallbackAt: Int? = null
                val t1 = System.nanoTime()
                DataInputStream(p.inputStream.buffered(1 shl 20)).use { input ->
                    val frame = ByteArray(w * h * 3)
                    for (n in 0 until strips) {
                        try { input.readFully(frame) } catch (_: EOFException) { break }
                        if (!all && n !in reps) continue
                        val text = runBlocking { ocr.read(RgbImage(w, h, frame.copyOf())) }
                        read[n] = text
                        if (!all && n in faint && text.isNotBlank()) { all = true; fallbackAt = n }
                    }
                }
                check(p.waitFor() == 0) { "ffmpeg could not give the strips" }
                val readMs = (System.nanoTime() - t1) / 1_000_000
                var run = -1
                var r = 0
                val repList = d.reps
                val lines = (0 until strips).mapNotNull { n ->
                    while (r < repList.size && repList[r] <= n) run = repList[r++]
                    (read[n] ?: read[run])?.let { "${n * sheets.stepMs},\"${it.replace("\"", "\"\"").replace("\n", "\\n")}\"" }
                }
                File(dir, "reads.csv").writeText("ms,text\n" + lines.joinToString("") { "$it\n" })
                val report = buildJsonObject {
                    put("lang", lang); put("font", "${info.family} (${font.name})"); put("subtitles", truth.size); put("durationMs", durationMs); put("strips", strips)
                    put("stripsRead", read.size); put("band", "${w}x$h"); put("fallbackAtStrip", fallbackAt ?: -1)
                    put("scanMs", scanMs); put("readMs", readMs); put("per10MinSeconds", (scanMs + readMs) * 600_000.0 / durationMs / 1000)
                    put("threads", SherpaSpeech.defaultThreads()); put("cores", Runtime.getRuntime().availableProcessors())
                    put("peakRssMb", runCatching { File("/proc/self/status").readLines().first { it.startsWith("VmHWM:") }.filter(Char::isDigit).toLong() / 1024 }.getOrDefault(-1L))
                }
                File(dir, "run.json").writeText(report.toString())
                println("on-device ocr $lang: $report")
                assertTrue(read.values.any { it.isNotBlank() }, "$lang: nothing read")
            }
        } finally {
            ocr.close()
        }
    }

    private companion object {
        val ffmpeg: String = System.getenv("AUTOFLOW_FFMPEG") ?: "ffmpeg"

        /** `.srt` text as shown on screen (as `OcrBench.plain`): tags like `<i>` and `{\an8}` removed. */
        fun plain(text: String): String = text.replace(Regex("<[^>]*>|\\{[^}]*}"), "").lines().map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n")

        fun ff(args: List<String>) {
            val p = ProcessBuilder(listOf(ffmpeg, "-hide_banner") + args).redirectErrorStream(true).start()
            val text = p.inputStream.bufferedReader().readText()
            check(p.waitFor() == 0) { "ffmpeg failed: ${text.takeLast(1500)}" }
        }

        /** The film's length and picture size (as `OcrSubtitlesLiveTest`). */
        fun probe(film: File): Pair<Long, Pair<Int, Int>> {
            val p = ProcessBuilder(ffmpeg, "-hide_banner", "-i", film.path).redirectErrorStream(true).start()
            val text = p.inputStream.bufferedReader().readText()
            p.waitFor()
            val (hh, mi, s, f) = (Regex("""Duration: (\d+):(\d+):(\d+)\.(\d+)""").find(text) ?: error("no duration in: ${text.take(400)}")).destructured
            val v = Regex("""Video: .*?, (\d{2,5})x(\d{2,5})""").find(text) ?: error("no picture size in: ${text.take(600)}")
            return (((hh.toLong() * 60 + mi.toLong()) * 60 + s.toLong()) * 1000 + f.padEnd(3, '0').take(3).toLong()) to (v.groupValues[1].toInt() to v.groupValues[2].toInt())
        }

        /** The burn font `OcrSubtitlesLiveTest` picks for English. */
        fun fonts(): List<File> = listOf("/usr/share/fonts", "/usr/local/share/fonts", "C:/Windows/Fonts").map(::File).filter { it.isDirectory }
            .flatMap { d -> d.walkTopDown().filter { it.isFile && it.name.endsWith(".ttf", true) }.toList() }
            .sortedBy { f -> listOf("DejaVuSans.ttf", "LiberationSans-Regular.ttf", "arial.ttf").indexOf(f.name).let { if (it < 0) 99 else it } }
    }
}
