package io.github.alalkipgen.autoflow.core.text

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CaptionWidthsTest {
    private val py = CaptionWidths.PYIDAUNGSU
    private val noto = CaptionWidths.NOTO_SANS_MYANMAR

    @Test
    fun plainTextIsTheSumOfTheAdvances() {
        // Measured with libass at 100 px em: 1188 px of ink for 11.92 em of advances.
        assertEquals(11.915, py.em("မင်္ဂလာပါ ကြည့်ရှုသူများ ခင်ဗျာ"), 0.01)
        assertEquals(13.114, noto.em("မင်္ဂလာပါ ကြည့်ရှုသူများ ခင်ဗျာ"), 0.01)
    }

    @Test
    fun stackedConsonantsAndKinziTakeNoRoom() {
        // ဗုဒ္ဓ: the stacked ဓ (virama + ဓ) adds nothing; မင်္ဂလာ: the kinzi (င + asat + virama) adds nothing.
        assertEquals(py.em("ဗုဒ"), py.em("ဗုဒ္ဓ"), 1e-9)
        assertEquals(py.em("မဂလာ"), py.em("မင်္ဂလာ"), 1e-9)
    }

    @Test
    fun aMissingGlyphTakesPyidaungsuWidthThenAGuess() {
        // Noto Sans Myanmar has no Latin letters or digits: libass falls back to another font, as this does.
        assertEquals(py.em("Hello123"), noto.em("Hello123"), 1e-9)
        assertEquals(2.0, py.em("你好"), 1e-9)
        assertEquals(0.0, py.em("\u200B"), 1e-9)
    }

    @Test
    fun theFamilyPicksTheTable() {
        assertTrue(CaptionWidths.of("Noto Sans Myanmar") === noto)
        assertTrue(CaptionWidths.of("Pyidaungsu") === py)
        assertTrue(CaptionWidths.of("Some Library Font") === py)
        assertTrue(CaptionWidths.of(null) === py)
    }

    @Test
    fun theWidestLineCounts() {
        assertEquals(py.em("ကြည့်ရှုသူများ"), py.widestEm("ခင်ဗျာ\nကြည့်ရှုသူများ"), 1e-9)
    }
}
