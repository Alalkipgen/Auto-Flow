package io.github.alalkipgen.autoflow.core.dubbing

import io.github.alalkipgen.autoflow.core.model.ArtifactId
import io.github.alalkipgen.autoflow.core.model.DubSpeaker
import io.github.alalkipgen.autoflow.core.model.DubTake
import io.github.alalkipgen.autoflow.core.model.DubbingTool
import io.github.alalkipgen.autoflow.core.recap.Lexicon
import io.github.alalkipgen.autoflow.core.recap.VoiceLock
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleCue
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleDoc
import kotlin.test.*

/** P12-6 (D-170): each speaker's own voice, a one-voice view for the flag off, and even levels across voices. */
class DubVoicesTest {
    private val kore = VoiceLock("gemini", "tts-a", "Kore", "my")
    private val puck = VoiceLock("gemini", "tts-a", "Puck", "my")
    private val nilar = VoiceLock("edge", "edge", "my-MM-NilarNeural", "my")
    private val doc = SubtitleDoc(source = "srt", nextId = 5, cues = listOf(
        SubtitleCue("c1", 0, 1_500, "Hi.", textMy = "ဟိုင်း။", speaker = "S1"),
        SubtitleCue("c2", 2_000, 4_000, "Who?", textMy = "ဘယ်သူလဲ။", speaker = "S2"),
        SubtitleCue("c3", 4_500, 6_000, "Me.", textMy = "ကျွန်တော်။", speaker = "S9"),
        SubtitleCue("c4", 6_500, 8_000, "Ok.", textMy = "အိုကေ။"),
    ))
    private val speakers = listOf(DubSpeaker("S1", voice = puck), DubSpeaker("S2"))
    private val tool = DubbingTool(lock = kore, tone = "news", speakers = speakers)

    @Test fun aLineIsSaidInItsSpeakersVoiceElseTheProjectVoice() {
        assertEquals(listOf(puck, kore, kore, kore), doc.cues.map { DubRules.lockFor(tool, it) }, "S2 has no voice, S9 is unknown, c4 has no speaker")
        assertNull(DubRules.lockFor(null, doc.cues[0]))
        assertEquals(puck, DubRules.lockFor(tool.copy(lock = null), doc.cues[0]))
        assertEquals(listOf(kore, puck), DubRules.voices(tool, doc, Lexicon.EMPTY), "the project voice first")
        assertEquals(listOf(kore), DubRules.voices(DubbingTool(lock = kore), doc, Lexicon.EMPTY))
    }

    @Test fun aTakeIsCurrentOnlyForTheVoiceThatSaysItsLine() {
        val take = { c: SubtitleCue, v: VoiceLock -> DubTake(ArtifactId("au_${c.id}${v.voice}"), DubRules.takeKey(c, Lexicon.EMPTY, v, "news"), 900) }
        val spoken = tool.copy(takes = mapOf("c1" to take(doc.cues[0], puck), "c2" to take(doc.cues[1], kore)))
        assertNotNull(DubRules.currentTake(spoken, doc.cues[0], Lexicon.EMPTY))
        assertNotNull(DubRules.currentTake(spoken, doc.cues[1], Lexicon.EMPTY))
        assertEquals(listOf("c3", "c4"), DubRules.toSpeak(spoken, doc, Lexicon.EMPTY))
        val changed = spoken.copy(speakers = listOf(DubSpeaker("S1", voice = nilar), DubSpeaker("S2")))
        assertNull(DubRules.currentTake(changed, doc.cues[0], Lexicon.EMPTY), "S1's voice changed: its line is spoken again")
        assertNotNull(DubRules.currentTake(changed, doc.cues[1], Lexicon.EMPTY), "the other lines keep their takes")
        assertNull(DubRules.currentTake(spoken.copy(lock = null), doc.cues[0], Lexicon.EMPTY), "no project voice = nothing current, as before")
    }

    @Test fun oneVoiceLeavesTheSpeakersVoicesOutAndChangesNothingElse() {
        val one = DubRules.oneVoice(tool)!!
        assertEquals(listOf(kore, kore, kore, kore), doc.cues.map { DubRules.lockFor(one, it) })
        assertEquals(listOf("S1", "S2"), one.speakers.map { it.id })
        assertEquals(tool.copy(speakers = listOf(DubSpeaker("S1"), DubSpeaker("S2"))), one)
        val plain = DubbingTool(lock = kore, speakers = listOf(DubSpeaker("S1")))
        assertSame(plain, DubRules.oneVoice(plain), "nothing to leave out: the same object")
        assertNull(DubRules.oneVoice(null))
    }

    @Test fun voicesAreEvenedToTheProjectVoiceWithinLimitsAndOneVoiceIsUntouched() {
        val lines = listOf(DubLevel("a1", kore, -20.0, 0.5), DubLevel("a2", kore, -22.0, 0.5), DubLevel("a3", kore, -21.0, 0.5),
            DubLevel("b1", puck, -27.0, 0.2), DubLevel("b2", puck, -25.0, 0.25),
            DubLevel("n1", nilar, -15.0, 0.9), DubLevel("n2", nilar, null))
        val g = DubLevels.gains(lines, kore)
        assertNull(g["a1"], "the reference voice does not move")
        assertEquals(5.0, g["b1"]); assertEquals(5.0, g["b2"], "one gain per voice: median −26 → −21")
        assertEquals(-6.0, g["n1"]); assertEquals(-6.0, g["n2"], "an unmeasured take moves with its voice")
        assertTrue(DubLevels.gains(lines.filter { it.voice == kore }, kore).isEmpty(), "one voice: the mix is as before")
        assertTrue(DubLevels.gains(lines.take(3) + DubLevel("x", puck, null), kore).isEmpty(), "a second voice without a measure: nothing moves")
        // never so far up that the loudest take clips (1 dB kept), never more than 12 dB
        val loudPeak = DubLevels.gains(listOf(DubLevel("a", kore, -14.0, 0.9), DubLevel("b", puck, -30.0, 0.5)), kore)
        assertEquals(5.0, loudPeak["b"], "0.5 peak leaves 6 dB, minus the 1 dB headroom")
        assertEquals(12.0, DubLevels.gains(listOf(DubLevel("a", kore, -10.0), DubLevel("b", puck, -40.0)), kore)["b"])
        assertEquals(-12.0, DubLevels.gains(listOf(DubLevel("a", kore, -40.0), DubLevel("b", puck, -10.0)), kore)["b"])
        assertTrue(DubLevels.gains(listOf(DubLevel("a", kore, -20.0), DubLevel("b", puck, -20.4)), kore).isEmpty(), "under 0.5 dB is left")
        // the project voice not speaking: the voice with the most lines is the reference
        assertEquals(mapOf("p1" to 4.0), DubLevels.gains(listOf(DubLevel("n1", nilar, -18.0), DubLevel("n2", nilar, -18.0), DubLevel("p1", puck, -22.0)), kore))
        assertEquals(2.5, DubLevels.median(listOf(4.0, 1.0, 3.0, 2.0)))
    }
}
