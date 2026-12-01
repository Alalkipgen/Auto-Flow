package io.github.alalkipgen.autoflow.ai.bench

import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.media.tool.ToolExec
import io.github.alalkipgen.autoflow.media.tool.ToolRunner
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.File
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO
import kotlin.math.abs

/** Files, ffmpeg and waveform pictures for the live benches (desktop test code only; ffmpeg on PATH or AUTOFLOW_FFMPEG). */
object BenchIo {
    val ffmpeg: String = System.getenv("AUTOFLOW_FFMPEG") ?: "ffmpeg"

    /** Runs ffmpeg with [args]; false when it fails or cannot start. */
    fun ff(vararg args: String): Boolean = runCatching {
        val p = ProcessBuilder(listOf(ffmpeg, "-hide_banner", "-nostdin", "-y") + args).redirectErrorStream(true).start()
        p.inputStream.readBytes()
        p.waitFor(10, TimeUnit.MINUTES) && p.exitValue() == 0
    }.getOrDefault(false)

    fun mp3ToWav(mp3: ByteArray): ByteArray? {
        val dir = kotlin.io.path.createTempDirectory("bench").toFile()
        try {
            val input = File(dir, "a.mp3").apply { writeBytes(mp3) }
            val out = File(dir, "a.wav")
            return if (ff("-i", input.path, "-ac", "1", "-c:a", "pcm_s16le", out.path)) out.readBytes() else null
        } finally { dir.deleteRecursively() }
    }

    /** Mono 8 kHz samples of [file] for the waveform (empty when ffmpeg fails). */
    fun samples(file: File): ShortArray {
        val raw = File(file.parentFile, file.name + ".pcm")
        if (!ff("-i", file.path, "-ac", "1", "-ar", "8000", "-f", "s16le", raw.path)) return ShortArray(0)
        val b = raw.readBytes().also { raw.delete() }
        return ShortArray(b.size / 2) { i -> ((b[2 * i].toInt() and 0xFF) or (b[2 * i + 1].toInt() shl 8)).toShort() }
    }

    /** One PNG: a row per sentence, a column per speed, each cell the take's peak envelope on the same time scale. */
    fun waveforms(cells: List<List<File?>>, out: File, cellW: Int = 220, cellH: Int = 64) {
        val cols = cells.maxOfOrNull { it.size } ?: return
        val data = cells.map { row -> row.map { f -> f?.let(::samples) } }
        val longest = data.flatten().maxOfOrNull { it?.size ?: 0 }?.coerceAtLeast(1) ?: 1
        val img = BufferedImage(cols * cellW, cells.size * cellH, BufferedImage.TYPE_INT_RGB)
        val g = img.createGraphics()
        g.color = Color(18, 20, 28); g.fillRect(0, 0, img.width, img.height)
        data.forEachIndexed { r, row ->
            row.forEachIndexed { c, s ->
                val x0 = c * cellW; val mid = r * cellH + cellH / 2
                g.color = Color(60, 64, 80); g.drawRect(x0, r * cellH, cellW - 1, cellH - 1)
                if (s == null || s.isEmpty()) return@forEachIndexed
                g.color = Color(110, 200, 255)
                val perPx = longest / cellW.toDouble()
                for (x in 0 until cellW) {
                    val from = (x * perPx).toInt(); val to = minOf(s.size, ((x + 1) * perPx).toInt().coerceAtLeast(from + 1))
                    if (from >= s.size) break
                    var peak = 0
                    for (i in from until to) peak = maxOf(peak, abs(s[i].toInt()))
                    val h = (peak / 32768.0 * (cellH / 2 - 2)).toInt()
                    g.drawLine(x0 + x, mid - h, x0 + x, mid + h)
                }
            }
        }
        g.dispose()
        ImageIO.write(img, "png", out)
    }

    /** [ToolRunner] over a plain process (merged output, line by line). */
    val tools = ToolRunner { command, workDir, timeoutMs, _, onLine ->
        val started = System.currentTimeMillis()
        val p = runCatching { ProcessBuilder(command).directory(File(workDir)).redirectErrorStream(true).start() }
            .getOrElse { return@ToolRunner ToolExec.CannotStart(it.message ?: "cannot start") }
        val tail = ArrayDeque<String>()
        p.inputStream.bufferedReader().lineSequence().forEach { line ->
            line.split('\r').forEach { onLine(it); tail.addLast(it); if (tail.size > 20) tail.removeFirst() }
        }
        val done = p.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
        if (!done) p.destroyForcibly()
        ToolExec.Done(if (done) p.exitValue() else -1, "", tail.toList(), System.currentTimeMillis() - started, !done)
    }

    /** The few [FileSystem] calls `AudioMeasure`, `WatchProxy` and `FileUploader` make, on local files. */
    val fs = object : FileSystem {
        override fun exists(path: String) = File(path).exists()
        override fun createDirectories(path: String) { File(path).mkdirs() }
        override fun list(path: String): List<String> = File(path).list()?.toList().orEmpty()
        override fun read(path: String): ByteArray = File(path).readBytes()
        override fun writeDurably(path: String, bytes: ByteArray) = File(path).writeBytes(bytes)
        override fun atomicMove(from: String, to: String) { File(from).renameTo(File(to)) }
        override fun size(path: String): Long = File(path).length()
        override fun readRange(path: String, offset: Long, length: Int): ByteArray = java.io.RandomAccessFile(path, "r").use { f ->
            val n = (f.length() - offset).coerceIn(0, length.toLong()).toInt()
            ByteArray(n).also { f.seek(offset); f.readFully(it) }
        }
    }
}
