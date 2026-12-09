package io.github.alalkipgen.autoflow.core.ondevice

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Voice removal's windows: each part of the sound kept by exactly one window, with a 50 ms crossfade where two meet. */
class RemovalWindowsTest {
    private val rate = OnDeviceSeparation.SAMPLE_RATE.toLong()

    @Test fun twoHoursAreTwelveWindowsThatMeetIn50Ms() {
        val total = 7_200 * rate
        val w = RemovalWindows.of(total)
        assertEquals(12, w.size)
        assertEquals(0L, w.first().keepFrom); assertEquals(total, w.last().keepTo); assertEquals(total, w.last().readTo)
        assertEquals(listOf(false), w.dropLast(1).map { it.last }.distinct()); assertTrue(w.last().last)
        w.zipWithNext().forEach { (a, b) ->
            assertEquals(RemovalWindows.FADE, a.keepTo - b.keepFrom, "window ${b.index} starts 50 ms before ${a.index} ends")
            assertEquals(b.index * RemovalWindows.SIZE, (a.keepTo + b.keepFrom) / 2, "they meet on the 10-minute mark")
        }
        w.forEach {
            assertEquals(0L, it.readFrom % (rate / 10), "read from a whole tenth of a second")
            assertTrue(it.readFrom <= maxOf(0L, it.keepFrom - RemovalWindows.MARGIN) && it.readFrom > it.keepFrom - RemovalWindows.MARGIN - rate / 10)
            if (!it.last) assertEquals(it.keepTo + RemovalWindows.MARGIN, it.readTo)
        }
    }

    @Test fun aShortSoundIsOneWindowAndAShortEndJoinsTheWindowBefore() {
        assertEquals(listOf(RemovalWindow(0, 0, 5 * rate, 0, 5 * rate, true)), RemovalWindows.of(5 * rate))
        assertEquals(2, RemovalWindows.of(2 * RemovalWindows.SIZE + RemovalWindows.MARGIN - 1).size)
        assertEquals(3, RemovalWindows.of(2 * RemovalWindows.SIZE + RemovalWindows.MARGIN).size)
        assertEquals(1, RemovalWindows.of(0).size)
    }

    @Test fun theCrossfadeGoesFromTheEarlierWindowToTheLater() {
        val later = FloatArray(10)
        RemovalWindows.crossfade(FloatArray(10) { 1f }, later)
        assertTrue(later.first() > 0.9f && later.last() < 0.1f && later.toList().zipWithNext().all { (a, b) -> a > b })
        val same = FloatArray(10) { it * 0.1f }
        RemovalWindows.crossfade(same.copyOf(), same)
        assertTrue(same.withIndex().all { (i, v) -> kotlin.math.abs(v - i * 0.1f) < 1e-6f }, "the same sound in both stays as it is")
    }
}
