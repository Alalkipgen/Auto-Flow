package io.github.alalkipgen.autoflow.media.ocr

import io.github.alalkipgen.autoflow.core.recap.SrtCue
import io.github.alalkipgen.autoflow.core.subtitles.OcrDedupe
import io.github.alalkipgen.autoflow.media.render.BurnLength
import io.github.alalkipgen.autoflow.media.render.BurnLook
import io.github.alalkipgen.autoflow.media.render.BurnSize
import io.github.alalkipgen.autoflow.media.render.FontInfo
import io.github.alalkipgen.autoflow.media.render.RealFfmpeg
import io.github.alalkipgen.autoflow.media.render.SubtitleBurn
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The sheet command, and with a real ffmpeg a 1280×534 picture with one cue burned in by
 * [SubtitleBurn] — the text is on exactly the strips whose times are inside the cue, the sheets have the planned size.
 */
class OcrSheetsTest {
    @Test
    fun theCommandSamplesCropsScalesAndStacks() {
        val s = OcrSheets(fps = 2.0, rows = 4, width = 768, bottomShare = 0.32)
        assertEquals("fps=2:round=up,crop=iw:ih*0.32:0:ih-ih*0.32,scale=768:-2,tile=1x4:padding=6:color=magenta", s.filter())
        assertEquals(listOf("-y", "-nostdin", "-ss", "1.500", "-t", "4.000", "-i", "in.mp4", "-an", "-sn", "-dn", "-vf", s.filter(),
            "-q:v", "2", "-f", "image2", "s/%04d.jpg"), s.args("in.mp4", 1_500, 4_000, "s/%04d.jpg"))
        assertEquals("fps=2:round=up,select='eq(n,0)+eq(n,3)',crop=iw:ih*0.32:0:ih-ih*0.32,scale=768:-2,tile=1x4:padding=6:color=magenta", s.filter(listOf(0, 3)))
        assertEquals(listOf("-vf", s.filter(listOf(0, 3)), "-frames:v", "1", "-q:v", "2"), s.args("in.mp4", 0, 2_000, "p.jpg", listOf(0, 3)).drop(11).take(6))
        assertEquals(listOf("-y", "-nostdin", "-ss", "60.000", "-t", "60.000", "-i", "in.mp4", "-an", "-sn", "-dn", "-vf",
            "fps=2:round=up,crop=iw:ih*0.32:0:ih-ih*0.32,scale=640:84,format=gray", "-f", "rawvideo", "scan.gray"),
            s.scanArgs("in.mp4", 60_000, 60_000, 640, 84, "scan.gray"))
        // The picked strips as raw RGB for on-device OCR, one frame each.
        assertEquals(listOf("-y", "-nostdin", "-ss", "1.500", "-t", "4.000", "-i", "in.mp4", "-an", "-sn", "-dn", "-vf",
            "fps=2:round=up,select='eq(n,0)+eq(n,3)',crop=iw:ih*0.32:0:ih-ih*0.32,scale=1280:170,format=rgb24",
            "-fps_mode", "passthrough", "-f", "rawvideo", "s.rgb"), s.stripArgs("in.mp4", 1_500, 4_000, listOf(0, 3), 1280, 170, "s.rgb"))
        assertEquals(1280 to 170, s.bandSize(1280, 534), "the film's width, the band's share of its height, even sides")
        assertEquals(1280 to 230, s.bandSize(1920, 1080), "at most 1280 wide")
        assertEquals(640 to 96, s.bandSize(640, 300))
        assertEquals(1280 to 230, s.bandSize(0, 0), "unknown size: a 16:9 picture 1280 wide")
        assertEquals(500, s.stepMs)
        assertEquals(1_500L + 6 * 500, s.atMs(1_500, 1, 2))
        assertEquals(3, s.sheets(4_600))
        assertEquals(2, s.sheets(4_000))
        // No picked frame is a caller's mistake, not an ffmpeg command with `select=''`.
        kotlin.test.assertFailsWith<IllegalArgumentException> { s.filter(emptyList()) }
        kotlin.test.assertFailsWith<IllegalArgumentException> { s.stripFilter(emptyList(), 1280, 170) }
    }

    /** Bright pixels in a strip: burned white text on a black picture (magenta is not bright enough in green). */
    private fun bright(img: BufferedImage, top: Int, height: Int): Int {
        var n = 0
        for (y in top until top + height) for (x in 0 until img.width) {
            val p = img.getRGB(x, y)
            if (((p shr 16) and 0xFF) > 200 && ((p shr 8) and 0xFF) > 200 && (p and 0xFF) > 200) n++
        }
        return n
    }

