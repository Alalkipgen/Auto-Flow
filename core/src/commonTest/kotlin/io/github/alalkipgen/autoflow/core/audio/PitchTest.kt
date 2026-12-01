package io.github.alalkipgen.autoflow.core.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** N-18a (D-188): the median pitch of voiced frames — harmonic tones, a gliding tone, pauses, silence and noise. */
class PitchTest {
    private val rate = 16_000

    /** A voice-like tone: [hz] with four harmonics (the second the strongest), [sec] long, a pause every second. */
    private fun voice(hz: Double, sec: Double = 3.0, pauses: Boolean = true) = FloatArray((sec * rate).toInt()) { i ->
        val t = i.toDouble() / rate
        if (pauses && t % 1.0 > 0.75) 0f
        else (0.3 * sin(2 * PI * hz * t) + 0.4 * sin(4 * PI * hz * t) + 0.2 * sin(6 * PI * hz * t) + 0.1 * sin(8 * PI * hz * t)).toFloat()
    }

    @Test fun harmonicTonesGiveTheirFundamental() {
        for (hz in listOf(85.0, 120.0, 180.0, 240.0, 330.0)) {
            val f0 = Pitch.medianF0(voice(hz), rate)!!
            assertTrue(abs(f0 - hz) / hz < 0.02, "$hz Hz → $f0 Hz")
        }
    }

    @Test fun aLoweredToneIsMeasuredLowerByTheSameRatio() {
        val a = Pitch.medianF0(voice(200.0), rate)!!
        val b = Pitch.medianF0(voice(200.0 * 0.89), rate)!!
        assertTrue(abs(b / a - 0.89) < 0.01, "ratio ${b / a}")
    }

    @Test fun aGlideGivesItsMiddle() {
        val sec = 2.0
        var phase = 0.0
        val glide = FloatArray((sec * rate).toInt()) { i ->
            phase += 2 * PI * (150.0 + 100.0 * i / (sec * rate)) / rate
            (0.5 * sin(phase) + 0.3 * sin(2 * phase)).toFloat()
        }
        val f0 = Pitch.medianF0(glide, rate)!!
        assertTrue(abs(f0 - 200.0) < 6.0, "150 → 250 Hz glide → $f0 Hz")
    }

    @Test fun silenceNoiseAndShortSoundsGiveNothing() {
        assertNull(Pitch.medianF0(FloatArray(rate), rate))
        val r = Random(7)
        assertNull(Pitch.medianF0(FloatArray(2 * rate) { (r.nextDouble() * 2 - 1).toFloat() }, rate), "white noise is not voiced")
        assertNull(Pitch.medianF0(voice(150.0, sec = 0.05, pauses = false), rate), "too short")
    }
}
