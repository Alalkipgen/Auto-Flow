package io.github.alalkipgen.autoflow.core.ondevice

import kotlin.math.abs
import kotlin.math.log10
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Phase 15 F3c: what the VAD hears and what SenseVoice reads. */
class SpeechCutsTest {
    private fun tone(n: Int, amp: Int) = ShortArray(n) { if (it % 2 == 0) amp.toShort() else (-amp).toShort() }

    @Test
    fun quietSoundIsBroughtUpForTheVadAndLoudSoundIsLeftAlone() {
        val t = VadTuning(levelDb = -20f, maxGainDb = 40f)
        val quiet = SpeechCuts.vadGain(tone(16_000, 20), t) // ≈ −64 dBFS → capped at +40 dB
        assertEquals(100f, quiet, 0.01f)
        val mid = SpeechCuts.vadGain(tone(16_000, 328), t) // ≈ −40 dBFS → +20 dB
        assertTrue(abs(20 * log10(mid) - 20) < 0.2, "gain $mid")
        assertEquals(1f, SpeechCuts.vadGain(tone(16_000, 16_000), t), "never made quieter")
        assertEquals(1f, SpeechCuts.vadGain(ShortArray(16_000), t), "silence")
        assertEquals(1f, SpeechCuts.vadGain(ShortArray(100), t), "shorter than a frame")
    }

    @Test
    fun aStretchIsReadWithPaddingButNeverPastHalfwayToItsNeighbour() {
        val t = VadTuning(padMs = 300, leadMs = 200)
        // 16 kHz: 300 ms = 4 800 samples, 200 ms = 3 200.
        val cuts = SpeechCuts.cuts(listOf(10_000 to 20_000, 22_000 to 40_000, 60_000 to 70_000), total = 72_000, rate = 16_000, tuning = t)
        assertEquals(SpeechCuts.Cut(10_000, 20_000, 5_200, 21_000, 6_800), cuts[0])
        assertEquals(SpeechCuts.Cut(22_000, 40_000, 21_000, 44_800, 20_000), cuts[1], "lead stops at the previous stretch's end")
        assertEquals(SpeechCuts.Cut(60_000, 70_000, 55_200, 72_000, 56_800), cuts[2], "the last one stops at the end of the sound")
        assertEquals(0, SpeechCuts.cuts(listOf(1_000 to 9_000), 9_000, 16_000, t).single().lineStart, "never before the sound")
        assertTrue(SpeechCuts.cuts(emptyList(), 9_000, 16_000, t).isEmpty())
    }
}
