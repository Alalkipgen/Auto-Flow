package io.github.alalkipgen.autoflow.media.render

import io.github.alalkipgen.autoflow.core.model.Ratio
import kotlin.test.Test
import kotlin.test.assertEquals

class AssWriterTest {
    private val noto = "Noto Sans Myanmar"

    @Test
    fun writesOneStylePerFontSizeColourAndPositionedDialogues() {
        val overlays = listOf(
            Overlay("ကမ္ဘာ ကြွက်\nညှိ ဉာဏ်", 5_000, 8_000, noto, 64, position = Pos.BOTTOM, anim = Anim.FADE),
            // Top on 9:16 sits under the safe area's 12 % (the app bar of a Short), not at 8 %.
            Overlay("Title", 0, 2_000, noto, 64, color = "#80FFCC00", position = Pos.TOP),
            Overlay("မိုး", 2_000, 2_400, noto, 64, position = Pos.CENTER, anim = Anim.FADE),
        )
        val ass = AssWriter.write(overlays, RenderPresets.export(Ratio.R9_16)) { if (it == noto) 2.184 else null }
        val expected = """
            [Script Info]
            ; Written by Auto Flow from the render graph; edits are overwritten on the next render.
            ScriptType: v4.00+
            PlayResX: 1080
            PlayResY: 1920
            WrapStyle: 2
            ScaledBorderAndShadow: yes

            [V4+ Styles]
            Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, BackColour, Bold, Italic, Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding
            Style: s1,Noto Sans Myanmar,140,&H00FFFFFF,&H00FFFFFF,&H00000000,&H80000000,0,0,0,0,100,100,0,0,1,5,0,2,0,0,0,1
            Style: s2,Noto Sans Myanmar,140,&H7F00CCFF,&H7F00CCFF,&H00000000,&H80000000,0,0,0,0,100,100,0,0,1,5,0,2,0,0,0,1

            [Events]
            Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
            Dialogue: 0,0:00:00.00,0:00:02.00,s2,,0,0,0,,{\an8\pos(540,230)}{\fs74}Title
            Dialogue: 0,0:00:02.00,0:00:02.40,s1,,0,0,0,,{\an5\pos(540,960)\fad(200,200)}မိုး
            Dialogue: 0,0:00:05.00,0:00:08.00,s1,,0,0,0,,{\an2\pos(540,1536)\fad(300,300)}ကမ္ဘာ ကြွက်\Nညှိ ဉာဏ်

        """.trimIndent()
        assertEquals(expected, ass)
    }

    @Test
    fun unknownFontUsesScaleOne() {
        val ass = AssWriter.write(listOf(Overlay("a", 0, 1_000, "Other, Font", 50)), RenderPresets.preview(Ratio.R16_9)) { null }
        check("Style: s1,Other  Font,50," in ass) { ass }
        check("PlayResX: 960\nPlayResY: 540\n" in ass) { ass }
    }

    @Test
    fun timesAreCentiseconds() {
        assertEquals("0:00:00.00", AssWriter.time(0))
        assertEquals("0:00:01.23", AssWriter.time(1_239))
        assertEquals("1:02:03.40", AssWriter.time(3_723_400))
    }

    @Test
    fun coloursBecomeAssBgrWithInvertedAlpha() {
        assertEquals("&H000000FF", AssWriter.assColor("#FF0000"))
        assertEquals("&H00FFFFFF", AssWriter.assColor("white"))
        assertEquals("&HFF563412", AssWriter.assColor("#00123456"))
        assertEquals("&H00563412", AssWriter.assColor("#ff123456"))
    }

    @Test
    fun textCannotOpenOverrideBlocksOrEscapes() {
        assertEquals("a\\{b\\}c\\N\\\u2060Nd", AssWriter.escape("a{b}c\r\n\\Nd"))
    }

    @Test
    fun outlinedCaptionsUseTheirOwnStyle() {
        // Caption outline: the Dialogue must name the Style line written for it (it named "s0", which does not exist,
        // so libass fell back to its Default style — wrong font and size — whenever an outline was picked).
        val overlays = listOf(
            Overlay("ည", 0, 1_000, noto, 64, strokeWidth = 3, strokeColour = "#FF0000"),
            Overlay("မိုး", 1_000, 2_000, noto, 64),
        )
        val ass = AssWriter.write(overlays, RenderPresets.export(Ratio.R9_16)) { null }
        val styles = ass.lines().filter { it.startsWith("Style: ") }
        assertEquals(2, styles.size, ass)
        kotlin.test.assertTrue(styles[0].startsWith("Style: s1,Noto Sans Myanmar,64,&H00FFFFFF,&H00FFFFFF,&H000000FF,"), styles[0])
        val used = ass.lines().filter { it.startsWith("Dialogue: ") }.map { it.split(",")[3] }
        assertEquals(listOf("s1", "s2"), used, ass)
    }

