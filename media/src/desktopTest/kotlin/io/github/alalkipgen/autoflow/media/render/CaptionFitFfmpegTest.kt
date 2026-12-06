package io.github.alalkipgen.autoflow.media.render

import io.github.alalkipgen.autoflow.core.lyrics.LyricLine
import io.github.alalkipgen.autoflow.core.model.Mode
import io.github.alalkipgen.autoflow.core.model.Project
import io.github.alalkipgen.autoflow.core.model.ProjectSettings
import io.github.alalkipgen.autoflow.core.model.Ratio
import io.github.alalkipgen.autoflow.core.recap.CaptionStyle
import io.github.alalkipgen.autoflow.core.recap.SrtCue
import java.awt.image.BufferedImage
import java.io.File
import java.util.Base64
import javax.imageio.ImageIO
import io.github.alalkipgen.autoflow.core.text.CaptionWidth
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlin.time.Instant

/**
 * Caption fit with the real libass and the built-in fonts: every caption — Burmese, English and both mixed, Small to a
 * 3× custom size, outline or box, Long and Short, in 9:16, 16:9 and 1:1 — is drawn inside the safe area's sides and
 * the frame, clear of a bottom-right logo; the karaoke's sung line and next line never overlap.
 */
class CaptionFitFfmpegTest {
    private val texts = listOf(
        "ကြည့်ရှုသူများအတွက် ဇာတ်လမ်းအကျဉ်းချုပ်ကို ပြည့်ပြည့်စုံစုံ ပြောပြပေးပါမယ်။ ကန့်သတ်ချက်တွေ မြင့်မားလာတယ်။",
        "The hero walks into the city, looking for his old friend, and nobody there remembers his name anymore.",
        "ဒီဇာတ်ကားကို Netflix မှာ 3 ခုပါ ကြည့်လို့ရတယ်၊ OK ဆိုရင် subscribe လုပ်ပေးပါ။",
    )
    private val frames = listOf(540 to 960, 960 to 540, 540 to 540)
    private val styles = listOf(
        CaptionStyle(size = io.github.alalkipgen.autoflow.core.recap.CaptionSize.S),
        CaptionStyle(),
        CaptionStyle(customSizeFactor = 1.4f, box = true),
        CaptionStyle(customSizeFactor = 3f),
        CaptionStyle(customSizeFactor = 3f, box = true),
    )

    private class Font(val file: File, val info: FontInfo)

    /** The built-in fonts from fonts/ (Pyidaungsu, Noto Sans Myanmar), each alone in its own fonts folder. */
    private fun fonts(dir: File): List<Pair<File, FontInfo>> = listOf("Pyidaungsu-Regular", "NotoSansMyanmar-Regular").mapNotNull { name ->
        val b64 = listOf("../fonts", "../../fonts", "fonts").map { File(it, "$name.ttf.b64") }.firstOrNull { it.isFile } ?: return@mapNotNull null
        val bytes = Base64.getMimeDecoder().decode(b64.readText())
        val folder = File(dir, "fonts-$name").apply { mkdirs() }
        File(folder, "$name.ttf").writeBytes(bytes)
        folder to FontInfo.parse(bytes)!!
    }

    /** [ass] drawn on black at [atMs] (w × h). */
    private fun draw(ffmpeg: String, dir: File, fonts: File, ass: String, w: Int, h: Int, atMs: Long, name: String): BufferedImage {
        val a = File(dir, "$name.ass").apply { writeText(ass) }
        val png = File(dir, "$name.png")
        RealFfmpeg.ok(listOf(ffmpeg, "-hide_banner", "-y", "-nostdin", "-f", "lavfi", "-i", "color=c=black:s=${w}x${h}:d=30",
            "-ss", "%.3f".format(atMs / 1000.0), "-vf", "ass=filename=${a.path}:fontsdir=${fonts.path}", "-frames:v", "1", png.path))
        return ImageIO.read(png)
    }

