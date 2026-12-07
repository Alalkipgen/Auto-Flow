package io.github.alalkipgen.autoflow.ai.usage

/**
 * US Pacific time, where Gemini's daily quotas reset at midnight: UTC−8, and UTC−7 from the second Sunday of March at
 * 02:00 to the first Sunday of November at 02:00 (the US rule since 2007, used for every year). Plain arithmetic, no
 * time zone database.
 */
object PacificTime {
    private const val HOUR_MS = 3_600_000L
    private const val DAY_MS = 86_400_000L

    /** Pacific minus UTC at [epochMs]: −8 h or, in daylight saving time, −7 h. */
    fun offsetMs(epochMs: Long): Long {
        val year = yearOf((epochMs - 8 * HOUR_MS).floorDiv(DAY_MS))
        // 02:00 PST = 10:00 UTC; 02:00 PDT = 09:00 UTC.
        val start = sunday(year, 3, 2) * DAY_MS + 10 * HOUR_MS
        val end = sunday(year, 11, 1) * DAY_MS + 9 * HOUR_MS
        return if (epochMs in start until end) -7 * HOUR_MS else -8 * HOUR_MS
    }

    /** Days since 1970-01-01 of the Pacific date at [epochMs]. */
    fun epochDay(epochMs: Long): Long = (epochMs + offsetMs(epochMs)).floorDiv(DAY_MS)

    /** Milliseconds from [epochMs] until the next midnight Pacific (23 h or 25 h days when the clocks change). */
    fun msToMidnight(epochMs: Long): Long {
        val midnight = (epochDay(epochMs) + 1) * DAY_MS
        // Midnight is never inside a change (they happen at 02:00): it is in daylight time exactly when 7 h later in UTC is.
        val daylight = midnight + 7 * HOUR_MS
        val utc = if (offsetMs(daylight) == -7 * HOUR_MS) daylight else midnight + 8 * HOUR_MS
        return utc - epochMs
    }

    /** Days since 1970-01-01 of the [n]-th Sunday of [month] in [year]. */
    private fun sunday(year: Long, month: Int, n: Int): Long {
        val first = daysFromCivil(year, month, 1)
        val weekday = (first + 4).mod(7L) // 1970-01-01 was a Thursday; 0 = Sunday
        return first + (7 - weekday).mod(7L) + 7L * (n - 1)
    }

    /** H. Hinnant's `days_from_civil` (proleptic Gregorian). */
    internal fun daysFromCivil(year: Long, month: Int, day: Int): Long {
        val y = if (month <= 2) year - 1 else year
        val era = y.floorDiv(400L)
        val yoe = y - era * 400
        val mp = (month + 9) % 12
        val doy = (153 * mp + 2) / 5 + day - 1
        val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
        return era * 146_097 + doe - 719_468
    }

    private fun yearOf(epochDay: Long): Long = UsageCounter.civilDate(epochDay).substringBefore('-').toLong()
}
