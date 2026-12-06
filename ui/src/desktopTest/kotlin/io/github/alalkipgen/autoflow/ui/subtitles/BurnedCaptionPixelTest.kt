package io.github.alalkipgen.autoflow.ui.subtitles

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import io.github.alalkipgen.autoflow.core.model.LyricPosition
import io.github.alalkipgen.autoflow.core.model.Ratio
import io.github.alalkipgen.autoflow.core.recap.CaptionPlace
import io.github.alalkipgen.autoflow.core.recap.CaptionStyle
import io.github.alalkipgen.autoflow.core.recap.SrtCue
import io.github.alalkipgen.autoflow.media.render.AssWriter
import io.github.alalkipgen.autoflow.media.render.FontInfo
import io.github.alalkipgen.autoflow.media.render.Output
import io.github.alalkipgen.autoflow.media.render.Overlay
import io.github.alalkipgen.autoflow.media.render.Quality
import io.github.alalkipgen.autoflow.media.render.RenderCompiler
import io.github.alalkipgen.autoflow.media.render.SubtitleBurn
import io.github.alalkipgen.autoflow.ui.theme.LocalUiFontFamily
import io.github.alalkipgen.autoflow.ui.theme.UiFont
import java.awt.image.BufferedImage
import java.io.File
import java.nio.file.Files
import java.util.Base64
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Preview = render, by the pixels: the Compose [BurnedCaption] preview and a libass frame of the same [Overlay]s, in
 * the same built-in font, on the same grey picture, draw their ink (text with its outline or box) in the same box —
 * every edge within a small tolerance — for outline and box styles, custom sizes and outlines, two-line and
 * Burmese + English captions, in 9:16 and 16:9, at the bottom, the top, the middle and nudged. The preview's text
 * comes from another rasteriser (Skia, not FreeType), so a pixel-exact match is not expected.
 * ffmpeg from `AUTOFLOW_FFMPEG` or PATH; with `AUTOFLOW_EXPECT_FFMPEG=1` (CI) a missing ffmpeg fails.
 */
@OptIn(ExperimentalTestApi::class)
class BurnedCaptionPixelTest {
    private val ffmpeg: String? by lazy {
        listOfNotNull(System.getenv("AUTOFLOW_FFMPEG"), "ffmpeg").firstOrNull { bin ->
            runCatching { ProcessBuilder(bin, "-hide_banner", "-version").redirectErrorStream(true).start().let { it.inputStream.readBytes(); it.waitFor() == 0 } }
                .getOrDefault(false)
        }
    }

    private val grey = 0x80

    private val texts = listOf(
        "ကြည့်ရှုသူများအတွက် ဇာတ်လမ်းအကျဉ်းချုပ်ကို ပြည့်ပြည့်စုံစုံ ပြောပြပေးပါမယ်။",
        "ဒီဇာတ်ကားကို Netflix မှာ 3 ခုပါ ကြည့်လို့ရတယ်",
    )
    private val styles = listOf(
        CaptionStyle(),
        CaptionStyle(box = true),
        CaptionStyle(customSizeFactor = 1.4f, strokeWidth = 8),
        CaptionStyle(customSizeFactor = 2f, box = true),
    )
    private val places = listOf(null, CaptionPlace(LyricPosition.TOP), CaptionPlace(LyricPosition.MIDDLE, dx = 0.1f, dy = 0.05f))

    /** The built-in Pyidaungsu from fonts/ (both draw with it). */
    private fun fontBytes(): ByteArray {
        val b64 = listOf("../fonts", "../../fonts", "fonts").map { File(it, "Pyidaungsu-Regular.ttf.b64") }.firstOrNull { it.isFile }
            ?: fail("fonts/Pyidaungsu-Regular.ttf.b64 is missing")
        return Base64.getMimeDecoder().decode(b64.readText())
    }

    /** The box around every pixel at least [min] (sum of RGB) from the grey: left, top, right, bottom; null = none. */
    private fun ink(img: BufferedImage, min: Int = 90): IntArray? {
        var l = img.width; var t = img.height; var r = -1; var b = -1
        for (y in 0 until img.height) for (x in 0 until img.width) {
            val p = img.getRGB(x, y)
            val d = abs(((p shr 16) and 0xFF) - grey) + abs(((p shr 8) and 0xFF) - grey) + abs((p and 0xFF) - grey)
            if (d >= min) { l = minOf(l, x); t = minOf(t, y); r = maxOf(r, x); b = maxOf(b, y) }
        }
        return if (r < 0) null else intArrayOf(l, t, r, b)
    }

