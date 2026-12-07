package io.github.alalkipgen.autoflow.media.render

import io.github.alalkipgen.autoflow.core.model.Ratio
import java.io.File
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The fonts of a burn's fonts folder for the characters the caption font and Pyidaungsu have not (♪, Chinese,
 * Japanese, emoji): Android's ffmpeg has no fontconfig, so the `.ass` names a font that has each one.
 */
class FontFallbackTest {
    private fun font(name: String) = Base64.getMimeDecoder().decode(File("../fonts/$name.ttf.b64").readBytes())
    private val noto = "Noto Sans Myanmar"
    private val scale: (String) -> Double? = { if (it == noto) 2.184 else 1.7236 }

    /** Android-like fonts: Noto Sans CJK (Chinese, kana), a symbols font (♪) and an emoji font (with skin tones). */
    private val device = FontFallback(listOf(
        FontFallback.Face(noto, 2.184, listOf(0x1000..0x109F, 0x200C..0x200D, 0xA0..0xA0)),
        FontFallback.Face("Pyidaungsu", 1.7236, listOf(0x20..0x7E, 0x1000..0x109F)),
        FontFallback.Face("Noto Sans CJK JP", 1.448, listOf(0x3000..0x30FF, 0x4E00..0x9FFF)),
        FontFallback.Face("Noto Sans Symbols", 1.5, listOf(0x2600..0x27BF)),
        FontFallback.Face("Noto Emoji", 1.25, listOf(0x200D..0x200D, 0xFE0F..0xFE0F, 0x1F300..0x1FAFF)),
    ))

    private fun shown(text: String) = text.replace(Regex("""\{[^}]*\}"""), "")

    @Test fun musicChineseJapaneseAndEmojiAreDrawnInAFontThatHasThem() {
        val o = Overlay("♪ ကမ္ဘာ 你好 こんにちは 😀👍🏽 ok ♪", 0, 1_000, noto, 60)
        val text = AssWriter.withFallback(o, device, scale)
        assertEquals(
            "{\\fnNoto Sans Symbols\\fs90}♪{\\fnNoto Sans Myanmar\\fs131} ကမ္ဘာ {\\fnNoto Sans CJK JP\\fs87}你好" +
                "{\\fnNoto Sans Myanmar\\fs131} {\\fnNoto Sans CJK JP\\fs87}こんにちは{\\fnNoto Sans Myanmar\\fs131} " +
                "{\\fnNoto Emoji\\fs75}😀👍🏽{\\fnNoto Sans Myanmar\\fs131} {\\fnPyidaungsu\\fs103}ok{\\fnNoto Sans Myanmar\\fs131} " +
                "{\\fnNoto Sans Symbols\\fs90}♪",
            text,
        )
        assertEquals(o.text, shown(text), "every character is shown once, in order")
    }

    /** A joined emoji keeps its joiners, variation selectors and skin tones in the emoji font, as one run. */
    @Test fun joinedEmojiStayInOneRun() {
        val family = "👨\u200D👩\u200D👧 ❤\uFE0F"
        val text = AssWriter.withFallback(Overlay(family, 0, 1_000, noto, 60), device, scale)
        assertEquals("{\\fnNoto Emoji\\fs75}👨\u200D👩\u200D👧{\\fnNoto Sans Myanmar\\fs131} {\\fnNoto Sans Symbols\\fs90}❤\uFE0F", text)
    }

    /** A character no font here has stays in the caption font, for the system's fonts; the burn never stops for it. */
    @Test fun aCharacterNoFontHasStaysInTheCaptionFont() {
        val text = AssWriter.withFallback(Overlay("ကမ္ဘာ \uD83E\uDDFF\u16A0", 0, 1_000, noto, 60),
            FontFallback(listOf(FontFallback.Face(noto, 2.184, listOf(0x1000..0x109F)))), scale)
        assertEquals("ကမ္ဘာ \uD83E\uDDFF\u16A0", text)
        assertNull(FontFallback(listOf(FontFallback.Face("Other", 1.0, listOf(0x2600..0x26FF)))).forChar(noto, 0x266A), "the caption font is not here")
    }

    /** Without the folder's fonts the text is exactly the Pyidaungsu runs of before. */
    @Test fun withoutFallbackFontsNothingChanges() {
        val o = Overlay("ကမ္ဘာ 2026 ok ♪ 你好", 0, 1_000, noto, 60)
        assertEquals("ကမ္ဘာ {\\fnPyidaungsu\\fs103}2026{\\fnNoto Sans Myanmar\\fs131} {\\fnPyidaungsu\\fs103}ok{\\fnNoto Sans Myanmar\\fs131} ♪ 你好",
            AssWriter.withFallback(o, assScale = scale))
        assertEquals("Hello ♪", AssWriter.withFallback(Overlay("Hello ♪", 0, 1_000, "Pyidaungsu", 60)) { null })
        // A caption in Pyidaungsu (no Pyidaungsu runs) still gets the folder's font for ♪.
        assertEquals("Hello {\\fnNoto Sans Symbols\\fs90}♪", AssWriter.withFallback(Overlay("Hello ♪", 0, 1_000, "Pyidaungsu", 60), device) { null })
    }

