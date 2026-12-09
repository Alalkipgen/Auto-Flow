package io.github.alalkipgen.autoflow.media.audio

import io.github.alalkipgen.autoflow.core.dubbing.DubDuck
import io.github.alalkipgen.autoflow.core.dubbing.DubSpan
import io.github.alalkipgen.autoflow.media.render.FfmpegRunner
import io.github.alalkipgen.autoflow.media.render.FilterGraphFile
import io.github.alalkipgen.autoflow.media.render.LocalFs
import io.github.alalkipgen.autoflow.media.render.ProcessTools
import io.github.alalkipgen.autoflow.media.render.RealFfmpeg
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * The ducking level of a long dub with real ffmpeg: thousands of voice spans make a graph longer than one
 * command-line argument may be, so it goes in a file; the level ffmpeg applies is `DubDuck.level` at every audio frame;
 * and picking the span by time keeps 8 000 spans about as quick as 100.
 */
class DuckLevelFfmpegTest {
    /** [n] voice spans: 200–600 ms of voice after 300–600 ms of quiet, so some ramps touch and some do not. */
    private fun spans(n: Int, seed: Int = 7): List<DubSpan> {
        val r = Random(seed)
        var t = 0L
        return List(n) {
            t += r.nextLong(300, 600)
            val d = r.nextLong(200, 600)
            DubSpan(t, t + d).also { t += d }
        }
    }

    /** Renders a constant 0.5 through the ducked volume, mono float at [rate]; the samples, or the outcome on failure. */
    private fun render(ffmpeg: String, dir: File, expr: String, seconds: Double, rate: Int, withFiles: Boolean = true): Pair<FfmpegRunner.Outcome, FloatArray> {
        val out = File(dir, "out.raw").also { it.delete() }
        val graph = "aevalsrc=0.5:s=$rate:d=${"%.3f".format(java.util.Locale.ROOT, seconds)},volume='$expr':eval=frame[a]"
        val args = listOf("-hide_banner", "-y", "-nostdin", "-filter_complex", graph, "-map", "[a]", "-f", "f32le", "-ac", "1", out.name)
        val runner = if (withFiles) FfmpegRunner(ProcessTools(), ffmpeg, LocalFs()) else FfmpegRunner(ProcessTools(), ffmpeg)
        val outcome = runBlocking { runner.render(args, dir.path, (seconds * 1000).toLong()) }
        if (outcome !is FfmpegRunner.Outcome.Rendered) return outcome to FloatArray(0)
        val b = ByteBuffer.wrap(out.readBytes()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        return outcome to FloatArray(b.remaining()).also { b.get(it) }
    }

    @Test fun aLongDubsLevelIsDubDuckLevelAtEveryFrame() {
        val (ffmpeg, _) = RealFfmpeg.orSkip("DuckLevelFfmpegTest") ?: return
        val dir = Files.createTempDirectory("duck-level").toFile()
        try {
            val sp = spans(2_500)
            val expr = DubMixer.envelope(sp, 0.15, 1.0, 100)
            assertTrue(expr.length > 140_000, "longer than one argument may be on Linux (128 KiB): ${expr.length}")
            val rate = 8_000
            val seconds = sp.last().endMs / 1000.0 + 1
            val (outcome, samples) = render(ffmpeg, dir, expr, seconds, rate)
            assertIs<FfmpegRunner.Outcome.Rendered>(outcome, outcome.toString())
            assertTrue(samples.size >= (seconds * rate).toInt() - 1, "${samples.size} samples")
            // volume with eval=frame works the level out once per frame (aevalsrc sends 1 024 samples): 128 ms here
            var worst = 0.0
            for (i in samples.indices step 1_024) {
                val atMs = i * 1000L / rate
                worst = maxOf(worst, abs(samples[i] - 0.5 * DubDuck.level(atMs, sp, 0.15, 1.0, 100)))
            }
            assertTrue(worst < 1e-4, "worst difference $worst")
            assertEquals(emptyList(), File(dir, FilterGraphFile.DIR).list()?.toList().orEmpty(), "the graph file is deleted")

            val os = System.getProperty("os.name").lowercase()
            if ("linux" in os || "windows" in os) {
                val (inline, _) = render(ffmpeg, dir, expr, seconds, rate, withFiles = false)
                assertIs<FfmpegRunner.Outcome.CannotStart>(inline, "on the command line the same graph cannot even start: $inline")
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun eightThousandSpansAreAboutAsQuickAsAHundred() {
        val (ffmpeg, _) = RealFfmpeg.orSkip("DuckLevelFfmpegTest") ?: return
        val dir = Files.createTempDirectory("duck-speed").toFile()
        try {
            fun wall(n: Int): Long {
                val t0 = System.nanoTime()
                val (outcome, _) = render(ffmpeg, dir, DubMixer.envelope(spans(n), 0.15, 1.0, 300), 60.0, 48_000)
                assertIs<FfmpegRunner.Outcome.Rendered>(outcome, outcome.toString())
                return (System.nanoTime() - t0) / 1_000_000
            }
            wall(100) // warm up
            val few = wall(100)
            val many = wall(8_000)
            // Adding up every span took about 6 s for 8 000 spans over a minute of audio; picking by time, about 0.2 s.
            assertTrue(many < 3 * few + 2_000, "8 000 spans $many ms, 100 spans $few ms")
        } finally {
            dir.deleteRecursively()
        }
    }
}
