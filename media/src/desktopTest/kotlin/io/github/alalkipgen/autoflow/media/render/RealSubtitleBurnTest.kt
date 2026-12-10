package io.github.alalkipgen.autoflow.media.render

import io.github.alalkipgen.autoflow.core.model.Ratio
import io.github.alalkipgen.autoflow.core.recap.SrtCue
import io.github.alalkipgen.autoflow.core.text.WordTiming
import java.awt.image.BufferedImage
import java.io.File
import java.util.Base64
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Subtitle burn with a real ffmpeg: a 640×266 23.976 fps source with AAC sound, burned by [SubtitleBurn.args] as the task runs
 * it — the size, frame rate and sound codec are kept, and the text is on screen exactly while its cue runs (±1 frame).
 * Word karaoke's `\k` steps keep libass's Burmese shaping: a fully lit line draws the plain line's very glyphs.
 */
class RealSubtitleBurnTest {
    private val cue = SrtCue(1_000, 2_500, "HELLO WORLD")

    /** Bright pixels in the lower half: burned white text on a black picture. */
    private fun textPixels(img: BufferedImage): Int {
        var n = 0
        for (y in img.height / 2 until img.height) for (x in 0 until img.width) {
            val p = img.getRGB(x, y)
            if (((p shr 16) and 0xFF) + ((p shr 8) and 0xFF) + (p and 0xFF) > 600) n++
        }
        return n
    }

    @Test
    fun burnKeepsPictureAndSoundAndCueTimes() {
        val (ffmpeg, ffprobe) = RealFfmpeg.orSkip("RealSubtitleBurnTest") ?: return
        val dir = RealFfmpeg.tempDir("burn")
        val font = RealFfmpeg.anyFont() ?: error("no TrueType font for the burned text")
        val info = FontInfo.parse(font.readBytes())!!
        File(dir, ".cache/fonts").mkdirs(); font.copyTo(File(dir, ".cache/fonts/${font.name}"))
        File(dir, "source").mkdirs()
        RealFfmpeg.ok(listOf(ffmpeg, "-hide_banner", "-y", "-nostdin", "-f", "lavfi", "-i", "color=c=black:s=640x266:r=24000/1001:d=4",
            "-f", "lavfi", "-i", "sine=f=440:d=4", "-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p", "-c:a", "aac",
            "-shortest", "source/in.mp4"), dir)
        File(dir, ".cache/burn").mkdirs()
        File(dir, ".cache/burn/a.ass").writeText(SubtitleBurn.ass(listOf(cue), 640, 266, info.family, BurnLook.BOXED, BurnSize.LARGE, BurnLength.LONG, info.assScale))

        val args = SubtitleBurn.args("source/in.mp4", ".cache/burn/a.ass", ".cache/fonts", "aac", "ultrafast", 20)
        RealFfmpeg.ok(listOf(ffmpeg, "-hide_banner") + args.map { if (it == MediaTaskJob.PART) "out.mp4" else it }, dir)
        val out = File(dir, "out.mp4")

        val (code, probe) = RealFfmpeg.run(listOf(ffprobe, "-v", "error", "-show_entries", "stream=codec_type,codec_name,width,height,r_frame_rate",
            "-of", "csv=p=0", out.path))
        assertEquals(0, code, probe)
        val lines = probe.trim().lines()
        assertTrue(lines.any { it.startsWith("h264,video,640,266,24000/1001") }, probe)
        assertTrue(lines.any { it.startsWith("aac,audio") }, probe)
        assertTrue(kotlin.math.abs(RealFfmpeg.durationMs(ffprobe, out) - 4_000) < 150, "duration")

        val frame = 1001.0 / 24.0
        fun at(ms: Double) = textPixels(RealFfmpeg.frame(ffmpeg, out, ms.toLong(), dir))
        assertEquals(0, at(500.0), "before the cue")
        assertEquals(0, at(cue.startMs - 1.5 * frame), "one frame before the start")
        assertTrue(at(cue.startMs + 1.5 * frame) > 50, "one frame after the start")
        assertTrue(at(1_800.0) > 50, "inside the cue")
        assertTrue(at(cue.endMs - 1.5 * frame) > 50, "one frame before the end")
        assertEquals(0, at(cue.endMs + 1.5 * frame), "one frame after the end")

        // Check one frame: the same text from the source at a cue time, nothing outside.
        RealFfmpeg.ok(listOf(ffmpeg, "-hide_banner") + SubtitleBurn.frameArgs("source/in.mp4", ".cache/burn/a.ass", ".cache/fonts", 1_800, "f1.png"), dir)
        RealFfmpeg.ok(listOf(ffmpeg, "-hide_banner") + SubtitleBurn.frameArgs("source/in.mp4", ".cache/burn/a.ass", ".cache/fonts", 3_200, "f2.png"), dir)
        assertTrue(textPixels(ImageIO.read(File(dir, "f1.png"))) > 50, "check frame inside")
        assertEquals(0, textPixels(ImageIO.read(File(dir, "f2.png"))), "check frame outside")
        dir.deleteRecursively()
    }

