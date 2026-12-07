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
            Style: s1,Noto Sans Myanmar,140,&H00FFFFFF,&H00FFFFFF,&H00000000,&H80000000,0,0,0,0,100,100,0,0,1,2,0,2,0,0,0,1
            Style: s2,Noto Sans Myanmar,140,&H7F00CCFF,&H7F00CCFF,&H00000000,&H80000000,0,0,0,0,100,100,0,0,1,2,0,2,0,0,0,1

            [Events]
            Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
            Dialogue: 0,0:00:00.00,0:00:02.00,s2,,0,0,0,,{\an5\pos(540,302)}{\fnPyidaungsu\fs110}Title
            Dialogue: 0,0:00:02.00,0:00:02.40,s1,,0,0,0,,{\an5\pos(540,960)\fad(200,200)}မိုး
            Dialogue: 0,0:00:05.00,0:00:08.00,s1,,0,0,0,,{\an5\pos(540,1394)\fad(300,300)}ကမ္ဘာ ကြွက်\Nညှိ ဉာဏ်

        """.trimIndent()
        assertEquals(expected, ass)
    }

    /**
     * Caption Place: the 9:16 bottom sits on the safe area's 20 % (not the old 8 %), the top under its 12 %, each
     * block centred on its real height (lines × the font's line height + the outline), the outline measured on the em.
     */
    @Test
    fun blocksSitInsideTheSafeAreaAndInsideTheFrame() {
        val out = RenderPresets.export(Ratio.R9_16)
        val bottom = CaptionLayout.block(Overlay("ကမ္ဘာ", 0, 1_000, noto, 64), out.width, out.height, 2.184)
        assertEquals((1920 * 0.8).toInt(), bottom.top + bottom.height)
        // Only centerX given: still at the bottom (the y = h/2 bug), at that x.
        val x = CaptionLayout.block(Overlay("ကမ္ဘာ", 0, 1_000, noto, 64, centerX = 0.3f), out.width, out.height, 2.184)
        assertEquals(bottom.top, x.top)
        kotlin.test.assertTrue(x.centerX < bottom.centerX)
        // A centre near the edge keeps the whole block inside the frame.
        val edge = CaptionLayout.block(Overlay("ကမ္ဘာ ကြွက် ညှိ ဉာဏ်", 0, 1_000, noto, 64, centerX = 0.01f, centerY = 0.99f), out.width, out.height, 2.184)
        kotlin.test.assertTrue(edge.left == 0 && edge.top + edge.height == 1920, edge.toString())
    }

    /** A boxed caption: one box drawn under the whole block (not libass's box per line), text on the layer above. */
    @Test
    fun aBoxIsOneDrawingUnderTheBlock() {
        val ass = AssWriter.write(listOf(Overlay("ကမ္ဘာ\nကြွက်", 0, 1_000, noto, 60, box = true)), RenderPresets.export(Ratio.R16_9)) { 2.184 }
        val events = ass.lines().filter { it.startsWith("Dialogue:") }
        assertEquals(2, events.size, ass)
        kotlin.test.assertTrue(events[0].startsWith("Dialogue: 0,") && "\\p1}m 0 0 l " in events[0] && "\\1a&H60&" in events[0], events[0])
        kotlin.test.assertTrue(events[1].startsWith("Dialogue: 1,") && "\\an5" in events[1], events[1])
        kotlin.test.assertTrue(",0,0,1,0,0,2,0,0,0,1" in ass, "no libass box, no outline on the boxed text")
        val block = CaptionLayout.block(Overlay("ကမ္ဘာ\nကြွက်", 0, 1_000, noto, 60, box = true), 1920, 1080, 2.184)
        assertEquals(10, block.edge, "padding = em / 6 on every side")
        kotlin.test.assertTrue("l ${block.width} 0 ${block.width} ${block.height} 0 ${block.height}" in events[0], events[0])
    }

    /** Characters Noto Sans Myanmar lacks (Latin, digits) are drawn in Pyidaungsu at the same em; spaces stay in Noto. */
    @Test
    fun missingGlyphsAreDrawnInPyidaungsu() {
        val o = Overlay("ကမ္ဘာ 2026 ok", 0, 1_000, noto, 60)
        assertEquals("ကမ္ဘာ {\\fnPyidaungsu\\fs103}2026{\\fnNoto Sans Myanmar\\fs131} {\\fnPyidaungsu\\fs103}ok",
            AssWriter.withFallback(o, { if (it == noto) 2.184 else 1.7236 }))
        assertEquals("Hello", AssWriter.withFallback(Overlay("Hello", 0, 1_000, "Pyidaungsu", 60)) { null })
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
}
