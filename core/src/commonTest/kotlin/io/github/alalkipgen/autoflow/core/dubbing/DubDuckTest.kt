package io.github.alalkipgen.autoflow.core.dubbing

import io.github.alalkipgen.autoflow.core.model.CoreJson
import io.github.alalkipgen.autoflow.core.model.ArtifactId
import io.github.alalkipgen.autoflow.core.model.DubMusic
import io.github.alalkipgen.autoflow.core.model.DubOriginal
import io.github.alalkipgen.autoflow.core.model.DubTake
import io.github.alalkipgen.autoflow.core.model.DubbingTool
import io.github.alalkipgen.autoflow.core.recap.Lexicon
import io.github.alalkipgen.autoflow.core.recap.VoiceLock
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleCue
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleDoc
import kotlin.test.*

/** D-110 (specs/dubbing.md §6): ducking follows the dub's own timeline — the same spans and curve in preview and export. */
class DubDuckTest {
    private val lex = Lexicon.EMPTY
    private val lock = VoiceLock("gemini", "tts-a", "Kore", "my")
    private val doc = SubtitleDoc(source = "srt", nextId = 4, cues = listOf(
        SubtitleCue("c1", 1_000, 2_000, "One.", textMy = "တစ်။"),
        SubtitleCue("c2", 3_000, 4_000, "Two.", textMy = "နှစ်။"),
        SubtitleCue("c3", 6_000, 7_000, "Three.", textMy = "သုံး။"),
    ))
    private fun take(id: String, ms: Long, lead: Long = 0) =
        DubTake(ArtifactId("au_${id.padStart(16, '0')}"), DubRules.takeKey(doc.cues.first { it.id == id }, lex, lock, null), ms, lead)

    @Test fun spansRunFromEachLineToWhereItsVoiceStops() {
        val tool = DubbingTool(lock = lock, takes = mapOf("c1" to take("c1", 900, lead = 120), "c2" to take("c2", 3_000), "c3" to take("c3", 2_500)))
        // c2: 3 000 ms in a 2 900 ms slot at up to 1.1× → 1.04× → 2 885 ms; c3 keeps 1.0× (its slot runs to 10 000)
        assertEquals(listOf(DubSpan(1_000, 1_900), DubSpan(3_000, 5_885), DubSpan(6_000, 8_500)),
            DubDuck.voiceSpans(tool, doc, 10_000, 100, 1.1, lex))
        // at 1.0× the long take is cut at its slot; a line with no current take has no span
        assertEquals(listOf(DubSpan(3_000, 5_900), DubSpan(6_000, 8_500)), DubDuck.voiceSpans(tool.copy(takes = tool.takes - "c1"), doc, 10_000, 100, 1.0, lex))
        assertEquals(emptyList(), DubDuck.voiceSpans(null, doc, 10_000, 100, 1.0, lex))
    }

    @Test fun shortPausesStayDownAndSpansComeInTimeOrder() {
        val spans = listOf(DubSpan(6_000, 8_500), DubSpan(1_000, 1_900), DubSpan(2_500, 2_600), DubSpan(9_000, 9_000))
        // 1 900 → 2 500 is shorter than the 1 000 ms hold; 2 600 → 6 000 is not; an empty span is dropped
        assertEquals(listOf(DubSpan(1_000, 2_600), DubSpan(6_000, 8_500)), DubDuck.merge(spans, 1_000, 300))
        // two ramps (2 × 400) win over a shorter hold
        assertEquals(listOf(DubSpan(1_000, 2_600), DubSpan(6_000, 8_500)), DubDuck.merge(spans, 100, 400))
        assertEquals(listOf(DubSpan(1_000, 1_900), DubSpan(2_500, 2_600), DubSpan(6_000, 8_500)), DubDuck.merge(spans, 100, 200))
    }

    @Test fun theLevelIsDownUnderTheVoiceUpBetweenAndLinearInTheRamps() {
        val spans = listOf(DubSpan(1_000, 2_000), DubSpan(4_000, 5_000))
        fun at(ms: Long) = DubDuck.level(ms, spans, 0.15, 1.0, 300)
        assertEquals(1.0, at(0), 1e-9)
        assertEquals(1.0, at(700), 1e-9, "the fade starts one ramp before the voice")
        assertEquals(0.575, at(850), 1e-9)
        assertEquals(0.15, at(1_000), 1e-9, "down when the voice starts")
        assertEquals(0.15, at(2_000), 1e-9)
        assertEquals(0.575, at(2_150), 1e-9)
        assertEquals(1.0, at(2_300), 1e-9)
        assertEquals(1.0, at(3_000), 1e-9)
        assertEquals(0.15, at(4_500), 1e-9)
        assertEquals(1.0, at(9_000), 1e-9)
        assertEquals(0.4, DubDuck.level(5_000, emptyList(), 0.1, 0.4, 300), 1e-9, "no spans = the level between lines")
        assertEquals(0.15, DubDuck.level(0, listOf(DubSpan(0, 500)), 0.15, 1.0, 300), 1e-9, "a line at 0 is down from the start")
        assertEquals(20, DubDuck.ramp(0))
    }

    @Test fun musicIsKeptByItsHashAndOldProjectsReadAsBefore() {
        assertEquals("library/music-0123456789ab.mp3", DubDuck.musicFile("0123456789abcdef", "mp3"))
        val plain = DubbingTool()
        assertFalse(CoreJson.encodeToString(DubbingTool.serializer(), plain).contains("music"))
        assertFalse(CoreJson.encodeToString(DubbingTool.serializer(), plain).contains("duck"))
        val t = plain.copy(original = DubOriginal(duck = true), music = DubMusic("library/music-0123456789ab.mp3", "Calm"))
        val back = CoreJson.decodeFromString(DubbingTool.serializer(), CoreJson.encodeToString(DubbingTool.serializer(), t))
        assertEquals(t, back)
        assertEquals(0.18, back.music!!.volume)
        assertTrue(back.music!!.duck)
        assertFalse(CoreJson.decodeFromString(DubbingTool.serializer(), """{"original":{"mode":"lower","volume":0.2}}""").original.duck)
    }
}
