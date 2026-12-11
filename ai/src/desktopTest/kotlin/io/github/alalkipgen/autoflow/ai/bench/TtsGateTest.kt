package io.github.alalkipgen.autoflow.ai.bench

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The on-device voice gate's bars: the worst Edge voice + 2 points per part, Latin for information only. */
class TtsGateTest {
    private fun takes(voice: String, cer: (Int) -> Double?, findings: Int = 0, f0: Double = 120.0, rate: Double = 4.0) =
        TtsGate.LINES.map { TtsTake(voice, it, cer(it), if (it == 1) findings else 0, f0, rate) }

    private val edge = takes("Thiha", { 0.01 }, findings = 1) + takes("Nilar", { if (it in TtsGate.LATIN) 0.10 else 0.02 }, rate = 5.0)

    @Test fun aVoiceWithinTwoPointsOfTheWorstEdgeVoicePasses() {
        val v = TtsGate.verdict(edge + takes("thazin", { if (it in TtsGate.LATIN) 0.50 else 0.04 }, findings = 1), "thazin", listOf("Thiha", "Nilar"), 0.4, true)
        assertEquals(0.04, v.voiceBench.bar!!, 1e-9)
        assertTrue(v.voiceBench.pass && v.numbers.pass)
        assertFalse(v.latin.pass, "Latin names are reported, not judged")
        assertEquals(3.2..6.25, v.rateRange)
        assertTrue(v.pass, TtsGate.line(v))
    }

    @Test fun eachBarFailsOnItsOwn() {
        val names = listOf("Thiha", "Nilar")
        assertFalse(TtsGate.verdict(edge + takes("a", { 0.05 }), "a", names, 0.4, true).pass, "read back")
        assertFalse(TtsGate.verdict(edge + takes("b", { 0.0 }, findings = 2), "b", names, 0.4, true).pass, "AudioCheck")
        assertFalse(TtsGate.verdict(edge + takes("c", { 0.0 }, f0 = 400.0), "c", names, 0.4, true).pass, "pitch")
        assertFalse(TtsGate.verdict(edge + takes("d", { 0.0 }, rate = 7.0), "d", names, 0.4, true).pass, "pace")
        assertFalse(TtsGate.verdict(edge + takes("e", { 0.0 }), "e", names, 0.6, true).pass, "speed")
        assertFalse(TtsGate.verdict(edge + takes("f", { 0.0 }), "f", names, 0.4, false).pass, "10 minutes")
        val unread = TtsGate.verdict(edge + takes("g", { if (it == 3) null else 0.0 }), "g", names, 0.4, true)
        assertNull(unread.voiceBench.cer, "a line not read back leaves the part unjudged")
        assertFalse(unread.pass)
    }
}