    /** The box around every pixel brighter than [min] (sum of RGB): left, top, right, bottom; null = none. */
    private fun ink(img: BufferedImage, min: Int = 90): IntArray? {
        var l = img.width; var t = img.height; var r = -1; var b = -1
        for (y in 0 until img.height) for (x in 0 until img.width) {
            val p = img.getRGB(x, y)
            if (((p shr 16) and 0xFF) + ((p shr 8) and 0xFF) + (p and 0xFF) >= min) { l = minOf(l, x); t = minOf(t, y); r = maxOf(r, x); b = maxOf(b, y) }
        }
        return if (r < 0) null else intArrayOf(l, t, r, b)
    }

    @Test
    fun everyCaptionIsInsideTheSafeAreaAndClearOfTheLogo() {
        val (ffmpeg, _) = RealFfmpeg.orSkip("CaptionFitFfmpegTest") ?: return
        val dir = RealFfmpeg.tempDir("caption-fit")
        try {
            val fonts = fonts(dir).ifEmpty { fail("the built-in fonts are missing") }
            var n = 0
            for ((folder, info) in fonts) for ((w, h) in frames) for (text in texts) for (style in styles) for (length in BurnLength.entries) {
                val logo = SafeArea.markRect(io.github.alalkipgen.autoflow.core.recap.WatermarkAnchor.BOTTOM_RIGHT, 22, Output(Ratio.R16_9, w, h, 0, Quality.EXPORT, ""), 0.5f)
                val overlays = SubtitleBurn.overlays(listOf(SrtCue(0, 20_000, text)), w, h, info.family, style, length.share(0.65), maxLines = 2, logo = logo)
                // Each part alone, at its own time.
                val o = overlays.maxBy { CaptionWidth.widestLineEm(it.text) }
                val ass = AssWriter.write(listOf(o), Output(Ratio.R16_9, w, h, 0, Quality.EXPORT, "")) { info.assScale }
                val img = draw(ffmpeg, dir, folder, ass, w, h, (o.startMs + o.endMs) / 2, "c${n++}")
                val box = ink(img) ?: fail("nothing drawn: ${info.family} ${w}x${h} $style: ${o.text}")
                val side = SafeArea.of(w, h).side * w
                val what = "${info.family} ${w}x${h} $style $length: ${o.text}"
                assertTrue(box[0] >= side - 2 && box[2] <= w - side + 2, "outside the safe sides (${box.toList()}, side ${side}): $what")
                assertTrue(box[1] >= 0 && box[3] < h, "outside the frame: $what")
                val lx = logo[0] * w; val ly = logo[1] * h
                val overlapsLogo = box[2] >= lx && box[3] >= ly
                assertTrue(!overlapsLogo, "over the logo (${box.toList()} vs ${lx}, ${ly}): $what")
            }
        } finally { dir.deleteRecursively() }
    }

    @Test
    fun karaokeLinesNeverOverlap() {
        val (ffmpeg, _) = RealFfmpeg.orSkip("CaptionFitFfmpegTest") ?: return
        val dir = RealFfmpeg.tempDir("karaoke-fit")
        try {
            for ((folder, info) in fonts(dir).ifEmpty { fail("the built-in fonts are missing") }) for (ratio in listOf(Ratio.R9_16, Ratio.R16_9)) {
                for (box in listOf(false, true)) {
                    val project = Project(
                        id = "p", name = "k", mode = Mode.MUSIC_VIDEO,
                        createdAt = Instant.parse("2026-11-11T08:00:00Z"), updatedAt = Instant.parse("2026-11-11T08:00:00Z"),
                        settings = ProjectSettings(ratio = ratio, durationMs = 8_000, karaoke = true, lyricStyle = CaptionStyle(box = box)),
                        shots = listOf(io.github.alalkipgen.autoflow.core.model.Shot(1, 0, 8_000)),
                    )
                    val timings = listOf(LyricLine("မိုးတွေ ရွာနေတယ် ကြည့်ပါ", 0, 3_000), LyricLine("ပြည့်စုံတဲ့ ညလေး", 3_000, 6_000))
                    val g = ProjectRender.graph(project, Quality.PREVIEW, null, { null }, info.family, timings)
                    val shown = g.overlays.filter { it.startMs == 0L }
                    // The sung line alone, then the next line alone: their drawn rows must not meet.
                    val rows = shown.map { o ->
                        val ass = AssWriter.write(listOf(o.copy(color = "#FFFFFF", anim = Anim.NONE)), g.output) { info.assScale }
                        ink(draw(ffmpeg, dir, folder, ass, g.output.width, g.output.height, 1_000, "k${info.family.hashCode()}${ratio}${box}${shown.indexOf(o)}"))!!
                    }
                    assertTrue(rows[0][3] < rows[1][1], "${info.family} $ratio box=$box: sung rows ${rows[0][1]}..${rows[0][3]}, next ${rows[1][1]}..${rows[1][3]}")
                    val bottom = g.output.height * (1f - SafeArea.of(g.output).bottom)
                    assertTrue(rows[1][3] <= bottom + 2, "${info.family} $ratio box=$box: the next line below the safe area (${rows[1][3]} > $bottom)")
                }
            }
        } finally { dir.deleteRecursively() }
    }