    private fun preview(o: Overlay, w: Int, h: Int, family: androidx.compose.ui.text.font.FontFamily): BufferedImage {
        var image: BufferedImage? = null
        runDesktopComposeUiTest(width = w, height = h) {
            setContent {
                CompositionLocalProvider(LocalUiFontFamily provides family) {
                    Box(Modifier.fillMaxSize().background(Color(0xFF808080))) { BurnedCaption(listOf(o), 1_000, h, "pixel-caption") }
                }
            }
            waitForIdle()
            image = onRoot().captureToImage().toAwtImage()
        }
        return image!!
    }

    private fun render(o: Overlay, w: Int, h: Int, dir: File, fonts: File, scale: Double, name: String): BufferedImage {
        val ass = File(dir, "$name.ass").apply { writeText(AssWriter.write(listOf(o), Output(Ratio.R16_9, w, h, 0, Quality.EXPORT, "")) { scale }) }
        val png = File(dir, "$name.png")
        val p = ProcessBuilder(ffmpeg!!, "-hide_banner", "-loglevel", "error", "-y", "-nostdin", "-f", "lavfi", "-i", "color=c=0x808080:s=${w}x$h:d=2",
            "-ss", "1", "-vf", "format=rgb24,ass=filename=${RenderCompiler.filterPath(ass.path)}:fontsdir=${RenderCompiler.filterPath(fonts.path)}", "-frames:v", "1", png.path).redirectErrorStream(true).start()
        val log = p.inputStream.bufferedReader().readText()
        assertTrue(p.waitFor(60, TimeUnit.SECONDS) && p.exitValue() == 0, log)
        return ImageIO.read(png)
    }

    @Test
    fun thePreviewDrawsEachCaptionWhereTheRenderDoes() {
        if (ffmpeg == null) {
            if (System.getenv("AUTOFLOW_EXPECT_FFMPEG") == "1") fail("AUTOFLOW_EXPECT_FFMPEG=1 but no ffmpeg on PATH / AUTOFLOW_FFMPEG")
            throw org.junit.AssumptionViolatedException("no ffmpeg")
        }
        val bytes = fontBytes()
        val info = FontInfo.parse(bytes) ?: fail("Pyidaungsu does not parse")
        val family = UiFont.load(listOf("/fonts/Pyidaungsu-Regular.ttf")) { bytes } ?: fail("Pyidaungsu does not load")
        val dir = Files.createTempDirectory("caption-pixels").toFile()
        val fonts = File(dir, "fonts").apply { mkdirs(); File(this, "Pyidaungsu-Regular.ttf").writeBytes(bytes) }
        val out = System.getenv("AUTOFLOW_SCREENSHOTS_DIR")?.let { File(it, "caption-pixels").apply { mkdirs() } }
        val worst = mutableListOf<String>()
        try {
            var n = 0
            for ((w, h) in listOf(540 to 960, 960 to 540)) for (text in texts) for (style in styles) {
                val place = places[n % places.size]
                // Long lines (the whole safe width), at most two; the first part, shown over 0–2 s.
                val o = SubtitleBurn.overlays(listOf(SrtCue(0, 20_000, text)), w, h, info.family, style, 1.0, maxLines = 2, place = place)
                    .first().copy(startMs = 0, endMs = 2_000)
                val shown = preview(o, w, h, family)
                val drawn = render(o, w, h, dir, fonts, info.assScale, "c$n")
                out?.let { ImageIO.write(shown, "png", File(it, "c$n-preview.png")); ImageIO.write(drawn, "png", File(it, "c$n-render.png")) }
                val a = ink(shown) ?: fail("the preview draws nothing: $o")
                val b = ink(drawn) ?: fail("the render draws nothing: $o")
                // A few pixels, or a sixth of the em for the larger sizes.
                val tol = maxOf(4, o.sizePx / 6)
                val what = "${w}x$h $style $place lines=${o.text.lines().size} px=${o.sizePx}: preview ${a.toList()} render ${b.toList()} (± $tol)"
                if ((0..3).any { abs(a[it] - b[it]) > tol }) worst += what
                n++
            }
            assertTrue(worst.isEmpty(), "the preview and the render differ:\n" + worst.joinToString("\n"))
        } finally {
            dir.deleteRecursively()
        }
    }
}
