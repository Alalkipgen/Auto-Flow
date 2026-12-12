package io.github.alalkipgen.autoflow.ai.bench

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The voice clone gate's bars: the worst Edge voice + 3 points on the Voice Bench lines, the voice-match midpoint. */
class CloneGateTest {
    private fun takes(voice: String, cer: (Int) -> Double?, findings: Int = 0) =
        TtsGate.LINES.map { TtsTake(voice, it, cer(it), if (it == 1) findings else 0, 120.0, 4.0) }

    private val edge = takes("Thiha", { 0.01 }, findings = 1) + takes("Nilar", { if (it in TtsGate.VOICE_BENCH) 0.018 else 0.30 })
    private val names = listOf("Thiha", "Nilar")
    private val close = CloneGate.Match(take = 0.62, same = 0.70, different = 0.20)

    @Test fun aCloneWithinThreePointsThatSoundsLikeItsReferencePasses() {
        // Numbers and Latin lines are recorded, not judged: the clone has no numbers-as-words frontend.
        val v = CloneGate.verdict(edge + takes("clone-a", { if (it in TtsGate.VOICE_BENCH) 0.048 else 0.40 }, findings = 1), "clone-a", names, close, 2900, 6.1, true)
        assertEquals(0.048, v.words.bar!!, 1e-9)
        assertEquals(0.45, close.bar!!, 1e-9)
        assertEquals(CloneGate.Result.PASS, v.result, CloneGate.line(v))
        assertTrue(v.android)
        assertFalse(v.copy(peakRamMb = 3900).android, "above 3 GB: Desktop only")
    }

    @Test fun eachBarFailsOnItsOwnAndTheFloorIsAWarningChoice() {
        fun r(cer: Double, findings: Int = 0, match: CloneGate.Match = close, stable: Boolean = true) =
            CloneGate.verdict(edge + takes("c", { cer }, findings), "c", names, match, 2000, 6.0, stable).result
        assertEquals(CloneGate.Result.FLOOR, r(0.06), "read back between the bar and the floor")
        assertEquals(CloneGate.Result.FAIL, r(0.09), "read back below the floor")
        assertEquals(CloneGate.Result.FLOOR, r(0.0, findings = 3), "AudioCheck")
        assertEquals(CloneGate.Result.FAIL, r(0.0, findings = 5))
        assertEquals(CloneGate.Result.FLOOR, r(0.0, match = close.copy(take = 0.40)), "closer to the reference than Edge, below the midpoint")
        assertEquals(CloneGate.Result.FAIL, r(0.0, match = close.copy(take = 0.15)), "no closer than Edge")
        assertEquals(CloneGate.Result.FAIL, r(0.0, stable = false), "10 minutes")
        assertEquals(CloneGate.Result.FAIL, r(0.0, match = close.copy(take = null)), "not measured")
    }

    @Test fun theGateIsItsWorstReferenceVoice() {
        val pass = CloneGate.verdict(edge + takes("a", { 0.0 }), "a", names, close, 2000, 6.0, true)
        val floor = CloneGate.verdict(edge + takes("b", { 0.06 }), "b", names, close, 2000, 6.0, true)
        assertEquals(CloneGate.Result.PASS, CloneGate.overall(listOf(pass)))
        assertEquals(CloneGate.Result.FLOOR, CloneGate.overall(listOf(pass, floor)))
        assertEquals(CloneGate.Result.FAIL, CloneGate.overall(emptyList()))
    }
}
