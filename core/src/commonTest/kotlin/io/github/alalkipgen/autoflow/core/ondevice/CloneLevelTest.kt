package io.github.alalkipgen.autoflow.core.ondevice

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A cloned voice's take: BS.1770 loudness, the voice's target, the limit and the silent tail. */
class CloneLevelTest {
    private fun sine(amp: Double, seconds: Double, rate: Int = 48_000, hz: Double = 997.0) =
        FloatArray((seconds * rate).toInt()) { (amp * sin(2 * PI * hz * it / rate)).toFloat() }

    @Test
    fun aFullScaleSineReadsMinusThreeLufsAtAnyRate() {
        assertEquals(-3.01, CloneLevel.lufs(sine(1.0, 3.0), 48_000)!!, 0.1)
        assertEquals(-23.01, CloneLevel.lufs(sine(0.1, 3.0, 16_000), 16_000)!!, 0.1)
        assertNull(CloneLevel.lufs(FloatArray(48_000), 48_000), "silence has no loudness")
        assertNull(CloneLevel.lufs(FloatArray(0), 48_000))
    }

    @Test
    fun theVoiceTargetIsTheReferenceKeptWithinTheRange() {
        assertEquals(-20.0, CloneLevel.target(sine(0.01, 2.0, 16_000), 16_000), 1e-9, "a quiet clip is lifted to −20")
        assertEquals(-14.0, CloneLevel.target(sine(0.9, 2.0, 16_000), 16_000), 1e-9, "a loud clip is held at −14")
        assertEquals(-17.01, CloneLevel.target(sine(0.2, 2.0, 16_000), 16_000), 0.1)
        assertEquals(-17.0, CloneLevel.target(FloatArray(16_000), 16_000), 1e-9)
    }

    @Test
    fun aTakeGoesToTheTargetUnderTheLimitWithItsTail() {
        val rate = 24_000
        val quiet = CloneLevel.level(sine(0.05, 2.0, rate), rate, -17.0)
        assertEquals(2 * rate + (rate * CloneLevel.TAIL_SEC).toInt(), quiet.size)
        assertEquals(-17.0, CloneLevel.lufs(quiet.copyOf(2 * rate), rate)!!, 0.1)
        assertTrue(quiet.takeLast((rate * CloneLevel.TAIL_SEC).toInt()).all { it == 0f })
        // A take that peaks at full scale with a loud burst: no sample goes over −2.5 dBFS.
        val burst = sine(0.3, 2.0, rate).also { for (i in rate until rate + 2400) it[i] = if (i % 2 == 0) 1f else -1f }
        val limit = 10.0.pow(CloneLevel.LIMIT_DB / 20)
        val out = CloneLevel.level(burst, rate, -14.0)
        assertTrue(out.all { abs(it) <= limit + 1e-6 }, "peak ${out.maxOf { abs(it) }}")
        // Silence stays silence (no gain on nothing).
        assertTrue(CloneLevel.level(FloatArray(rate), rate, -14.0).all { it == 0f })
    }
}
