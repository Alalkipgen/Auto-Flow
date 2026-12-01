package io.github.alalkipgen.autoflow.media.watch

import io.github.alalkipgen.autoflow.media.render.MediaTaskJob
import io.github.alalkipgen.autoflow.media.render.RealFfmpeg
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** N-12c: Save clip's golden command and name, then real ffmpeg — the clip's length, picture and sound, no re-encode. */
class ShortClipTest {
    @Test fun goldenCommandAndName() {
        assertEquals(listOf("-hide_banner", "-y", "-nostdin", "-ss", "346.200", "-i", "source/movie.mp4", "-t", "59.700", "-map", "0:v:0",
            "-map", "0:a?", "-c", "copy", "-avoid_negative_ts", "make_zero", "-movflags", "+faststart", "-f", "mp4", "{part}"),
            ShortClip.args("source/movie.mp4", 346_200, 405_900))
        assertEquals(listOf("-f", "matroska", "{part}"), ShortClip.args("source/a.webm", 0, 15_000).takeLast(3))
        assertEquals("shorts/movie-346-406.mp4", ShortClip.output("source/movie.mp4", 346_200, 405_900))
        assertEquals("shorts/Film-one-7-63.mkv", ShortClip.output("source/Film one.MKV", 7_000, 63_000))
        assertEquals("shorts/ရုပ်ရှင်-0-15.mp4", ShortClip.output("source/ရုပ်ရှင်.mov", 0, 15_000))
        val task = ShortClip.task("source/movie.mp4", 10_000, 25_000)
        assertEquals(ShortClip.KIND, task.kind)
        assertEquals("shorts/movie-10-25.mp4", task.output)
        assertEquals(15_000, task.durationMs)
    }

    @Test fun realFfmpegCopiesTheClipWithItsLength() {
        val (ffmpeg, ffprobe) = RealFfmpeg.orSkip("ShortClipTest") ?: return
        val dir = Files.createTempDirectory("short-clip").toFile()
        try {
            val video = File(dir, "movie.mp4")
            // A key frame every second, so the copied clip starts at most 1 s early.
            RealFfmpeg.ok(listOf(ffmpeg, "-hide_banner", "-y", "-f", "lavfi", "-i", "testsrc2=s=320x180:r=25:d=20", "-f", "lavfi", "-i",
                "sine=f=300:d=20", "-c:v", "libx264", "-preset", "ultrafast", "-g", "25", "-keyint_min", "25", "-sc_threshold", "0",
                "-pix_fmt", "yuv420p", "-c:a", "aac", "-shortest", video.path))
            val out = File(dir, "clip.mp4")
            RealFfmpeg.ok(listOf(ffmpeg) + ShortClip.args(video.path, 5_400, 15_400).map { if (it == MediaTaskJob.PART) out.path else it })
            val ms = RealFfmpeg.durationMs(ffprobe, out)
            assertTrue(ms in 9_900..11_150, "10 s asked, a key frame at most 1 s early; was $ms")
            assertEquals(listOf("video,320,180", "audio"), RealFfmpeg.streams(ffprobe, out).map { it.trimEnd(',') }.sorted().reversed())
            fun codec(f: File) = RealFfmpeg.run(listOf(ffprobe, "-v", "error", "-select_streams", "v:0", "-show_entries", "stream=codec_name,profile",
                "-of", "csv=p=0", f.path)).second.trim()
            assertEquals(codec(video), codec(out), "the picture is copied, not re-encoded")
        } finally {
            dir.deleteRecursively()
        }
    }
}
