package io.github.alalkipgen.autoflow.media.render

import io.github.alalkipgen.autoflow.core.model.Ratio
import io.github.alalkipgen.autoflow.media.probe.MediaProbe
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlinx.coroutines.runBlocking

/**
 * Sync check with a real ffmpeg: a Recap-style render of 12 cuts with the movie's sound and a voice passes and is
 * recorded beside the video; the same video with its sound moved 0.3 s later warns.
 */
class SyncCheckFfmpegTest {
    @Test fun aFrameExactRenderPassesAndAnOffsetSoundWarns() {
        val (ffmpeg, ffprobe) = RealFfmpeg.orSkip("SyncCheckFfmpegTest") ?: return
        val dir = RealFfmpeg.tempDir("sync-check")
        try {
            File(dir, "source").mkdirs()
            RealFfmpeg.ok(listOf(ffmpeg, "-hide_banner", "-y", "-nostdin", "-f", "lavfi", "-i", "testsrc2=s=160x90:r=24000/1001:d=12",
                "-f", "lavfi", "-i", "sine=f=200:sample_rate=48000:d=12", "-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p",
                "-c:a", "aac", "-shortest", "source/movie.mp4"), dir)
            RealFfmpeg.ok(listOf(ffmpeg, "-hide_banner", "-y", "-nostdin", "-f", "lavfi", "-i", "aevalsrc='0.2*sin(2*PI*500*t)':s=48000:d=3",
                "-ac", "1", "voice.wav"), dir)
            // Lengths that are never whole frames.
            val clips = (0 until 12).map { k -> Clip(null, trimInMs = k * 700L, trimOutMs = k * 700L + 613, source = "source/movie.mp4") }
            val graph = RenderGraph(clips = clips, output = Output(Ratio.R16_9, 160, 90, 24, Quality.PREVIEW, "sync"),
                voice = VoiceTrack(listOf(VoiceCue("voice.wav", 1_000)), clipsVolume = 0.5))
            val state = runBlocking {
                RealFfmpeg.runner(ffmpeg, ffprobe).run(RenderJob(title = "s", graph = graph, workDir = dir.path, files = emptyMap(),
                    fontsDir = "fonts", outputName = "exports/sync"))
            }
            val done = assertIs<RenderState.Done>(state, state.toString())
            val sync = assertNotNull(RenderResult.read(LocalFs(), done.output)?.syncCheck)
            assertEquals(SyncCheck.Status.PASS, sync.status, sync.toString())
            assertEquals(sync.expectedFrames, sync.frames)

            // The same video with its sound 0.3 s late.
            RealFfmpeg.ok(listOf(ffmpeg, "-hide_banner", "-y", "-nostdin", "-i", done.output, "-itsoffset", "0.3", "-i", done.output,
                "-map", "0:v", "-map", "1:a", "-c", "copy", "late.mp4"), dir)
            val late = assertNotNull(runBlocking { MediaProbe(ProcessTools(), ffprobe).streams(File(dir, "late.mp4").path, dir.path) })
            val warned = assertNotNull(SyncCheck.of(late, done.durationMs, 24.0))
            assertEquals(SyncCheck.Status.WARN, warned.status, warned.toString())
        } finally {
            dir.deleteRecursively()
        }
    }
}
