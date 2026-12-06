package io.github.alalkipgen.autoflow.media.render

import io.github.alalkipgen.autoflow.core.model.LyricPosition
import io.github.alalkipgen.autoflow.core.model.Mode
import io.github.alalkipgen.autoflow.core.model.Project
import io.github.alalkipgen.autoflow.core.model.ProjectSettings
import io.github.alalkipgen.autoflow.core.model.Ratio
import io.github.alalkipgen.autoflow.core.model.Shot
import io.github.alalkipgen.autoflow.core.recap.CaptionPlace
import io.github.alalkipgen.autoflow.core.recap.CaptionSize
import io.github.alalkipgen.autoflow.core.recap.CaptionStyle
import io.github.alalkipgen.autoflow.core.recap.RecapV2
import io.github.alalkipgen.autoflow.core.recap.SrtCue
import java.awt.image.BufferedImage
import java.io.File
import java.util.Base64
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

/**
 * Caption Fit and Caption Place with a real libass, the built-in fonts only (no system font): every tool's caption at
 * 9:16, 16:9 and 1:1, in Burmese and English, at every size up to a custom 3.0, Short and Long, stays inside the frame
 * and the safe width, and inside the block the preview draws ([CaptionLayout.block]); a boxed caption's box is that
 * block to the pixel; and with an empty fontconfig (as Android's ffmpeg, built without it) Latin text in Noto Sans
 * Myanmar is drawn in Pyidaungsu, not as ☐.
 */
class CaptionFitFfmpegTest {
    private val dir = RealFfmpeg.tempDir("caption-fit")
    private val fonts = File(dir, "fonts").apply { mkdirs() }
    private val scales = mutableMapOf<String, Double>()

    init {
        listOf("Pyidaungsu-Regular", "NotoSansMyanmar-Regular").forEach { name ->
            val bytes = Base64.getMimeDecoder().decode(File("../fonts/$name.ttf.b64").readBytes())
            File(fonts, "$name.ttf").writeBytes(bytes)
            FontInfo.parse(bytes)!!.let { scales[it.family] = it.assScale }
        }
        File(dir, "empty.conf").writeText("<?xml version=\"1.0\"?><fontconfig><cachedir>${File(dir, "fc").path}</cachedir></fontconfig>")
    }

    @AfterTest fun clean() { dir.deleteRecursively() }

    private val burmese = "ဒီဇာတ်ကားရဲ့ အဓိက ဇာတ်ကောင်ဟာ သူ့မိသားစုကို ကာကွယ်ဖို့ အရာအားလုံးကို စွန့်လွှတ်ခဲ့ပြီး ကြည့်ရှုသူများကို အံ့သြစေခဲ့ပါတယ်"
    private val english = "The hero gives up everything to protect his family and the ending surprises everyone watching tonight"
    private val frames = listOf(1080 to 1920, 1920 to 1080, 1080 to 1080)
    private val families = listOf("Pyidaungsu", "Noto Sans Myanmar")

    /** The first frame of [overlays] (each shown from 0, no fade) drawn by libass on grey from [fontsDir] only (fontconfig empty). */
    private fun render(ffmpeg: String, overlays: List<Overlay>, w: Int, h: Int, fontsDir: File = fonts, name: String = "a"): BufferedImage {
        val shown = overlays.map { it.copy(startMs = 0, endMs = 1_000, anim = Anim.NONE) }
        val ass = File(dir, "$name.ass").apply { writeText(AssWriter.write(shown, Output(Ratio.R16_9, w, h, 0, Quality.EXPORT, "")) { scales[it] }) }
        val png = File(dir, "$name.png")
        val pb = ProcessBuilder(ffmpeg, "-hide_banner", "-v", "error", "-y", "-nostdin", "-f", "lavfi", "-i", "color=c=0x808080:s=${w}x${h}:d=1",
            "-vf", "ass=${ass.name}:fontsdir=${fontsDir.relativeTo(dir).path}", "-frames:v", "1", png.name).directory(dir).redirectErrorStream(true)
        pb.environment()["FONTCONFIG_FILE"] = File(dir, "empty.conf").path
        val p = pb.start()
        val log = p.inputStream.bufferedReader().readText()
        assertTrue(p.waitFor(60, TimeUnit.SECONDS) && p.exitValue() == 0, log)
        return ImageIO.read(png)
    }

