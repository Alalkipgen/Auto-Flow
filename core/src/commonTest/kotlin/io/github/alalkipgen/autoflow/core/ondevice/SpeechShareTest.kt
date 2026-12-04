package io.github.alalkipgen.autoflow.core.ondevice

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** F5 U-3 (D-220): the spans the VAD hears and the share of speech that suggests Watch. */
class SpeechShareTest {
    @Test fun sixMinutesSpreadOverALongFilm() {
        // 10 min: centres at 50, 150, … 550 s
        assertEquals(listOf(20_000L to 80_000L, 120_000L to 180_000L, 220_000L to 280_000L, 320_000L to 380_000L, 420_000L to 480_000L,
            520_000L to 580_000L), SpeechShare.spans(600_000))
        assertTrue(SpeechShare.spans(7_200_000).all { (a, b) -> b - a == 60_000L && a >= 0 && b <= 7_200_000 })
    }

    @Test fun aShortFilmIsHeardWhole() {
        assertEquals(listOf(0L to 60_000L, 60_000L to 120_000L, 120_000L to 150_000L), SpeechShare.spans(150_000))
        assertEquals(listOf(0L to 60_000L, 60_000L to 120_000L, 120_000L to 180_000L, 180_000L to 240_000L, 240_000L to 300_000L,
            300_000L to 360_000L), SpeechShare.spans(360_000))
        assertEquals(emptyList(), SpeechShare.spans(0))
    }

    @Test fun overlapsCountOnceAndStayInsideTheSound() {
        assertEquals(0.3, SpeechShare.share(listOf(0 to 20, 10 to 30), 100), 1e-9)
        assertEquals(0.2, SpeechShare.share(listOf(90 to 140, -5 to 10), 100), 1e-9)
        assertEquals(0.0, SpeechShare.share(emptyList(), 100))
        assertEquals(0.0, SpeechShare.share(listOf(0 to 5), 0))
    }

    @Test fun underAQuarterIsLittleSpeech() {
        assertEquals(0.2, SpeechShare.total(listOf(10L to 100L, 30L to 100L, 0L to 0L)), 1e-9)
        assertEquals(0.0, SpeechShare.total(emptyList()))
        assertTrue(SpeechShare.little(0.0))
        assertTrue(SpeechShare.little(0.249))
        assertFalse(SpeechShare.little(SpeechShare.LITTLE))
    }
}
