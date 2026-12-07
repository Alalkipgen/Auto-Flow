package io.github.alalkipgen.autoflow.ai.usage

import io.github.alalkipgen.autoflow.ai.retry.GeminiKeys
import kotlin.test.Test
import kotlin.test.assertEquals

/** Midnight Pacific with daylight saving time: 2026 changes on 8 March (10:00 UTC) and 1 November (09:00 UTC). */
class PacificTimeTest {
    private val hour = 3_600_000L

    @Test
    fun theOffsetChangesAtTwoInTheMorning() {
        assertEquals(-8 * hour, PacificTime.offsetMs(1_772_963_999_000)) // 2026-03-08T09:59:59Z = 01:59:59 PST
        assertEquals(-7 * hour, PacificTime.offsetMs(1_772_964_000_000)) // 10:00Z = 03:00 PDT
        assertEquals(-7 * hour, PacificTime.offsetMs(1_793_523_599_000)) // 2026-11-01T08:59:59Z = 01:59:59 PDT
        assertEquals(-8 * hour, PacificTime.offsetMs(1_793_523_600_000)) // 09:00Z = 01:00 PST
        assertEquals(-8 * hour, PacificTime.offsetMs(1_768_460_400_000)) // 2026-01-15T07:00Z
    }

    @Test
    fun theQuotaDayTurnsAtMidnightInSummerToo() {
        assertEquals("2026-07-01", UsageCounter.quotaDay(1_782_891_000_000)) // 2026-07-01T07:30Z = 00:30 PDT
        assertEquals("2026-06-29", UsageCounter.quotaDay(1_782_799_200_000)) // 2026-06-30T06:00Z = 23:00 PDT on the 29th
        assertEquals("2026-01-14", UsageCounter.quotaDay(1_768_460_400_000)) // 23:00 PST
    }

    @Test
    fun theResetIsAtTheNextMidnightWhateverTheDaysLength() {
        assertEquals(hour, GeminiKeys.msToReset(1_782_799_200_000), "summer: 23:00 PDT")
        assertEquals(hour, GeminiKeys.msToReset(1_768_460_400_000), "winter: 23:00 PST")
        assertEquals(25 * hour, GeminiKeys.msToReset(1_793_516_400_000), "1 November starts at 00:00 PDT and is 25 h long")
        assertEquals(23 * hour, GeminiKeys.msToReset(1_772_956_800_000), "8 March starts at 00:00 PST and is 23 h long")
    }

    @Test
    fun civilDaysRoundTrip() {
        assertEquals(0, PacificTime.daysFromCivil(1970, 1, 1))
        assertEquals(20_767, PacificTime.daysFromCivil(2026, 11, 10))
        assertEquals(11_016, PacificTime.daysFromCivil(2000, 2, 29))
    }
}
