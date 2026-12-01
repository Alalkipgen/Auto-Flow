package io.github.alalkipgen.autoflow.core.dubbing

import io.github.alalkipgen.autoflow.core.audio.AudioMetrics
import io.github.alalkipgen.autoflow.core.config.ToolsConfig
import io.github.alalkipgen.autoflow.core.model.ArtifactId
import io.github.alalkipgen.autoflow.core.model.DubOriginal
import io.github.alalkipgen.autoflow.core.model.DubTake
import io.github.alalkipgen.autoflow.core.model.DubbingTool
import io.github.alalkipgen.autoflow.core.recap.Lexicon
import io.github.alalkipgen.autoflow.core.recap.VoiceLock
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleCue
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleDoc
import kotlin.test.*

/** P12-5 (next-level §8): coverage, overlap and the ducked original's gaps — measured from the timelines and AudioCheck. */
class DubCoverageTest {
    private val lex = Lexicon.EMPTY
    private val lock = VoiceLock("gemini", "tts-a", "Kore", "my")
    private val c = ToolsConfig.Dubbing()
    private val doc = SubtitleDoc(source = "srt", nextId = 6, cues = listOf(
        SubtitleCue("c1", 1_000, 4_000, "We leave tonight.", textMy = "ဒီည ထွက်မယ်"),
        SubtitleCue("c2", 3_000, 5_000, "No, we don't.", textMy = "မဟုတ်ဘူး"),
        SubtitleCue("c3", 8_000, 9_000, "[door slams]", textMy = "♪"),
        SubtitleCue("c4", 12_000, 14_000, "Trust me.", textMy = "ယုံပါ"),
        SubtitleCue("c5", 20_000, 21_000, "Go!", textMy = "သွား"),
    ))
    private fun take(id: String, ms: Long, lead: Long = 0) =
        DubTake(ArtifactId("au_${id.padStart(16, '0')}"), DubRules.takeKey(doc.cues.first { it.id == id }, lex, lock, null), ms, lead)
    private fun tool(vararg takes: Pair<String, DubTake>, original: DubOriginal = DubOriginal()) =
        DubbingTool(lock = lock, takes = takes.toMap(), original = original)

    @Test fun soundTagsAreNotSpeech() {
        assertTrue(DubCoverage.isSpeech("We leave tonight."))
        assertTrue(DubCoverage.isSpeech("[JOHN] Go!"))
        assertFalse(DubCoverage.isSpeech("[door slams]")); assertFalse(DubCoverage.isSpeech("♪ (music) ♪")); assertFalse(DubCoverage.isSpeech("  "))
    }

    @Test fun everySpokenLineWithoutAVoiceInTheMixIsNotDubbed() {
        // c3 is a sound tag (not speech); c5 has no take yet.
        val r = DubCoverage.check(tool("c1" to take("c1", 1_500), "c2" to take("c2", 1_000), "c4" to take("c4", 1_200)), doc, 30_000, c, lex)
        assertEquals(listOf("c5"), r.notDubbed.map { it.id }); assertEquals(5, r.notDubbed.single().n)
        assertEquals(3, r.voices); assertEquals(0, r.measured)
        assertNull(r.leaks, "the original is lowered all along (no duck): no gaps")
    }

    @Test fun aVoiceRunningIntoTheNextByMoreThan50MsIsReported() {
        // c1's slot runs to its own end (4 000, past c2's start): a 2 600 ms take speaks 1 000 → 3 600, c2 starts at 3 000.
        val over = DubCoverage.check(tool("c1" to take("c1", 2_600), "c2" to take("c2", 1_000)), doc, 30_000, c, lex)
        assertEquals(listOf(DubCoverageFinding(DubCoverageKind.OVERLAP, "c1", 1, 600, "c2")), over.overlaps)
        // 2 040 ms: 40 ms into c2 — within the limit.
        assertEquals(emptyList(), DubCoverage.check(tool("c1" to take("c1", 2_040), "c2" to take("c2", 1_000)), doc, 30_000, c, lex).overlaps)
    }

