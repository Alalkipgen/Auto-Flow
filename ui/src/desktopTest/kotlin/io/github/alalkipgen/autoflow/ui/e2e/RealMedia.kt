package io.github.alalkipgen.autoflow.ui.e2e

import io.github.alalkipgen.autoflow.media.tool.ToolExec
import io.github.alalkipgen.autoflow.media.tool.ToolRunner
import io.github.alalkipgen.autoflow.platform.ProcessRunner
import io.github.alalkipgen.autoflow.platform.ToolLocator
import java.io.File
import java.util.Base64
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * What every desktop end-to-end test shares — the real ffmpeg / ffprobe (or a skip,
 * which `AUTOFLOW_EXPECT_FFMPEG=1` on CI turns into a failure), the desktop tool runner, and checks of the file that
 * was made, read back with ffprobe. No network, no key: the AI is faked in each test.
 */
object RealMedia {
    private fun works(bin: String) = runCatching {
        val p = ProcessBuilder(bin, "-hide_banner", "-version").redirectErrorStream(true).start()
        p.inputStream.readAllBytes(); p.waitFor(30, TimeUnit.SECONDS) && p.exitValue() == 0
    }.getOrDefault(false)

    val ffmpeg: String? by lazy { listOfNotNull(System.getenv("AUTOFLOW_FFMPEG"), "ffmpeg").firstOrNull(::works) }
    val ffprobe: String? by lazy {
        listOfNotNull(System.getenv("AUTOFLOW_FFPROBE"), ffmpeg?.let { File(File(it).parentFile ?: File("."), "ffprobe").path }, "ffprobe")
            .firstOrNull(::works)
    }

    /** True when both tools run here; otherwise the test is skipped (shown as skipped, not passed) and CI with `AUTOFLOW_EXPECT_FFMPEG=1` fails instead. */
    fun available(test: String): Boolean {
        if (ffmpeg != null && ffprobe != null) return true
        if (System.getenv("AUTOFLOW_EXPECT_FFMPEG") == "1") fail("AUTOFLOW_EXPECT_FFMPEG=1 but no ffmpeg / ffprobe")
        throw org.junit.AssumptionViolatedException("SKIP $test: no ffmpeg / ffprobe binary")
    }

    /** The desktop runner (app-desktop DesktopToolRunner) over [ProcessRunner]. */
    val tools = ToolRunner { cmd, wd, timeout, keep, onLine ->
        when (val r = ProcessRunner.run(cmd, File(wd), timeout, keep, onLine)) {
            is ProcessRunner.Exec.Done -> ToolExec.Done(r.exitCode, r.output, r.tail, r.wallMs, r.timedOut)
            is ProcessRunner.Exec.CannotStart -> ToolExec.CannotStart(r.message)
        }
    }

    val locator: ToolLocator get() = object : ToolLocator {
        override fun findFfmpeg(): String? = ffmpeg
        override fun findFfprobe(): String? = ffprobe
        override fun findVlc(): String? = null
        override fun isVlcDir(dir: String): Boolean = false
    }

    fun run(vararg cmd: String, wd: File? = null): String {
        val p = ProcessBuilder(*cmd).also { b -> wd?.let { b.directory(it) } }.redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        assertTrue(p.waitFor(180, TimeUnit.SECONDS), "timed out: ${cmd.joinToString(" ")}")
        assertEquals(0, p.exitValue(), "${cmd.joinToString(" ")}\n$out")
        return out
    }

    fun ff(vararg args: String, wd: File? = null) = run(ffmpeg!!, "-hide_banner", "-loglevel", "error", "-y", "-nostdin", *args, wd = wd)

    /** A test film: testsrc2 picture, a 330 Hz tone, [seconds] long, 640 × 360 at 25 fps, H.264 + AAC; [extra] before the output. */
    fun film(out: File, seconds: Int = 12, vararg extra: String): File {
        ff("-f", "lavfi", "-i", "testsrc2=s=640x360:r=25:d=$seconds", "-f", "lavfi", "-i", "sine=frequency=330:sample_rate=48000:d=$seconds",
            *extra, "-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p", "-c:a", "aac", "-b:a", "96k", "-t", "$seconds", out.path)
        return out
    }

