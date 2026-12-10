package io.github.alalkipgen.autoflow.core.recap

import kotlinx.coroutines.delay

/**
 * Token-bucket RPM pacer.
 *
 * Tracks the timestamps of recent requests in a rolling 60-second window.
 * [pace] suspends until there is a free slot under [rpm]. A server's retry delay (429) is waited for inside the
 * request's own call (`ModelChain`), not here.
 */
class RpmPacer(rpm: Int) {
    /** At least 1: a cap of 0 (a bad setting) would have no slot to wait for. */
    val rpm: Int = rpm.coerceAtLeast(1)
    private val windowMs = 60_000L
    private val timestamps = ArrayDeque<Long>()
    private var clock: () -> Long = { kotlin.time.Clock.System.now().toEpochMilliseconds() }

    /** Inject a custom clock for testing. */
    internal fun withClock(c: () -> Long): RpmPacer { clock = c; return this }

    /** Call before each API request; suspends if the RPM cap has been reached. */
    suspend fun pace() {
        while (true) {
            val now = clock()
            val cutoff = now - windowMs
            while (timestamps.isNotEmpty() && timestamps.first() < cutoff) timestamps.removeFirst()
            if (timestamps.size < rpm) {
                timestamps.addLast(now)
                return
            }
            // Wait until the oldest slot drops out of the window.
            val waitMs = timestamps.first() + windowMs - now + 1L
            delay(waitMs)
        }
    }
}
