package io.github.alalkipgen.autoflow.media.audio

import io.github.alalkipgen.autoflow.core.model.DubMask
import io.github.alalkipgen.autoflow.core.model.DubMaskKind
import io.github.alalkipgen.autoflow.core.recap.WatermarkAnchor
import io.github.alalkipgen.autoflow.media.render.DubMark
import io.github.alalkipgen.autoflow.media.render.DubPicture
import io.github.alalkipgen.autoflow.media.render.MediaTaskJob
import io.github.alalkipgen.autoflow.media.render.RealFfmpeg
import java.io.File
import kotlin.math.abs
import kotlin.test.*

/** What the dub draws on the picture — blur / colour boxes, the watermark, the subtitles. */
class DubPictureTest {
    private val bottom = DubMask(DubMaskKind.BOTTOM, DubMaskKind.BOTTOM.rect)
    private val red = DubMask(DubMaskKind.LOGO_TR, DubMaskKind.LOGO_TR.rect, "#FF0000")

    private fun graph(args: List<String>) = args[args.indexOf("-filter_complex") + 1]

    @Test fun aPieceDrawsTheSubtitlesAtTheVideosOwnTimes() {
        assertEquals("[0:v]setpts=PTS+round(600.000/TB),ass=filename=a.ass:fontsdir=fonts,setpts=PTS-round(600.000/TB),scale=1280:720[vout]",
            DubPicture(ass = "a.ass", fontsDir = "fonts", size = 1280 to 720).chain(fromMs = 600_000))
        assertEquals(DubPicture(ass = "a.ass", fontsDir = "fonts").chain(), DubPicture(ass = "a.ass", fontsDir = "fonts").chain(fromMs = 0), "the first piece as one go")
        assertFalse("setpts" in DubPicture(listOf(red)).chain(fromMs = 600_000), "boxes do not change over time")
    }

    @Test fun aLongDrawnPictureIsMadeInPiecesCutAtTheVideosOwnTimes() {
        val drawn = DubPicture(ass = "a.ass", fontsDir = "fonts")
        assertNull(DubMixer.picturePlan("v.mp4", 7_200_000, DubPicture()), "a copied picture is made in one go")
        assertNull(DubMixer.picturePlan("v.mp4", 1_199_999, drawn), "shorter than two pieces: one go")
        val plan = assertNotNull(DubMixer.picturePlan("v.mp4", 1_500_500, drawn))
        assertEquals(listOf(600_000L, 900_500L), plan.pieces.map { it.durationMs }, "the last piece runs to the end")
        assertTrue(plan.pieces.all { it.kind == DubMixer.PICTURE && it.output.startsWith("${DubMixer.PARTS_DIR}/picture-") && it.output.endsWith(".mp4") })
        val (a, b) = plan.pieces.map { it.args }
        assertFalse("-ss" in a)
        assertEquals(listOf("-ss", "600.000", "-i", "v.mp4", "-t", "900.500"), b.subList(3, 9), "the seek before the input")
        assertEquals(listOf("passthrough", "1/90000"), listOf(b[b.indexOf("-fps_mode") + 1], b[b.indexOf("-enc_time_base") + 1]))
        assertTrue("-an" in b && "copy" !in b && "setpts=PTS+round(600.000/TB)" in graph(b))
        val names = plan.pieces.map { it.output.substringAfterLast('/') }
        assertEquals("ffconcat version 1.0\nfile '${names[0]}'\ninpoint 0\nduration 600.000\nfile '${names[1]}'\ninpoint 0\nduration 900.500\n", plan.listText)
        assertTrue(plan.list.startsWith("${DubMixer.PARTS_DIR}/picture-") && plan.list.endsWith(".ffconcat"))
        assertEquals(plan.pieces[0].output, DubMixer.picturePlan("v.mp4", 1_500_500, drawn)!!.pieces[0].output, "the same piece, the same name")
        assertNotEquals(plan.pieces[0].output, DubMixer.picturePlan("v.mp4", 1_500_500, drawn, assKey = "new")!!.pieces[0].output, "new subtitles, new pieces")
        val marked = DubMixer.picturePlan("v.mp4", 1_500_500, DubPicture(mark = DubMark("m.png", 100)))!!.pieces[1].args
        assertEquals(listOf("v.mp4", "m.png"), marked.indices.filter { marked[it] == "-i" }.map { marked[it + 1] })
        assertTrue("[1:v]scale=100:-2" in graph(marked), "the watermark is a piece's second input")
        assertEquals(listOf("-f", "concat", "-i", plan.list, "-i", "a.m4a", "-map", "0:v:0", "-c:v", "copy", "-map", "1:a:0", "-c:a", "copy", "-t", "1500.500"),
            DubMixer.joinArgs(plan.list, "a.m4a", 1_500_500).subList(3, 19))
    }

