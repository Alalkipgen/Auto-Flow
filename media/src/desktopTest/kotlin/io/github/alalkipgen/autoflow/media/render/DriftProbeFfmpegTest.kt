package io.github.alalkipgen.autoflow.media.render

import io.github.alalkipgen.autoflow.core.model.Ratio
import io.github.alalkipgen.autoflow.media.audio.DubMixer
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/**
 * Drift probes with a real ffmpeg: a clean render of 12 cuts reports 0 ±1 frame; the same video with 4 frames
 * dropped in the middle (and held at the end, so its ends are still right) is caught; a dub whose original sound is
 * 120 ms late is caught, and one in step is not.
 */
class DriftProbeFfmpegTest {
    private fun ff(ffmpeg: String, dir: File, vararg args: String) =
        RealFfmpeg.ok(listOf(ffmpeg, "-hide_banner", "-y", "-nostdin") + args, dir)

    @Test fun aDriftInsideTheVideoIsCaughtAndACleanRenderIsNot() {
        val (ffmpeg, ffprobe) = RealFfmpeg.orSkip("DriftProbeFfmpegTest") ?: return
        val dir = RealFfmpeg.tempDir("drift-probe")
        try {
            File(dir, "source").mkdirs()
            val looks = listOf("testsrc2", "smptebars", "mandelbrot", "rgbtestsrc")
            looks.forEachIndexed { k, look ->
                ff(ffmpeg, dir, "-f", "lavfi", "-i", "$look=s=160x90:r=24", "-t", "8", "-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p",
                    "source/$k.mp4")
            }
            // Cuts between unlike pictures, at lengths that are never whole frames.
            val clips = (0 until 12).map { k -> Clip(null, trimInMs = k * 500L, trimOutMs = k * 500L + 613, source = "source/${k % 4}.mp4") }
            val graph = RenderGraph(clips = clips, output = Output(Ratio.R16_9, 160, 90, 24, Quality.PREVIEW, "drift"))
            val job = RenderJob(title = "d", graph = graph, workDir = dir.path, files = emptyMap(), fontsDir = "fonts", outputName = "exports/drift")
            val runner = RealFfmpeg.runner(ffmpeg, ffprobe)
            val done = assertIs<RenderState.Done>(runBlocking { runner.run(job) })
            val sync = assertNotNull(RenderResult.read(LocalFs(), done.output)?.syncCheck)
            assertEquals(SyncCheck.Status.PASS, sync.status, sync.toString())
            assertTrue((assertNotNull(sync.maxDriftMs, "no probe could tell")) <= 1000 / 24, sync.toString())
            // The probes leave nothing behind.
            assertTrue(File(dir, ".cache/sync-probe").listFiles().orEmpty().isEmpty())

            // Frames 60–63 dropped and the last frame held for 4 more: the same length, the cuts after it 4 frames early.
            ff(ffmpeg, dir, "-i", done.output, "-vf", "select='not(between(n,60,63))',setpts=N/24/TB,tpad=stop_mode=clone:stop=4",
                "-r", "24", "-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p", "slipped.mp4")
            val drift = assertNotNull(runBlocking { runner.pictureDrift(job, File(dir, "slipped.mp4").path) })
            assertTrue(drift >= 3 * 1000 / 24, "drift $drift ms")
            assertEquals(SyncCheck.Status.WARN, sync.withDrift(drift).status)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun aDubsOriginalSoundOutOfStepIsCaught() {
        val (ffmpeg, ffprobe) = RealFfmpeg.orSkip("DriftProbeFfmpegTest") ?: return
        val dir = RealFfmpeg.tempDir("drift-sound")
        try {
            ff(ffmpeg, dir, "-f", "lavfi", "-i", "testsrc2=s=160x90:r=24:d=12", "-f", "lavfi", "-i", "anoisesrc=c=pink:r=48000:a=0.3:d=12",
                "-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p", "-c:a", "aac", "-shortest", "movie.mp4")
            ff(ffmpeg, dir, "-i", "movie.mp4", "-c", "copy", "dub.mp4")
            ff(ffmpeg, dir, "-i", "movie.mp4", "-af", "adelay=120:all=1,atrim=0:12", "-c:v", "copy", "-c:a", "aac", "late.mp4")
            val runner = RealFfmpeg.runner(ffmpeg, ffprobe)
            val task = MediaTaskJob(DubMixer.EXPORT, emptyList(), "dub.mp4", 12_000, syncSource = "movie.mp4")
            val clean = assertNotNull(runBlocking { runner.soundDrift(dir.path, task, File(dir, "dub.mp4").path) })
            assertTrue(clean <= 5, "clean $clean ms")
            val late = assertNotNull(runBlocking { runner.soundDrift(dir.path, task, File(dir, "late.mp4").path) })
            assertTrue(late in 110..130, "late $late ms")
        } finally {
            dir.deleteRecursively()
        }
    }
}