    /** [ass] drawn with no system fonts at all (as Android's ffmpeg, which has no font fallback): only [fonts]. */
    private fun drawAlone(ffmpeg: String, dir: File, fonts: File, ass: String, w: Int, h: Int, name: String): BufferedImage {
        val conf = File(dir, "fonts.conf").apply { writeText("<?xml version=\"1.0\"?><fontconfig><cachedir>${File(dir, "fc").path}</cachedir></fontconfig>") }
        val a = File(dir, "$name.ass").apply { writeText(ass) }
        val png = File(dir, "$name.png")
        val p = ProcessBuilder(listOf(ffmpeg, "-hide_banner", "-y", "-nostdin", "-f", "lavfi", "-i", "color=c=black:s=${w}x${h}:d=2",
            "-vf", "ass=filename=${a.path}:fontsdir=${fonts.path}", "-frames:v", "1", png.path)).redirectErrorStream(true)
        p.environment()["FONTCONFIG_FILE"] = conf.path
        val proc = p.start()
        val log = proc.inputStream.bufferedReader().readText()
        assertTrue(proc.waitFor() == 0, log)
        return ImageIO.read(png)
    }

    /** Without system fonts a letter the caption font has not (♪) is drawn from another font in the fonts folder. */
    @Test
    fun aLetterTheFontHasNotIsDrawnFromAFallbackFont() {
        val (ffmpeg, _) = RealFfmpeg.orSkip("CaptionFitFfmpegTest") ?: return
        val dir = RealFfmpeg.tempDir("font-fallback")
        try {
            val (folder, burmese) = fonts(dir).firstOrNull { it.second.family.startsWith("Pyidaungsu") } ?: fail("Pyidaungsu is missing")
            val other = RealFfmpeg.anyFont()?.takeIf { f -> FontFallback.Face.of(f.readBytes())?.has(0x266A) == true }
                ?: throw org.junit.AssumptionViolatedException("no font with ♪ on this machine")
            other.copyTo(File(folder, other.name))
            val faces = folder.listFiles()!!.sortedBy { it.name }.mapNotNull { FontFallback.Face.of(it.readBytes()) }
            val fallback = FontFallback(faces)
            val note = faces.first { it.family != burmese.family }
            assertTrue(fallback.forChar(burmese.family, 0x266A) === note)
            assertEquals(emptySet(), fallback.missing(burmese.family, "ကြည့် ♪ Hi"))
            val out = Output(Ratio.R16_9, 400, 200, 0, Quality.EXPORT, "")
            val o = Overlay("♪", 0, 2_000, burmese.family, 80, centerY = 0.5f)
            val scales = faces.associate { it.family to it.assScale }
            val with = ink(drawAlone(ffmpeg, dir, folder, AssWriter.write(listOf(o), out, fallback) { scales[it] }, 400, 200, "with"))!!
            val own = ink(drawAlone(ffmpeg, dir, folder, AssWriter.write(listOf(o.copy(font = note.family)), out) { scales[it] }, 400, 200, "own"))!!
            val box = ink(drawAlone(ffmpeg, dir, folder, AssWriter.write(listOf(o), out) { scales[it] }, 400, 200, "box"))
            assertEquals(own.toList(), with.toList(), "♪ drawn by the fallback font as that font draws it")
            assertTrue(box == null || box.toList() != with.toList(), "without the fallback it is the font's empty box")
        } finally { dir.deleteRecursively() }
    }
}
