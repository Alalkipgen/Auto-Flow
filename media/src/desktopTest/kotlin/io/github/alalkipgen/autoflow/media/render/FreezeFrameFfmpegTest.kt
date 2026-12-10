package io.github.alalkipgen.autoflow.media.render

import io.github.alalkipgen.autoflow.core.model.Ratio
import java.io.File
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/**
 * Freeze frame with a real ffmpeg: a clip that plays 2 s of a moving movie and lasts 2.5 s holds the movie's frame
 * on screen just before 2 s of it (the frame the preview shows), and the movie's sound is silent after its fade.
 */
class FreezeFrameFfmpegTest {
    private fun seconds(log: String, key: String): List<Double> =
        Regex("$key: ?(-?[0-9.]+)").findAll(log).map { it.groupValues[1].toDouble() }.toList()

    private fun gray(ffmpeg: String, dir: File, input: String, select: String): ByteArray {
        val out = File(dir, "f-${select.hashCode()}.raw")
        RealFfmpeg.ok(listOf(ffmpeg, "-hide_banner", "-y", "-nostdin", "-i", input, "-vf", "select='$select',scale=64:36:flags=area,format=gray",
            "-frames:v", "1", "-f", "rawvideo", out.path), dir)
        return out.readBytes()
    }

    @Test fun theLastPlayedFrameHoldsAndTheMovieSoundIsSilentAfterItsFade() {
        val (ffmpeg, ffprobe) = RealFfmpeg.orSkip("FreezeFrameFfmpegTest") ?: return
        val dir = RealFfmpeg.tempDir("freeze-frame")
        try {
            File(dir, "source").mkdirs()
            RealFfmpeg.ok(listOf(ffmpeg, "-hide_banner", "-y", "-nostdin", "-f", "lavfi", "-i", "testsrc2=s=160x90:r=24:d=6",
                "-f", "lavfi", "-i", "sine=f=440:sample_rate=48000:d=6", "-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p",
                "-c:a", "aac", "-shortest", "source/movie.mp4"), dir)
            // 1 s → 3 s of the movie, held until 2.5 s of output; then a cut to 4 s → 5 s.
            val clips = listOf(Clip(null, trimInMs = 1_000, trimOutMs = 3_500, source = "source/movie.mp4", sourceDurationMs = 2_000),
                Clip(null, trimInMs = 4_000, trimOutMs = 5_000, source = "source/movie.mp4"))
            val graph = RenderGraph(clips = clips, output = Output(Ratio.R16_9, 160, 90, 24, Quality.PREVIEW, "freeze"))
            val state = runBlocking {
                RealFfmpeg.runner(ffmpeg, ffprobe).run(RenderJob(title = "f", graph = graph, workDir = dir.path, files = emptyMap(),
                    fontsDir = "fonts", outputName = "exports/freeze"))
            }
            val out = assertIs<RenderState.Done>(state, state.toString()).output

            // The picture: still from its last played frame (2 s − 1 frame) to the cut at 2.5 s, moving before.
            val (_, still) = RealFfmpeg.run(listOf(ffmpeg, "-hide_banner", "-nostdin", "-i", out, "-vf", "freezedetect=n=0.01:d=0.3", "-an", "-f", "null", "-"))
            val from = seconds(still, "freeze_start")
            val to = seconds(still, "freeze_end")
            assertTrue(from.size == 1 && from[0] in 1.90..2.05, still.lines().filter { "freeze" in it }.toString())
            assertTrue(to.size == 1 && to[0] in 2.45..2.55, still.lines().filter { "freeze" in it }.toString())
            // The held frame is the movie's on screen just before 3 s (frame 71 at 24 fps), as the preview shows.
            val held = gray(ffmpeg, dir, out, "eq(n,55)")
            val movie = gray(ffmpeg, dir, "source/movie.mp4", "eq(n,71)")
            val mad = held.indices.sumOf { kotlin.math.abs((held[it].toInt() and 0xff) - (movie[it].toInt() and 0xff)) }.toDouble() / held.size
            assertTrue(mad < 2.0, "held frame differs from the movie's by $mad")

            // The sound: the movie's tone until its fade at 2 s, then silence until the cut.
            val (_, quiet) = RealFfmpeg.run(listOf(ffmpeg, "-hide_banner", "-nostdin", "-i", out, "-af", "silencedetect=n=-50dB:d=0.2", "-vn", "-f", "null", "-"))
            val silentFrom = seconds(quiet, "silence_start")
            val silentTo = seconds(quiet, "silence_end")
            assertTrue(silentFrom.size == 1 && silentFrom[0] in 1.90..2.05, quiet.lines().filter { "silence" in it }.toString())
            assertTrue(silentTo.size == 1 && silentTo[0] in 2.45..2.55, quiet.lines().filter { "silence" in it }.toString())
        } finally {
            dir.deleteRecursively()
        }
    }
}