    /** Noto Sans Myanmar has no Latin letters: each such run is sized for the fallback font, Burmese at the font's own size. */
    @Test
    fun latinInABurmeseOnlyFontIsSizedForTheFallback() {
        assertEquals("ကြည့် {\\fs70}Netflix {\\fs131}မှာ {\\fs70}3 {\\fs131}ခု", AssWriter.fallbackSized("ကြည့် Netflix မှာ 3 ခု", 60, 131))
        val ass = AssWriter.write(listOf(Overlay("Hi ည", 0, 1_000, "Pyidaungsu", 60)), RenderPresets.export(Ratio.R16_9)) { 1.724 }
        kotlin.test.assertTrue("}Hi ည" in ass, "a font with Latin letters is left alone: $ass")
    }

    /** A centre x alone (a caption on a box at the side) keeps the usual bottom height; it never jumps to the middle. */
    @Test
    fun aCentreXAloneKeepsTheBottomPlace() {
        val out = RenderPresets.export(Ratio.R16_9)
        val o = Overlay("ည", 0, 1_000, noto, 60, centerX = 0.3f)
        val p = AssWriter.place(o, out.width, out.height, 100f, 140f)
        assertEquals(2, p.an)
        assertEquals(out.height * AssWriter.bottomShare(out.width, out.height), p.y)
        assertEquals(0.3f * out.width, p.x)
    }

    /** The whole block stays in the frame: a wide caption on a box at the side, two lines on a box at the bottom. */
    @Test
    fun theWholeBlockStaysInsideTheFrame() {
        val out = RenderPresets.export(Ratio.R16_9)
        val text = "ကြည့်ရှုသူများအတွက် ဇာတ်လမ်းအကျဉ်းချုပ်\nနောက်တစ်ကြောင်း ပါပါတယ်"
        val o = Overlay(text, 0, 1_000, noto, 60, centerX = 0.95f, centerY = 0.97f, box = true)
        val w = AssWriter.blockWidthPx(o)
        val h = AssWriter.blockHeightPx(o, 2.184f)
        val p = AssWriter.place(o, out.width, out.height, w, h)
        kotlin.test.assertTrue(p.x + w / 2 <= out.width && p.x - w / 2 >= 0, "x ${p.x} ± ${w / 2}")
        kotlin.test.assertTrue(p.y + h / 2 <= out.height && p.y - h / 2 >= 0, "y ${p.y} ± ${h / 2}")
        val ass = AssWriter.write(listOf(o), out) { 2.184 }
        kotlin.test.assertTrue("\\an5\\pos(${p.x.toInt()},${p.y.toInt()})" in ass, ass)
    }

    /** Box padding and the automatic outline are em of the text, the same for every font (and the preview). */
    @Test
    fun paddingAndOutlineAreEmOfTheText() {
        val out = RenderPresets.export(Ratio.R16_9)
        for (scale in listOf(1.724, 2.184)) {
            val boxed = AssWriter.write(listOf(Overlay("ည", 0, 1_000, "F", 60, box = true)), out) { scale }
            kotlin.test.assertTrue(",3,17,0,2," in boxed, boxed)
            val clean = AssWriter.write(listOf(Overlay("ည", 0, 1_000, "F", 60)), out) { scale }
            kotlin.test.assertTrue(",1,4,0,2," in clean, clean)
        }
        assertEquals(17, AssWriter.edgePx(60, true, 0))
        assertEquals(4, AssWriter.edgePx(60, false, 0))
        assertEquals(6, AssWriter.edgePx(60, false, 6))
    }

    /** A hand nudge moves the anchor by its share of the frame; however far it goes, the whole block stays inside the frame. */
    @Test
    fun aNudgeMovesTheCaptionAndKeepsItInsideTheFrame() {
        val out = RenderPresets.export(Ratio.R16_9)
        val base = Overlay("ည", 0, 1_000, noto, 60)
        val at = AssWriter.place(base, out.width, out.height, 100f, 140f)
        val moved = AssWriter.place(base.copy(nudgeX = .1f, nudgeY = -.05f), out.width, out.height, 100f, 140f)
        assertEquals(2, moved.an)
        assertEquals(at.x + .1f * out.width, moved.x, .5f)
        assertEquals(at.y - .05f * out.height, moved.y, .5f)
        // Pushed past the edges: the block's side and bottom stop on the frame's.
        val far = AssWriter.place(base.copy(nudgeX = .5f, nudgeY = .5f), out.width, out.height, 100f, 140f)
        assertEquals(out.width - 50f, far.x)
        assertEquals(out.height.toFloat(), far.y)
        val top = AssWriter.place(base.copy(position = Pos.TOP, nudgeX = -.5f, nudgeY = -.5f), out.width, out.height, 100f, 140f)
        assertEquals(8, top.an)
        assertEquals(50f, top.x)
        assertEquals(0f, top.y)
        val middle = AssWriter.place(base.copy(centerY = .5f, nudgeY = -.5f), out.width, out.height, 100f, 140f)
        assertEquals(5, middle.an)
        assertEquals(70f, middle.y)
        val ass = AssWriter.write(listOf(base.copy(nudgeX = .1f)), out) { 1.724 }
        kotlin.test.assertTrue("\\pos(${(.6f * out.width).toInt()}," in ass, ass)
    }
}