    @Test
    fun burnedTextIsOnTheStripsInsideItsCue() {
        val (ffmpeg, _) = RealFfmpeg.orSkip("OcrSheetsTest") ?: return
        val dir = RealFfmpeg.tempDir("ocr")
        val font = RealFfmpeg.anyFont() ?: error("no TrueType font for the burned text")
        val info = FontInfo.parse(font.readBytes())!!
        File(dir, "fonts").mkdirs(); font.copyTo(File(dir, "fonts/${font.name}"))
        RealFfmpeg.ok(listOf(ffmpeg, "-hide_banner", "-y", "-nostdin", "-f", "lavfi", "-i", "color=c=black:s=1280x534:r=24:d=4",
            "-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p", "src.mp4"), dir)
        File(dir, "a.ass").writeText(SubtitleBurn.ass(listOf(SrtCue(800, 1_700, "You're a jerk, Thom.")), 1280, 534, info.family,
            BurnLook.CLEAN, BurnSize.MEDIUM, BurnLength.LONG, info.assScale))
        RealFfmpeg.ok(listOf(ffmpeg, "-hide_banner", "-y", "-nostdin", "-i", "src.mp4", "-vf", "ass=a.ass:fontsdir=fonts",
            "-c:v", "libx264", "-preset", "ultrafast", "-crf", "20", "-pix_fmt", "yuv420p", "burned.mp4"), dir)
        File(dir, "s").mkdirs()
        val sheets = OcrSheets(fps = 2.0, rows = 4)
        RealFfmpeg.ok(listOf(ffmpeg, "-hide_banner") + sheets.args("burned.mp4", 0, 4_000, "s/%04d.jpg"), dir)

        val files = File(dir, "s").listFiles()!!.sortedBy { it.name }
        assertEquals(sheets.sheets(4_000), files.size)
        val strip = (534 * 0.32 * 768 / 1280).toInt() // ≈ 102: the cropped band scaled to 768 wide
        val first = ImageIO.read(files[0])
        assertEquals(768, first.width)
        assertEquals(true, kotlin.math.abs(first.height - (4 * strip + 3 * 6)) <= 4, "sheet height ${first.height}")
        val h = (first.height - 3 * 6) / 4
        val lit = files.flatMapIndexed { k, f -> val img = ImageIO.read(f); (0 until 4).map { j -> sheets.atMs(0, k, j) to bright(img, j * (h + 6), h) } }
        // Strips at 0, 0.5 … 3.5 s: the cue (0.8–1.7 s) is on the 1.0 and 1.5 s strips only.
        assertEquals(listOf(1_000L, 1_500L), lit.filter { it.second > 30 }.map { it.first }, lit.toString())

        // The scan sees the cue start and end; only those frames are stacked on one sheet.
        val (width, height) = OcrDedupe.size(1280, 534, 0.32)
        RealFfmpeg.ok(listOf(ffmpeg, "-hide_banner") + sheets.scanArgs("burned.mp4", 0, 4_000, width, height, "scan.gray"), dir)
        val gray = File(dir, "scan.gray").readBytes()
        val dedupe = OcrDedupe(width, height)
        for (i in 0 until gray.size / (width * height)) dedupe.add(gray, i * width * height)
        assertEquals(8, dedupe.count)
        assertEquals(listOf(0, 2, 4), dedupe.reps, "blank, the cue at 1.0 s, blank again at 2.0 s")
        assertEquals(listOf(0, 1, 4, 5, 6, 7), dedupe.faint)
        RealFfmpeg.ok(listOf(ffmpeg, "-hide_banner") + sheets.args("burned.mp4", 0, 2_500, "picked-%02d.jpg", dedupe.reps), dir)
        assertEquals(listOf("picked-01.jpg"), dir.list()!!.filter { it.startsWith("picked") })
        val picked = ImageIO.read(File(dir, "picked-01.jpg"))
        assertEquals(first.height, picked.height, "a short sheet keeps its size")
        assertEquals(listOf(false, true, false), (0 until 3).map { j -> bright(picked, j * (h + 6), h) > 30 })

        // The same picks as raw RGB strips at the band size, exactly one frame per pick.
        val (bw, bh) = sheets.bandSize(1280, 534)
        RealFfmpeg.ok(listOf(ffmpeg, "-hide_banner") + sheets.stripArgs("burned.mp4", 0, 2_500, dedupe.reps, bw, bh, "picked.rgb"), dir)
        val rgb = File(dir, "picked.rgb").readBytes()
        assertEquals(3 * bw * bh * 3, rgb.size, "three strips")
        val lit2 = (0 until 3).map { j ->
            var n = 0
            for (i in 0 until bw * bh) { val o = (j * bw * bh + i) * 3; if ((0..2).all { rgb[o + it].toInt() and 0xFF > 200 }) n++ }
            n > 30
        }
        assertEquals(listOf(false, true, false), lit2)
        dir.deleteRecursively()
    }
}
