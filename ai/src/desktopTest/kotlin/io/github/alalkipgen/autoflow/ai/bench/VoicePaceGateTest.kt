package io.github.alalkipgen.autoflow.ai.bench

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class VoicePaceGateTest {
    /** 25 lines of [syllables] each spoken at [rate] syllables per second. */
    private fun voice(rate: Double, syllables: Int = 30) = (1..25).map { VoicePaceGate.Line(it, syllables, (syllables / rate * 1000).toLong()) }

    @Test fun aFastVoicePredictsBetterAtItsOwnRate() {
        val v = VoicePaceGate.score("Nilar", voice(4.6))
        assertEquals(listOf(4.6, 4.6), v.rates)
        assertTrue(v.errorMs!! <= 1, "at most a rounding off")
        assertTrue(v.defaultErrorMs!! > 900, "30 syllables at 4.0 is 7.5 s against 6.5 s")
        assertTrue(v.passes)
    }

    @Test fun theBudgetLimitsHoldInTheGateToo() {
        val v = VoicePaceGate.score("Slow", voice(2.6))
        assertEquals(listOf(3.0, 3.0), v.rates, "a measured 2.6 is used as 3.0")
        assertTrue(v.passes, "3.0 is still nearer 2.6 than 4.0 is")
    }

    @Test fun aVoiceAtFourDoesNotPassAndTooLittleSpeechIsNotMeasured() {
        assertFalse(VoicePaceGate.score("Four", voice(4.0)).passes, "no better than 4.0")
        val short = VoicePaceGate.score("Short", voice(4.6, syllables = 4))
        assertFalse(short.measured, "12 lines of 4 syllables are under 30 s and 60 syllables")
        assertTrue("- Gate: 1/1" in VoicePaceGate.markdown(listOf(VoicePaceGate.score("Nilar", voice(4.6)), short), emptyMap(), emptyList()))
    }
}