    /** The bundled Burmese test font (a subset of Noto Sans Myanmar) written to [out]. */
    fun burmeseFont(out: File): File = out.apply {
        parentFile?.mkdirs()
        writeBytes(Base64.getMimeDecoder().decode(RealMedia::class.java.getResourceAsStream("/fonts/NotoSansMyanmar-subset.ttf.b64")!!.readBytes()))
    }

    /** `codec_name,codec_type,width,height` of every stream (ffprobe csv, its own order). */
    fun streams(file: File): List<String> =
        run(ffprobe!!, "-v", "error", "-show_entries", "stream=codec_type,codec_name,width,height", "-of", "csv=p=0", file.path)
            .lines().map { it.trim().trimEnd(',') }.filter { it.isNotBlank() }

    fun seconds(file: File): Double =
        run(ffprobe!!, "-v", "error", "-show_entries", "format=duration", "-of", "default=nw=1:nk=1", file.path).trim().toDouble()

    fun assertSeconds(expected: Double, file: File, tolerance: Double = 0.3) {
        val s = seconds(file)
        assertTrue(abs(s - expected) <= tolerance, "${file.name}: ${s}s, expected ${expected}s ± $tolerance")
    }

    /** One grey frame of [file] at [atMs] as bytes, [w] × [h] (scaled), for comparing pictures. */
    fun grey(file: File, atMs: Long, w: Int = 160, h: Int = 90): ByteArray {
        val p = ProcessBuilder(ffmpeg!!, "-hide_banner", "-loglevel", "error", "-nostdin", "-ss", "%.3f".format(atMs / 1000.0), "-i", file.path,
            "-frames:v", "1", "-vf", "scale=$w:$h", "-pix_fmt", "gray", "-f", "rawvideo", "-").start()
        val bytes = p.inputStream.readAllBytes()
        p.errorStream.readAllBytes()
        assertTrue(p.waitFor(60, TimeUnit.SECONDS) && p.exitValue() == 0 && bytes.size == w * h, "frame of ${file.name} at $atMs ms: ${bytes.size} bytes")
        return bytes
    }

    /** Mean absolute difference (0–255) of the lower [rows] fraction of two grey frames. */
    fun lowerDiff(a: ByteArray, b: ByteArray, w: Int = 160, h: Int = 90, rows: Double = 0.35): Double {
        val from = ((1 - rows) * h).toInt() * w
        var sum = 0L
        for (i in from until a.size) sum += abs((a[i].toInt() and 0xff) - (b[i].toInt() and 0xff))
        return sum.toDouble() / (a.size - from)
    }

    /** Peak sample (0–1) and mean volume (dBFS) of the sound of [file] (or [fromMs]–[toMs] of it), from ffmpeg's `volumedetect`. */
    fun volume(file: File, fromMs: Long? = null, toMs: Long? = null): Pair<Double, Double> {
        val window = if (fromMs == null || toMs == null) emptyList() else listOf("-ss", "%.3f".format(fromMs / 1000.0), "-t", "%.3f".format((toMs - fromMs) / 1000.0))
        val p = ProcessBuilder(listOf(ffmpeg!!, "-hide_banner", "-nostdin") + window + listOf("-i", file.path, "-map", "0:a:0", "-af", "volumedetect", "-f", "null", "-"))
            .redirectErrorStream(true).start()
        val log = p.inputStream.bufferedReader().readText()
        assertTrue(p.waitFor(120, TimeUnit.SECONDS) && p.exitValue() == 0, log.takeLast(800))
        val max = Regex("""max_volume: (-?[\d.]+) dB""").find(log)?.groupValues?.get(1)?.toDouble() ?: fail("no max_volume: ${log.takeLast(400)}")
        val mean = Regex("""mean_volume: (-?[\d.]+) dB""").find(log)?.groupValues?.get(1)?.toDouble() ?: fail("no mean_volume")
        return Math.pow(10.0, max / 20) to mean
    }
}
