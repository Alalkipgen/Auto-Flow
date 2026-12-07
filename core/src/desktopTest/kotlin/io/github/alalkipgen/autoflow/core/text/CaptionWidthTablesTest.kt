package io.github.alalkipgen.autoflow.core.text

import java.io.File
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** The built-in width tables are the fonts' own `cmap` + `hmtx`, read by the Kotlin reader (tools/caption-widths.py). */
class CaptionWidthTablesTest {
    private fun font(name: String) = Base64.getMimeDecoder().decode(File("../fonts/$name.ttf.b64").readBytes())

    private fun same(table: CaptionWidths, file: String) {
        val read = assertNotNull(FontWidths.read(font(file), table.ranges.map { it.first until it.first + it.units.size }))
        assertEquals(table.unitsPerEm, read.unitsPerEm, file)
        assertEquals(table.lineUnits, read.lineUnits, file)
        table.ranges.zip(read.ranges).forEach { (a, b) -> assertEquals(a.units.toList(), b.units.toList(), "$file from U+${a.first.toString(16)}") }
    }

    @Test
    fun theTablesAreTheFontsOwnAdvances() {
        same(CaptionWidths.PYIDAUNGSU, "Pyidaungsu-Regular")
        same(CaptionWidths.NOTO_SANS_MYANMAR, "NotoSansMyanmar-Regular")
    }

    @Test
    fun theLineHeightIsLibassLineHeight() {
        assertEquals(1.72f, CaptionWidths.PYIDAUNGSU.lineEm, 0.01f)
        assertEquals(2.18f, CaptionWidths.NOTO_SANS_MYANMAR.lineEm, 0.01f)
    }

    @Test
    fun burmeseIsAboutPointFourFourEmPerCodePointInPyidaungsu() {
        val text = "မင်္ဂလာပါ ကြည့်ရှုသူများ ခင်ဗျာ ဒီနေ့ ဇာတ်ကားအကြောင်း ပြောပြပါမယ်"
        val perCodePoint = CaptionWidths.PYIDAUNGSU.em(text) / text.length
        assertTrue(perCodePoint in 0.38..0.48, "$perCodePoint em per code point")
    }
}