    @Test fun subtitlesAloneBurnAndNothingDrawnCopiesThePicture() {
        val burn = DubMixer.pictureArgs("v.mp4", "a.m4a", 6_000, "mp4", DubPicture(ass = "a.ass", fontsDir = "fonts"))
        assertEquals("[0:v]ass=filename=a.ass:fontsdir=fonts[vout]", graph(burn))
        val copy = DubMixer.pictureArgs("v.mkv", "a.m4a", 6_000, "mkv", DubPicture())
        assertTrue("-filter_complex" !in copy && "libx264" !in copy, "nothing drawn = the picture copied")
    }

    @Test fun boxesComeFirstThenTheSubtitles() {
        val chain = DubPicture(listOf(bottom, red), sigma = 20, ass = "a.ass", fontsDir = "fonts").chain()
        assertEquals("[0:v]split[dm0a][dm0b];[dm0b]crop=w=iw*1:h=ih*0.17:x=iw*0:y=ih*0.8,gblur=sigma=20[dm0c];" +
            "[dm0a][dm0c]overlay=x=main_w*0:y=main_h*0.8[dm0];" +
            "[dm0]drawbox=x=iw*0.76:y=ih*0.03:w=iw*0.22:h=ih*0.13:color=0xFF0000@1:t=fill[dm1];" +
            "[dm1]ass=filename=a.ass:fontsdir=fonts[vout]", chain)
        assertEquals("[0:v]drawbox=x=iw*0.76:y=ih*0.03:w=iw*0.22:h=ih*0.13:color=0xFF0000@1:t=fill[dm0];[dm0]null[vout]", DubPicture(listOf(red)).chain())
        val args = DubMixer.pictureArgs("v.mkv", "a.m4a", 6_000, "mkv", DubPicture(listOf(bottom)))
        assertTrue("libx264" in args && "0:v:0" !in args && args.takeLast(3) == listOf("-f", "mp4", MediaTaskJob.PART), "boxes make a new mp4")
    }

    @Test fun theWatermarkGoesOverTheBoxesAndUnderTheSubtitles() {
        val mark = DubMark("library/watermark-abc.png", 70, WatermarkAnchor.BOTTOM_RIGHT)
        assertEquals("[0:v]drawbox=x=iw*0.76:y=ih*0.03:w=iw*0.22:h=ih*0.13:color=0xFF0000@1:t=fill[dm0];" +
            "[2:v]scale=70:-2,format=yuva420p,colorchannelmixer=aa=0.75[dwi];" +
            "[dm0][dwi]overlay=x=main_w-overlay_w-main_w*0.02:y=main_h-overlay_h-main_h*0.02[dw];" +
            "[dw]ass=filename=a.ass:fontsdir=fonts[vout]", DubPicture(listOf(red), ass = "a.ass", fontsDir = "fonts", mark = mark).chain())
        assertEquals("[2:v]scale=70:-2,format=yuva420p,colorchannelmixer=aa=0.75[dwi];" +
            "[0:v][dwi]overlay=x=main_w*0.02:y=main_h*0.02[dw];[dw]null[vout]", DubPicture(mark = mark.copy(anchor = WatermarkAnchor.TOP_LEFT)).chain())
        assertTrue("overlay=x=(main_w-overlay_w)/2:y=(main_h-overlay_h)/2" in DubPicture(mark = mark.copy(anchor = WatermarkAnchor.CENTER)).chain())
        val args = DubMixer.pictureArgs("v.mkv", "a.m4a", 6_000, "mkv", DubPicture(mark = mark))
        assertEquals(listOf("-i", "v.mkv", "-i", "a.m4a", "-i", "library/watermark-abc.png"), args.subList(3, 9), "the image is input 2")
        assertTrue("libx264" in args && args.takeLast(3) == listOf("-f", "mp4", MediaTaskJob.PART), "a watermark makes a new mp4")
        assertFalse("-loop" in args, "one picture, held by overlay (no endless input)")
    }

    /** A smaller size scales the finished picture last (boxes, watermark and subtitles keep their place). */
    @Test fun aSmallerSizeScalesTheFinishedPictureLast() {
        assertEquals("[0:v]ass=filename=a.ass:fontsdir=fonts,scale=1280:720[vout]", DubPicture(ass = "a.ass", fontsDir = "fonts", size = 1280 to 720).chain())
        assertEquals("[0:v]drawbox=x=iw*0.76:y=ih*0.03:w=iw*0.22:h=ih*0.13:color=0xFF0000@1:t=fill[dm0];[dm0]scale=720:1280[vout]",
            DubPicture(listOf(red), size = 720 to 1280).chain())
        assertEquals("[0:v]scale=1280:720[vout]", DubPicture(size = 1280 to 720).chain())
        val args = DubMixer.pictureArgs("v.mkv", "a.m4a", 6_000, "mkv", DubPicture(size = 1280 to 720))
        assertTrue("libx264" in args && "0:v:0" !in args && args.takeLast(3) == listOf("-f", "mp4", MediaTaskJob.PART), "a smaller size makes a new mp4")
        assertFalse(DubPicture().drawn)
    }

