package io.github.alalkipgen.autoflow.ai.bench

import io.github.alalkipgen.autoflow.media.audio.VoiceStyle
import kotlin.test.*

/** N-18a (D-188): the elder-voice decision rule on made-up takes — pass, each way to fail, the strongest preset, the report. */
class ElderVoiceTest {
    private val light = ElderVoice.LIGHT
    private val strong = VoiceStyle.STRONG

    /** Five sentences of [voice]: plain at 180 Hz / 4 s / CER 0.01, each preset as asked unless [change] says otherwise. */
    private fun voice(voice: String, change: (StyleTake) -> StyleTake = { it }) = (1..5).flatMap { s ->
        listOf(StyleTake(voice, s, ElderVoice.PLAIN, 4.0, 0.01, 180.0, emptyList())) +
            ElderVoice.PRESETS.map { p -> change(StyleTake(voice, s, p.id, 4.0 / p.tempo, 0.015, 180.0 * p.pitch, emptyList())) }
    }

    @Test fun bothPresetsPassAndTheStrongestIsOffered() {
        val r = ElderVoice.results(voice("Kore") + voice("Thiha"))
        assertEquals(4, r.size)
        assertTrue(r.all { it.pass }, r.toString())
        assertEquals(strong.id, ElderVoice.decide(r))
        assertEquals(0.89, r.first { it.voice == "Kore" && it.style == strong.id }.pitch!!, 1e-9)
    }

    @Test fun eachRuleFailsAPreset() {
        fun failing(change: (StyleTake) -> StyleTake) = ElderVoice.results(voice("Kore") + voice("Thiha", change)).single { it.voice == "Thiha" && it.style == strong.id }
        val s = strong.id
        assertTrue(failing { if (it.style == s) it.copy(cer = 0.04) else it }.why.single().startsWith("CER 0.040 > 0.010"))
        assertEquals("not read back: sentence 3", failing { if (it.style == s && it.sentence == 3) it.copy(cer = null) else it }.why.single())
        assertTrue(failing { if (it.style == s) it.copy(f0 = 180.0 * 0.95) else it }.why.single().startsWith("pitch ×0.950"))
        assertTrue(failing { if (it.style == s) it.copy(seconds = 4.0) else it }.why.single().startsWith("length ×1.000"))
        assertEquals("1 take(s) with a new AudioCheck finding",
            failing { if (it.style == s && it.sentence == 2) it.copy(findings = listOf("LONG_PAUSE")) else it }.why.single())
        // A finding the plain take had already is not new.
        val both = voice("Thiha") { if (it.sentence == 2) it.copy(findings = listOf("TAIL")) else it }
            .map { if (it.style == ElderVoice.PLAIN && it.sentence == 2) it.copy(findings = listOf("TAIL")) else it }
        assertTrue(ElderVoice.results(both).all { it.pass })
        // Pitch and CER within the margins pass.
        assertTrue(failing { if (it.style == s) it.copy(f0 = 180.0 * 0.91, cer = 0.03) else it }.pass)
    }

    @Test fun onlyLightPassesOrNothingDoes() {
        val strongSlow: (StyleTake) -> StyleTake = { if (it.style == strong.id) it.copy(cer = 0.2) else it }
        assertEquals(light.id, ElderVoice.decide(ElderVoice.results(voice("Kore", strongSlow) + voice("Thiha"))))
        val bad: (StyleTake) -> StyleTake = { it.copy(cer = 0.3) }
        assertNull(ElderVoice.decide(ElderVoice.results(voice("Kore", bad) + voice("Thiha"))))
        assertNull(ElderVoice.decide(ElderVoice.results(voice("Kore"))), "one voice is not enough")
        assertTrue(ElderVoice.results(voice("Kore") { it }.filter { it.style != ElderVoice.PLAIN || it.cer == null }).all { "no plain take read back" in it.why })
    }

    @Test fun reportAndCsv() {
        val takes = voice("Kore") + voice("Thiha")
        val r = ElderVoice.results(takes)
        val md = ElderVoice.markdown(takes, r, ElderVoice.decide(r), "2026-12-01", listOf("Gemini tokens: 12 000 of the 250 000 cap."))
        assertTrue("| Kore | elder-strong | 0.015 | 0.010 | ×0.890 | ×1.176 | 0 | pass |" in md, md)
        assertTrue("N-18b offers **elder-strong**" in md && "- Gemini tokens: 12 000" in md)
        assertEquals("voice,sentence,style,seconds,cer,f0,findings", ElderVoice.csv(takes).lines().first())
        assertEquals("Kore,1,elder-light,4.35,0.015,169.2,", ElderVoice.csv(takes).lines()[2])
    }
}
