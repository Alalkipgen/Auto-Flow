package io.github.alalkipgen.autoflow.media.render

import io.github.alalkipgen.autoflow.core.model.DubbingTool
import io.github.alalkipgen.autoflow.core.recap.SrtCue
import java.awt.image.BufferedImage
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** F5 U-4 (D-221): the Short's golden command and names, then real ffmpeg — 9:16, the clip's length, a blurred fill, captions in clip time. */
class ShortRenderTest {
    @Test fun goldenCommandAndNames() {
        val args = ShortRender.args("source/movie.mp4", 346_200, 405_900, ".cache/shorts/movie-346-406.ass", ".cache/fonts", "veryfast", 20)
        assertEquals(listOf("-hide_banner", "-y", "-nostdin", "-ss", "346.200", "-i", "source/movie.mp4", "-t", "59.700", "-filter_complex"), args.take(10))
        assertEquals("[0:v]split=2[bg][fg];[bg]scale=270:480:force_original_aspect_ratio=increase,crop=270:480,gblur=sigma=8,scale=1080:1920," +
            "setsar=1[b];[fg]scale=1080:1920:force_original_aspect_ratio=decrease,setsar=1[f];[b][f]overlay=(W-w)/2:(H-h)/2,format=yuv420p," +
            "ass=filename=.cache/shorts/movie-346-406.ass:fontsdir=.cache/fonts[v]", args[10])
        assertEquals(listOf("-map", "[v]", "-map", "0:a:0?", "-c:v", "libx264", "-preset", "veryfast", "-crf", "20", "-pix_fmt", "yuv420p",
            "-c:a", "aac", "-b:a", "192k", "-movflags", "+faststart", "-f", "mp4", MediaTaskJob.PART), args.drop(11))
        assertTrue(ShortRender.filter(null, ".cache/fonts").endsWith("format=yuv420p[v]"), "no captions = no ass")
        assertEquals("shorts/movie-346-406-9x16-cc.mp4", ShortRender.output("source/movie.mp4", 346_200, 405_900, captions = true))
        assertEquals("shorts/Film-one-7-63-9x16.mp4", ShortRender.output("source/Film one.MKV", 7_000, 63_000, captions = false))
        assertEquals(".cache/shorts/ရုပ်ရှင်-0-30.ass", ShortRender.assPath("source/ရုပ်ရှင်.mov", 0, 30_000))
        val task = ShortRender.task("source/movie.mp4", 10_000, 40_000, null, ".cache/fonts", "veryfast", 20)
        assertEquals(ShortRender.KIND, task.kind)
        assertEquals("shorts/movie-10-40-9x16.mp4", task.output)
        assertEquals(30_000, task.durationMs)
    }

    /** Bright pixels in a band of rows: burned white text on the dark fill. */
    private fun bright(img: BufferedImage, fromY: Int, toY: Int): Int {
        var n = 0
        for (y in fromY until toY) for (x in 0 until img.width) {
            val p = img.getRGB(x, y)
            if (((p shr 16) and 0xFF) + ((p shr 8) and 0xFF) + (p and 0xFF) > 600) n++
        }
        return n
    }

    @Test fun realFfmpegMakesA916ShortWithCaptionsBelowThePicture() {
        val (ffmpeg, ffprobe) = RealFfmpeg.orSkip("ShortRenderTest") ?: return
        val dir = RealFfmpeg.tempDir("short")
        val font = RealFfmpeg.anyFont() ?: error("no TrueType font for the captions")
        val info = FontInfo.parse(font.readBytes())!!
        try {
            File(dir, ".cache/fonts").mkdirs(); font.copyTo(File(dir, ".cache/fonts/${font.name}"))
            File(dir, "source").mkdirs()
            // A dark-blue 16:9 movie with sound, 12 s.
            RealFfmpeg.ok(listOf(ffmpeg, "-hide_banner", "-y", "-nostdin", "-f", "lavfi", "-i", "color=c=0x101040:s=640x360:r=25:d=12",
                "-f", "lavfi", "-i", "sine=f=440:d=12", "-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p", "-c:a", "aac",
                "-shortest", "source/movie.mp4"), dir)
            // The clip 4–10 s; one line from 6 to 8 s of the movie = 2–4 s of the Short.
            val cues = io.github.alalkipgen.autoflow.core.watch.ShortPicks.clipCues(listOf(SrtCue(6_000, 8_000, "HELLO SHORTS")), 4_000, 10_000)
            val ass = ShortRender.assPath("source/movie.mp4", 4_000, 10_000)
            File(dir, ".cache/shorts").mkdirs()
            File(dir, ass).writeText(SubtitleBurn.ass(cues, ShortRender.WIDTH, ShortRender.HEIGHT, info.family, DubbingTool.DEFAULT_CAPTIONS.copy(box = false),
                30, info.assScale, maxLines = 2, centerY = ShortRender.CAPTION_Y))
            val task = ShortRender.task("source/movie.mp4", 4_000, 10_000, ass, ".cache/fonts", "ultrafast", 23)
            RealFfmpeg.ok(listOf(ffmpeg) + task.args.map { if (it == MediaTaskJob.PART) "out.mp4" else it }, dir)
            val out = File(dir, "out.mp4")
            val (code, probe) = RealFfmpeg.run(listOf(ffprobe, "-v", "error", "-show_entries", "stream=codec_type,codec_name,width,height",
                "-of", "csv=p=0", out.path))
            assertEquals(0, code, probe)
            assertTrue(probe.lines().any { it.startsWith("h264,video,1080,1920") }, probe)
            assertTrue(probe.lines().any { it.startsWith("aac,audio") }, probe)
            assertTrue(kotlin.math.abs(RealFfmpeg.durationMs(ffprobe, out) - 6_000) < 200, "the clip's length")
            // The caption band is below the centred picture (picture rows ≈ 656–1264 of 1920).
            fun band(ms: Long) = RealFfmpeg.frame(ffmpeg, out, ms, dir).let { bright(it, 1300, 1700) }
            assertEquals(0, band(1_000), "before the line")
            assertTrue(band(3_000) > 50, "the line, in clip time")
            assertEquals(0, band(5_000), "after the line")
            // The centre shows the movie's own colour; the top is its blurred fill (same hue, never black bars).
            val img = RealFfmpeg.frame(ffmpeg, out, 1_000, dir)
            fun blue(x: Int, y: Int) = img.getRGB(x, y) and 0xFF
            assertTrue(blue(540, 960) > 40, "the picture")
            assertTrue(blue(540, 200) > 30, "the blurred fill, not a black bar")
        } finally {
            dir.deleteRecursively()
        }
    }
}