    @Test fun realFfmpegMakesTheSmallerSizeWithEveryFrame() {
        val (ffmpeg, ffprobe) = RealFfmpeg.orSkip("DubPictureTest") ?: return
        val dir = RealFfmpeg.tempDir("dub-size")
        try {
            File(dir, "source").mkdirs()
            RealFfmpeg.ok(listOf(ffmpeg, "-hide_banner", "-y", "-nostdin", "-f", "lavfi", "-i", "testsrc2=s=320x180:r=25:d=2", "-f", "lavfi",
                "-i", "sine=f=300:d=2", "-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p", "-c:a", "aac", "-shortest", "source/v.mp4"), dir)
            RealFfmpeg.ok(listOf(ffmpeg, "-hide_banner", "-y", "-nostdin", "-f", "lavfi", "-i", "sine=f=800:d=2:sample_rate=48000", "-ac", "2",
                "-c:a", "aac", "sound.m4a"), dir)
            val out = File(dir, "out.mp4")
            val args = DubMixer.pictureArgs("source/v.mp4", "sound.m4a", 2_000, "mp4", DubPicture(listOf(red), size = 160 to 90), x264Preset = "ultrafast")
            RealFfmpeg.ok(listOf(ffmpeg) + args.map { if (it == MediaTaskJob.PART) out.path else it }, dir)
            val streams = RealFfmpeg.run(listOf(ffprobe, "-v", "error", "-select_streams", "v:0", "-count_frames", "-show_entries",
                "stream=width,height,nb_read_frames", "-of", "csv=p=0", out.path)).second.trim()
            assertEquals("160,90,50", streams, "160 × 90, every frame of the 2 s at 25 fps")
            val (r, g, b) = RealFfmpeg.rgb(RealFfmpeg.frame(ffmpeg, out, 1_000, dir), 150, 8)
            assertTrue(r > 200 && g < 60 && b < 60, "the colour box keeps its place: $r $g $b")
        } finally {
            dir.deleteRecursively()
        }
    }