    /** The whole `.ass`: the Dialogue names the fallback font, the style stays the caption font. */
    @Test fun writeNamesTheFallbackFonts() {
        val ass = AssWriter.write(listOf(Overlay("ကမ္ဘာ ♪", 0, 1_000, noto, 60)), RenderPresets.export(Ratio.R16_9), device, scale)
        val dialogue = ass.lines().single { it.startsWith("Dialogue:") }
        assertTrue(dialogue.endsWith("ကမ္ဘာ {\\fnNoto Sans Symbols\\fs90}♪"), dialogue)
        assertTrue(ass.lines().any { it.startsWith("Style: s1,Noto Sans Myanmar,131,") }, ass)
    }

    /** The real built-in fonts: what each has, and a `.ttc` collection (Android's Noto Sans CJK) read as its first font. */
    @Test fun coverageAndCollections() {
        val notoBytes = font("NotoSansMyanmar-Regular")
        val face = assertNotNull(FontFallback.Face.of(notoBytes))
        assertEquals(noto, face.family)
        assertTrue(face.has(0x1000) && face.has(0x103A))
        assertFalse(face.has('A'.code) || face.has(0x266A) || face.has(0x4F60) || face.has(0x1F600))
        val pyidaungsu = assertNotNull(FontFallback.Face.of(font("Pyidaungsu-Regular")))
        assertTrue(pyidaungsu.has('A'.code) && pyidaungsu.has(0x1000))
        assertFalse(pyidaungsu.has(0x266A))

        val ttc = collection(notoBytes)
        assertNull(FontInfo.parse(ttc), "a caption font is never a collection")
        assertEquals(FontInfo.parse(notoBytes), FontInfo.parseFirst(ttc))
        assertEquals(FontInfo.coverage(notoBytes), FontInfo.coverage(ttc))
        assertNull(FontFallback.Face.of(ByteArray(64)))
    }

    /**
     * libass draws outlines only: a font of bitmaps only (Android's Noto Color Emoji) draws nothing, nor do empty base
     * glyphs (a COLRv1 colour font) — the `.ass` never names such a font (libass would drop the whole line) — and the
     * `\fn` name is the family libass finds (nameID 1), not the typographic one.
     */
    @Test fun onlyOutlinesCount() {
        val notoBytes = font("NotoSansMyanmar-Regular")
        assertNull(FontInfo.coverage(retag(notoBytes, "glyf", "CBDT")), "bitmaps only")
        assertNull(FontFallback.Face.of(retag(notoBytes, "glyf", "CBDT")))
        val empty = assertNotNull(FontInfo.coverage(emptyGlyphs(notoBytes)), "spaces have no outline and still count")
        val face = FontFallback.Face(noto, 2.184, empty)
        assertTrue(face.has(0x20))
        assertFalse(face.has(0x1000) || face.has(0x103A), "an empty glyph is not drawn")
        assertEquals(noto, assertNotNull(FontFallback.Face.of(notoBytes)).assName)

        val text = AssWriter.withFallback(Overlay("ကမ္ဘာ 你好", 0, 1_000, noto, 60), FontFallback(listOf(
            FontFallback.Face(noto, 2.184, listOf(0x1000..0x109F)),
            FontFallback.Face("Noto Sans CJK JP", 1.448, listOf(0x4E00..0x9FFF), assName = "Noto Sans CJK JP Medium"),
        )), scale)
        assertEquals("ကမ္ဘာ {\\fnNoto Sans CJK JP Medium\\fs87}你好", text)
    }

    /** [ttf] with the table [from] renamed [to]. */
    private fun retag(ttf: ByteArray, from: String, to: String): ByteArray {
        val out = ttf.copyOf()
        val tables = ((ttf[4].toInt() and 0xFF) shl 8) or (ttf[5].toInt() and 0xFF)
        val rec = (0 until tables).map { 12 + 16 * it }.single { ttf.decodeToString(it, it + 4) == from }
        to.encodeToByteArray().copyInto(out, rec)
        return out
    }

    /** [ttf] with every glyph empty: each `loca` entry the first. */
    private fun emptyGlyphs(ttf: ByteArray): ByteArray {
        val out = ttf.copyOf()
        fun u16(i: Int) = ((ttf[i].toInt() and 0xFF) shl 8) or (ttf[i + 1].toInt() and 0xFF)
        fun u32(i: Int) = (u16(i).toLong() shl 16) or u16(i + 2).toLong()
        val records = (0 until u16(4)).associate { val r = 12 + 16 * it; ttf.decodeToString(r, r + 4) to (u32(r + 8).toInt() to u32(r + 12).toInt()) }
        val (loca, length) = records.getValue("loca")
        val long = u16(records.getValue("head").first + 50) != 0
        val step = if (long) 4 else 2
        for (at in loca + step until loca + length step step) for (k in 0 until step) out[at + k] = ttf[loca + k]
        return out
    }

    /** [ttf] as a one-font `ttcf` collection: a 16-byte header, every table offset moved by it. */
    private fun collection(ttf: ByteArray): ByteArray {
        val shift = 16
        val out = ByteArray(shift + ttf.size)
        "ttcf".encodeToByteArray().copyInto(out, 0)
        out[5] = 1 // version 1.0
        out[11] = 1 // one font
        out[15] = shift.toByte() // at 16
        ttf.copyInto(out, shift)
        fun u16(i: Int) = ((ttf[i].toInt() and 0xFF) shl 8) or (ttf[i + 1].toInt() and 0xFF)
        for (t in 0 until u16(4)) {
            val rec = 12 + 16 * t + 8
            val offset = (u16(rec).toLong() shl 16) or u16(rec + 2).toLong()
            val moved = offset + shift
            for (k in 0 until 4) out[shift + rec + k] = (moved shr (24 - 8 * k)).toByte()
        }
        return out
    }
}