    @Test fun audioCheckPlacesTheVoiceByItsLeadAndTail() {
        // The 2 600 ms take's file: 2.8 s long, 0.3 s of lead (the mix skips 0.1 s of it), 0.9 s of tail: speech 200 → 1 800 ms.
        val t = tool("c1" to take("c1", 2_600, lead = 100), "c2" to take("c2", 1_000))
        val metrics = mapOf(t.takes.getValue("c1").au.value to AudioMetrics(2.8, leadSec = 0.3, tailSec = 0.9))
        val v = DubCoverage.voices(t, doc, 30_000, c.minGapMs, c.maxVoiceSpeed, lex) { metrics[it] }
        assertEquals(DubVoice("c1", 1, 1_200, 2_800, measured = true), v.first())
        assertEquals(DubVoice("c2", 2, 3_000, 4_000), v[1])
        val r = DubCoverage.check(t, doc, 30_000, c, lex) { metrics[it] }
        assertEquals(emptyList(), r.overlaps, "measured, c1's voice stops before c2 starts")
        assertEquals(1, r.measured)
    }

    @Test fun theDuckedOriginalComesBackUpWhereTheVoiceIsShorterThanTheLine() {
        val ducked = DubOriginal(duck = true)
        // c4 (12 000 → 14 000): a 1 000 ms voice, down from 11 850 to 13 250 (padded): heard 13 250 → 14 000 = 750 ms.
        // c1 + c2 speak 1 000 → 2 500 and 3 000 → 4 900: one span 850 → 5 150 (the 500 ms pause is held): c1 and c2 are covered.
        val t = tool("c1" to take("c1", 1_500), "c2" to take("c2", 1_900), "c4" to take("c4", 1_000), "c5" to take("c5", 900), original = ducked)
        val r = DubCoverage.check(t, doc, 30_000, c, lex)
        assertEquals(listOf(DubCoverageFinding(DubCoverageKind.LEAK, "c4", 4, 750)), r.leaks)
        assertTrue(r.notDubbed.isEmpty()); assertFalse(r.clean)
        // c5 (20 000 → 21 000) with 900 ms: down to 21 150 — covered. Without the padding c4 would be heard 1 000 ms.
        assertEquals(listOf(DubSpan(850, 5_150), DubSpan(11_850, 13_250), DubSpan(19_850, 21_150)), DubDuck.spans(t, doc, 30_000, c, lex, padded = true))
        assertEquals(listOf(DubSpan(1_000, 4_900), DubSpan(12_000, 13_000), DubSpan(20_000, 20_900)), DubDuck.spans(t, doc, 30_000, c, lex))
        // c4 without its take: NOT_DUBBED only, not a gap as well.
        val noC4 = DubCoverage.check(t.copy(takes = t.takes - "c4"), doc, 30_000, c, lex)
        assertEquals(listOf("c4"), noC4.notDubbed.map { it.id }); assertEquals(emptyList(), noC4.leaks)
        // Muted: the original is never heard, so no gaps.
        assertNull(DubCoverage.check(t.copy(original = DubOriginal(DubOriginal.MUTE, duck = true)), doc, 30_000, c, lex).leaks)
    }

    @Test fun aFullyCoveredDubIsClean() {
        val t = tool("c1" to take("c1", 2_000), "c2" to take("c2", 1_900), "c4" to take("c4", 1_900), "c5" to take("c5", 900), original = DubOriginal(duck = true))
        val r = DubCoverage.check(t, doc, 30_000, c, lex)
        assertTrue(r.clean, r.toString()); assertEquals(emptyList(), r.leaks)
    }

    @Test fun paddingNeverStartsBeforeZero() {
        assertEquals(listOf(DubSpan(0, 600), DubSpan(850, 2_250)), DubDuck.pad(listOf(DubSpan(100, 350), DubSpan(1_000, 2_000)), 150, 250))
    }
}