    /** The bounding box (left, top, right, bottom; exclusive) of everything drawn on the grey, or null. */
    private fun ink(img: BufferedImage): IntArray? {
        var l = Int.MAX_VALUE; var t = Int.MAX_VALUE; var r = -1; var b = -1
        for (y in 0 until img.height) for (x in 0 until img.width) {
            val p = img.getRGB(x, y)
            if (maxOf(kotlin.math.abs(((p shr 16) and 0xFF) - 128), kotlin.math.abs(((p shr 8) and 0xFF) - 128), kotlin.math.abs((p and 0xFF) - 128)) > 24) { l = minOf(l, x); t = minOf(t, y); r = maxOf(r, x + 1); b = maxOf(b, y + 1) }
        }
        return if (r < 0) null else intArrayOf(l, t, r, b)
    }

    /**
     * Drawn inside the frame, within the safe width, and inside the block the preview draws, give or take the ink a
     * glyph draws past its advance ([CaptionLayout.OVERHANG] of the em; a medial ra hangs left) and 3 px of rounding.
     */
    private fun assertPlaced(ffmpeg: String, o: Overlay, w: Int, h: Int, what: String, safe: Boolean = true) {
        val slack = 3 + (CaptionLayout.OVERHANG * o.sizePx).toInt()
        val box = ink(render(ffmpeg, listOf(o), w, h)) ?: error("$what: nothing drawn")
        val block = CaptionLayout.block(o, w, h, scales[o.font])
        val side = CaptionLayout.insets(w, h).side
        assertTrue(box[0] >= 0 && box[1] >= 0 && box[2] <= w && box[3] <= h, "$what: outside the frame ${box.toList()}")
        if (safe) assertTrue(box[0] >= w * side - 3 && box[2] <= w * (1 - side) + 3, "$what: wider than the safe area ${box.toList()} in ${w}x$h")
        assertTrue(box[0] >= block.left - slack && box[1] >= block.top - slack && box[2] <= block.left + block.width + slack &&
            box[3] <= block.top + block.height + slack, "$what: ${box.toList()} outside the preview's block $block")
    }

    @Test
    fun everyToolsCaptionFitsInEveryFrameLanguageAndSize() {
        val (ffmpeg, _) = RealFfmpeg.orSkip("CaptionFitFfmpegTest") ?: return
        val sizes = listOf(CaptionStyle(size = CaptionSize.S), CaptionStyle(), CaptionStyle(size = CaptionSize.L), CaptionStyle(customSizeFactor = 3f))
        for ((w, h) in frames) for (family in families) for (text in listOf(burmese, english)) for (style in sizes) for (length in BurnLength.entries) {
            // Dubbing, Quick Dub, Subtitles, Quick Subtitles and Shorts burn these overlays.
            val burn = SubtitleBurn.overlays(listOf(SrtCue(0, 20_000, text)), w, h, family, style, length, maxLines = 2)
            assertTrue(burn.isNotEmpty())
            assertPlaced(ffmpeg, burn.maxBy { it.text.length }, w, h, "burn ${w}x$h $family ${style.effectiveSizeFactor} $length ${text.take(8)}")
        }
        val output = { w: Int, h: Int -> Output(Ratio.R16_9, w, h, 30, Quality.EXPORT, "") }
        for ((w, h) in frames) for (family in families) for (style in listOf(CaptionStyle(box = true), CaptionStyle(customSizeFactor = 3f))) {
            // Movie Recap and Quick Recap: the chunk editor's chunks, drawn as the export draws them.
            val recap = RecapV2(captionStyle = style)
            val chunks = RecapRender.captionChunks(burmese, recap, output(w, h), family)
            val o = RecapRender.captionOverlay(recap, output(w, h), SrtCue(0, 1_000, chunks.maxBy { it.length }), family)
            assertPlaced(ffmpeg, o, w, h, "recap ${w}x$h $family ${style.effectiveSizeFactor}")
        }
        for (ratio in listOf(Ratio.R9_16, Ratio.R16_9, Ratio.R1_1)) for (family in families) {
            // Music Video lyrics and the title card.
            val p = Project(id = "p", name = "mv", mode = Mode.MUSIC_VIDEO, createdAt = Instant.parse("2026-12-01T00:00:00Z"),
                updatedAt = Instant.parse("2026-12-01T00:00:00Z"),
                settings = ProjectSettings(ratio = ratio, durationMs = 8_000, titleCard = burmese.take(40), lyricStyle = CaptionStyle(customSizeFactor = 2f)),
                shots = listOf(Shot(1, 0, 8_000, lyricsMy = burmese)))
            val g = ProjectRender.graph(p, Quality.EXPORT, null, { null }, family)
            g.overlays.forEach { o -> assertPlaced(ffmpeg, o, g.output.width, g.output.height, "mv $ratio $family ${o.text.take(8)}") }
        }
    }

