package io.github.alalkipgen.autoflow.media.audio

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SoundMatchTest {
    private val rate = 16_000

    /** A film's sound: noise whose loudness changes every 50 ms, the same for a [seed] at any read. */
    private fun at(seed: Long, i: Long): Int {
        val amp = (mix(i.floorDiv(800L) * 31 + seed) and 0x1FFF).toInt()
        val noise = (mix(i * 7 + seed * 1_000_003L) and 0xFFFF).toInt() - 32_768
        return amp * noise / 32_768
    }

    private fun mix(x: Long): Long {
        var z = x + -0x61c8864680b583ebL
        z = (z xor (z ushr 30)) * -0x40a7b892e31b1a47L
        z = (z xor (z ushr 27)) * -0x6b2fb644ecceee15L
        return (z xor (z ushr 31)) and Long.MAX_VALUE
    }

    private fun span(seed: Long, fromMs: Long, toMs: Long, gain: Double = 1.0) =
        ShortArray(((toMs - fromMs) * rate / 1000).toInt()) { j -> (at(seed, fromMs * rate / 1000 + j) * gain).toInt().toShort() }

    @Test
    fun anotherEncodeOfTheSameSoundLinesUpAtItsShift() {
        val phone = span(1, 10_000, 20_000)
        // The copy has the sound 30 ms later, quieter: its 10–20 s span read with 1 s more on each side.
        val copy = span(1, 9_000 - 30, 21_000 - 30, gain = 0.6)
        val lag = assertNotNull(SoundMatch.lag(phone, copy, rate, 1_000))
        assertEquals(30, lag.ms)
        assertTrue(lag.score > 0.95, "${lag.score}")
        assertEquals(-500, SoundMatch.lag(phone, span(1, 9_500, 21_500), rate, 1_000)!!.ms, "a copy 0.5 s early")
    }

    @Test
    fun anotherFilmIsNotAlikeAndSilenceIsNothingToCompare() {
        val other = assertNotNull(SoundMatch.lag(span(1, 10_000, 20_000), span(2, 9_000, 21_000), rate, 1_000))
        assertTrue(other.score < SoundMatch.ALIKE, "${other.score}")
        assertNull(SoundMatch.lag(ShortArray(rate * 10), span(1, 9_000, 21_000), rate, 1_000))
    }
}