    /**
     * The watermark on every frame to the end with FFmpeg 7 / 8 / 9 (a still image and the movie meet in `overlay`, as in
     * the #340 BACKGROUND fix): a 64 px image, its left half see-through, its right half green at 75 %.
     */
    @Test fun realFfmpegPutsTheWatermarkOnEveryFrame() {
        val (ffmpeg, ffprobe) = RealFfmpeg.orSkip("DubPictureTest") ?: return
        val dir = RealFfmpeg.tempDir("dub-mark")
        try {
            File(dir, "source").mkdirs()
            File(dir, "library").mkdirs()
            RealFfmpeg.ok(listOf(ffmpeg, "-hide_banner", "-y", "-nostdin", "-f", "lavfi", "-i", "testsrc2=s=320x180:r=25:d=4", "-f", "lavfi",
                "-i", "sine=f=300:d=4", "-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p", "-c:a", "aac", "-shortest", "source/v.mp4"), dir)
            RealFfmpeg.ok(listOf(ffmpeg, "-hide_banner", "-y", "-nostdin", "-f", "lavfi", "-i", "sine=f=800:d=4:sample_rate=48000", "-ac", "2",
                "-c:a", "aac", "sound.m4a"), dir)
            RealFfmpeg.ok(listOf(ffmpeg, "-hide_banner", "-y", "-nostdin", "-f", "lavfi", "-i",
                "color=c=black:s=64x32,format=rgba,geq=r='0':g='255':b='0':a='if(lt(X,32),0,255)'", "-frames:v", "1", "library/w.png"), dir)
            fun export(out: File, mark: DubMark?) {
                val args = DubMixer.pictureArgs("source/v.mp4", "sound.m4a", 4_000, "mp4", DubPicture(listOf(bottom), sigma = 12, mark = mark),
                    x264Preset = "ultrafast")
                RealFfmpeg.ok(listOf(ffmpeg) + args.map { if (it == MediaTaskJob.PART) out.path else it }, dir)
            }
            val out = File(dir, "out.mp4")
            val plain = File(dir, "plain.mp4")
            export(out, DubMark("library/w.png", 64, WatermarkAnchor.BOTTOM_RIGHT))
            export(plain, null)
            assertTrue(abs(RealFfmpeg.durationMs(ffprobe, out) - 4_000) <= 100, "the dub keeps the video's length")
            val frames = RealFfmpeg.run(listOf(ffprobe, "-v", "error", "-count_frames", "-select_streams", "v:0", "-show_entries", "stream=nb_read_frames",
                "-of", "csv=p=0", out.path)).second.trim()
            assertEquals("100", frames, "every frame of the 4 s at 25 fps")
            // x = 320 − 64 − 6.4 → 249 … 313, y = 180 − 32 − 3.6 → 144 … 176; the left half (249 … 281) is see-through
            for (at in listOf(200L, 2_000L, 3_900L)) {
                val a = RealFfmpeg.frame(ffmpeg, plain, at, dir)
                val b = RealFfmpeg.frame(ffmpeg, out, at, dir)
                val (r, g, bl) = RealFfmpeg.rgb(b, 298, 160)
                assertTrue(g > 150 && r < 110 && bl < 110, "the watermark's green half at $at ms: $r $g $bl")
                assertTrue(RealFfmpeg.diff(a, b, 0, 0, 320, 140) < 3, "nothing changes above the image at $at ms")
                assertTrue(RealFfmpeg.diff(a, b, 253, 148, 277, 172) < 4, "the see-through half shows the picture at $at ms")
                assertTrue(RealFfmpeg.diff(a, b, 285, 148, 309, 172) > 20, "the green half covers it at $at ms")
            }
            assertTrue(RealFfmpeg.diff(RealFfmpeg.frame(ffmpeg, out, 1_000, dir), RealFfmpeg.frame(ffmpeg, out, 3_000, dir), 20, 50, 220, 120) > 4,
                "the picture moves on (not one frame held)")
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun realFfmpegHidesTheBoxesAndKeepsEveryFrame() {
        val (ffmpeg, ffprobe) = RealFfmpeg.orSkip("DubPictureTest") ?: return
        val dir = RealFfmpeg.tempDir("dub-picture")
        try {
            File(dir, "source").mkdirs()
            RealFfmpeg.ok(listOf(ffmpeg, "-hide_banner", "-y", "-nostdin", "-f", "lavfi", "-i", "testsrc2=s=320x180:r=25:d=4", "-f", "lavfi",
                "-i", "sine=f=300:d=4", "-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p", "-c:a", "aac", "-shortest", "source/v.mp4"), dir)
            RealFfmpeg.ok(listOf(ffmpeg, "-hide_banner", "-y", "-nostdin", "-f", "lavfi", "-i", "sine=f=800:d=4:sample_rate=48000", "-ac", "2",
                "-c:a", "aac", "sound.m4a"), dir)
            val out = File(dir, "out.mp4")
            val args = DubMixer.pictureArgs("source/v.mp4", "sound.m4a", 4_000, "mp4", DubPicture(listOf(bottom, red), sigma = 12), x264Preset = "ultrafast")
            RealFfmpeg.ok(listOf(ffmpeg) + args.map { if (it == MediaTaskJob.PART) out.path else it }, dir)
            assertTrue(abs(RealFfmpeg.durationMs(ffprobe, out) - 4_000) <= 100, "the dub keeps the video's length")
            val frames = RealFfmpeg.run(listOf(ffprobe, "-v", "error", "-count_frames", "-select_streams", "v:0", "-show_entries", "stream=nb_read_frames",
                "-of", "csv=p=0", out.path)).second.trim()
            assertEquals("100", frames, "every frame of the 4 s at 25 fps")
            val src = File(dir, "source/v.mp4")
            for (at in listOf(1_000L, 3_000L)) {
                val a = RealFfmpeg.frame(ffmpeg, src, at, dir)
                val b = RealFfmpeg.frame(ffmpeg, out, at, dir)
                val (r, g, bl) = RealFfmpeg.rgb(b, (320 * .87).toInt(), (180 * .095).toInt())
                assertTrue(r > 200 && g < 50 && bl < 50, "the colour box is red at $at ms: $r $g $bl")
                assertTrue(RealFfmpeg.diff(a, b, 0, (180 * .82).toInt(), 320, (180 * .95).toInt()) > 8, "the bottom strip is blurred at $at ms")
                assertTrue(RealFfmpeg.diff(a, b, 20, 50, 220, 120) < 4, "the rest of the picture stays as it was at $at ms")
            }
            assertTrue(RealFfmpeg.diff(RealFfmpeg.frame(ffmpeg, out, 1_000, dir), RealFfmpeg.frame(ffmpeg, out, 3_000, dir), 20, 50, 220, 120) > 4,
                "the picture moves on (not one frame held)")
        } finally {
            dir.deleteRecursively()
        }
    }
}
