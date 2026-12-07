package io.github.alalkipgen.autoflow.ui.recap

import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Caption timing fields and the small time labels: the same text in every phone language, `0:60.0` never shown,
 * typed times kept exactly, a field left as it was keeps its exact milliseconds, and times below zero keep their sign.
 */
class RecapTimingTextTest {
    @Test fun captionTimesReadTheSameInEveryPhoneLanguage() {
        val before = Locale.getDefault()
        try {
            for (tag in listOf("my-MM", "ar-EG", "de-DE", "fa-IR", "en-US")) {
                Locale.setDefault(Locale.forLanguageTag(tag))
                assertEquals("0:32.3", CaptionTimingText.format(32_300), tag)
                assertEquals("1:05.5", CaptionTimingText.format(65_450), tag)
                assertEquals(32_300, CaptionTimingText.parse(CaptionTimingText.format(32_300)), tag)
            }
        } finally {
            Locale.setDefault(before)
        }
    }

    @Test fun nearlyAMinuteShowsAsTheNextMinute() {
        assertEquals("1:00.0", CaptionTimingText.format(59_960))
        assertEquals("0:59.9", CaptionTimingText.format(59_949))
        assertEquals("60:00.0", CaptionTimingText.format(3_600_000))
        assertEquals("0:00.0", CaptionTimingText.format(-400))
    }

    @Test fun typedTimesAreKeptExactly() {
        assertEquals(32_300, CaptionTimingText.parse("0:32.3"))
        assertEquals(32_300, CaptionTimingText.parse(" 32.3 "))
        assertEquals(500, CaptionTimingText.parse("0,5"))
        assertEquals(1_250, CaptionTimingText.parse("0:01.25"))
        assertEquals(61_000, CaptionTimingText.parse("1:01"))
        assertEquals(32_300, CaptionTimingText.parse("၀:၃၂.၃"))
        for (bad in listOf("", "abc", "1:2:3", "-1", "0:32.3456", "99999999999999999999", "1:"))
            assertNull(CaptionTimingText.parse(bad), bad)
    }

    @Test fun aFieldLeftAsShownKeepsItsExactTime() {
        assertEquals(32_349, CaptionTimingText.resolve("0:32.3", 32_349))
        assertEquals(32_349, CaptionTimingText.resolve(" 0:32.3 ", 32_349))
        assertEquals(32_400, CaptionTimingText.resolve("0:32.4", 32_349))
        assertNull(CaptionTimingText.resolve("soon", 32_349))
    }

    @Test fun timesBelowZeroKeepTheirSign() {
        assertEquals("-0.500", ClipRangeInput.seconds(-500))
        assertEquals("-1.250", ClipRangeInput.seconds(-1_250))
        assertEquals("12.345", ClipRangeInput.seconds(12_345))
        assertEquals("-0.5 s", RecapModel.seconds(-500))
        assertEquals("4.3 s", RecapModel.seconds(4_300))
        assertEquals("0.0 s", RecapModel.seconds(-50))
        assertEquals("-0:01", RecapModel.clock(-1_000))
        assertEquals("0:00", RecapModel.clock(-999))
        assertEquals("1:05", RecapModel.clock(65_000))
        assertEquals("1:01:05", RecapModel.clock(3_665_000))
    }
}