    /** Pixels off the grey (anything drawn), and the bright ones (lit fill). */
    private fun ink(img: BufferedImage): Pair<Set<Int>, Int> {
        val drawn = mutableSetOf<Int>()
        var bright = 0
        for (y in 0 until img.height) for (x in 0 until img.width) {
            val p = img.getRGB(x, y)
            val c = listOf((p shr 16) and 0xFF, (p shr 8) and 0xFF, p and 0xFF)
            if (c.any { kotlin.math.abs(it - 128) > 24 }) drawn += y * img.width + x
            if (c.all { it > 240 }) bright++
        }
        return drawn to bright
    }

    @Test
    fun aFullyLitKaraokeLineHasThePlainLinesGlyphs() {
        val (ffmpeg, _) = RealFfmpeg.orSkip("RealSubtitleBurnTest") ?: return
        val dir = RealFfmpeg.tempDir("karaoke")
        val bytes = Base64.getMimeDecoder().decode(File("../fonts/Pyidaungsu-Regular.ttf.b64").readBytes())
        File(dir, "fonts").mkdirs(); File(dir, "fonts/p.ttf").writeBytes(bytes)
        val info = FontInfo.parse(bytes)!!
        // Pre-base vowels, medials, a stacked consonant, a kinzi and digits.
        val text = "ကြွေးကျော် သမ္မတ အင်္ဂလိပ် ၂၀၂၆"
        val cue = SrtCue(0, 4_000, text)
        val plain = Overlay(text, 0, 4_000, info.family, 64)
        val sung = plain.copy(karaoke = WordKaraoke.steps(cue, listOf(cue), WordTiming.interpolate(text, 1_000, 3_000))!!.single())
        fun frame(o: Overlay, ms: Long, name: String, ass: (String) -> String = { it }): Pair<Set<Int>, Int> {
            File(dir, "$name.ass").writeText(ass(AssWriter.write(listOf(o), Output(Ratio.R16_9, 960, 240, 0, Quality.EXPORT, "")) { info.assScale }))
            RealFfmpeg.ok(listOf(ffmpeg, "-hide_banner", "-v", "error", "-y", "-nostdin", "-f", "lavfi", "-i", "color=c=0x808080:s=960x240:r=25:d=4",
                "-vf", "ass=$name.ass:fontsdir=fonts", "-ss", "%.3f".format(ms / 1000.0), "-frames:v", "1", "$name.png"), dir)
            return ink(ImageIO.read(File(dir, "$name.png")))
        }
        // The same glyphs in the same places: every drawn pixel of each frame within a pixel of the other's. libass draws
        // each step's outline on its own, so the edges' anti-aliasing may differ by a pixel; a broken cluster moves glyphs.
        fun near(a: Set<Int>, b: Set<Int>) = a.count { p -> (-1..1).none { dy -> (-1..1).any { dx -> (p + dy * 960 + dx) in b } } }
        fun assertSameGlyphs(a: Set<Int>, b: Set<Int>, what: String) {
            assertEquals(0, near(a, b), what)
            assertEquals(0, near(b, a), what)
        }
        val (glyphs, bright) = frame(plain, 3_600, "plain")
        assertTrue(bright > 500, "the plain line is drawn")
        val (lit, litBright) = frame(sung, 3_600, "lit")
        assertSameGlyphs(glyphs, lit, "every step lit: the plain line's glyphs")
        assertTrue(kotlin.math.abs(litBright - bright) < bright / 20, "every step lit: as bright as the plain line ($litBright, $bright)")
        val (dim, dimBright) = frame(sung, 400, "dim")
        assertSameGlyphs(glyphs, dim, "before the first step: the same glyphs, dimmed")
        assertEquals(0, dimBright)
        val half = frame(sung, 2_000, "half").second
        assertTrue(half in 1 until bright, "half way: some syllables lit ($half of $bright)")
        // The check sees a broken cluster: a step inside ကြ splits its shaping.
        val (broken, _) = frame(sung, 3_600, "broken") { it.replaceFirst("}ကြ", "}က{\\k5}ြ") }
        assertTrue(near(broken, glyphs) > 1_000, "a step inside a syllable moves its glyphs")
        dir.deleteRecursively()
    }
}