    /** Caption Place: Top, Middle and a far nudge stay inside the frame in libass too. */
    @Test
    fun placedCaptionsStayInsideTheFrame() {
        val (ffmpeg, _) = RealFfmpeg.orSkip("CaptionFitFfmpegTest") ?: return
        val places = listOf(CaptionPlace(LyricPosition.TOP), CaptionPlace(LyricPosition.MIDDLE), CaptionPlace(dx = 45, dy = 45),
            CaptionPlace(LyricPosition.TOP, dx = -45, dy = -45))
        for ((w, h) in frames) for (place in places) {
            val o = SubtitleBurn.overlays(listOf(SrtCue(0, 1_000, burmese)), w, h, "Pyidaungsu", CaptionStyle(box = true, place = place),
                BurnLength.SHORT, maxLines = 2).first()
            // A nudge may leave the safe area, never the frame.
            assertPlaced(ffmpeg, o, w, h, "place $place ${w}x$h", safe = place.dx == 0)
        }
    }

    /** Preview = render: a boxed caption is one box, exactly the block the preview draws, with its padding. */
    @Test
    fun theBoxIsThePreviewsBlock() {
        val (ffmpeg, _) = RealFfmpeg.orSkip("CaptionFitFfmpegTest") ?: return
        for ((w, h) in frames) for (family in families) {
            val o = SubtitleBurn.overlays(listOf(SrtCue(0, 1_000, burmese)), w, h, family, CaptionStyle(box = true), BurnLength.LONG, maxLines = 2).first()
            assertEquals(2, o.text.lines().size, o.text)
            val box = ink(render(ffmpeg, listOf(o), w, h))!!
            val b = CaptionLayout.block(o, w, h, scales[family])
            listOf(box[0] - b.left, box[1] - b.top, box[2] - (b.left + b.width), box[3] - (b.top + b.height)).forEach { d ->
                assertTrue(kotlin.math.abs(d) <= 1, "${w}x$h $family: box ${box.toList()} vs block $b")
            }
        }
    }

    /** Android's ffmpeg has no fontconfig: Noto Sans Myanmar's missing Latin and digits come from Pyidaungsu, not ☐. */
    @Test
    fun withoutFontconfigLatinInNotoIsDrawnInPyidaungsu() {
        val (ffmpeg, _) = RealFfmpeg.orSkip("CaptionFitFfmpegTest") ?: return
        val inNoto = render(ffmpeg, listOf(Overlay("Hello 2026", 0, 1_000, "Noto Sans Myanmar", 80)), 960, 300, name = "noto")
        val inPy = render(ffmpeg, listOf(Overlay("Hello 2026", 0, 1_000, "Pyidaungsu", 80)), 960, 300, name = "py")
        val a = ink(inNoto)!!; val b = ink(inPy)!!
        // The same letters across (the line's height is Noto's, so they sit a little lower).
        assertTrue(listOf(0, 2).all { kotlin.math.abs(a[it] - b[it]) <= 2 }, "Noto ${a.toList()} vs Pyidaungsu ${b.toList()}")
        // Without Pyidaungsu beside it, libass draws ☐ boxes: a different picture.
        val onlyNoto = File(dir, "only").apply { mkdirs(); File(fonts, "NotoSansMyanmar-Regular.ttf").copyTo(File(this, "n.ttf")) }
        val tofu = ink(render(ffmpeg, listOf(Overlay("Hello 2026", 0, 1_000, "Noto Sans Myanmar", 80)), 960, 300, onlyNoto, "tofu"))
        assertTrue(tofu == null || !listOf(0, 2).all { kotlin.math.abs(tofu[it] - b[it]) <= 2 }, "no fallback font: not the same letters")
    }
}
