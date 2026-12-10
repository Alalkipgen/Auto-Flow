package io.github.alalkipgen.autoflow.media.render

import io.github.alalkipgen.autoflow.core.model.Ratio
import io.github.alalkipgen.autoflow.core.recap.CaptionStyle
import io.github.alalkipgen.autoflow.core.recap.SrtCue
import io.github.alalkipgen.autoflow.core.text.WordSpan
import io.github.alalkipgen.autoflow.core.text.WordTier
import io.github.alalkipgen.autoflow.core.text.WordTiming
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WordKaraokeTest {
    private val text = "ကြွေးကျော် သမ္မတ ၂၀၂၆"

    @Test
    fun eachUnitLightsAtItsFirstSpanInsideItsPart() {
        val cue = SrtCue(1_000, 4_000, text)
        // ကြွေး ကျော် | သမ္မ တ | ၂၀၂၆ — the stacked consonant stays in its syllable.
        val spans = listOf(WordSpan(1_204, 1_500, 0, 5, WordTier.EDGE), WordSpan(1_500, 1_800, 5, 10, WordTier.EDGE),
            WordSpan(2_000, 2_400, 11, 15, WordTier.EDGE), WordSpan(2_400, 2_600, 15, 16, WordTier.EDGE), WordSpan(2_700, 3_500, 17, 21, WordTier.EDGE))
        val parts = listOf(SrtCue(1_000, 2_500, "ကြွေးကျော် သမ္မတ"), SrtCue(2_500, 4_000, "၂၀၂၆"))
        val steps = WordKaraoke.steps(cue, parts, spans)!!
        // Whole centiseconds; the first unit of a part takes the text before it; a unit heard before its part shows is lit when it shows.
        assertEquals(listOf(KaraokeStep(0, 1_200), KaraokeStep(5, 1_500), KaraokeStep(11, 2_000), KaraokeStep(15, 2_400)), steps[0])
        assertEquals(listOf(KaraokeStep(0, 2_700)), steps[1])
        assertNull(WordKaraoke.steps(cue, listOf(SrtCue(1_000, 4_000, "ကြွေးကျော် သမ္မ")), spans), "parts that lost a unit light nothing")
    }

    @Test
    fun theLitTextGrowsStepByStep() {
        val o = Overlay(text, 1_000, 4_000, "Pyidaungsu", 60, karaoke = listOf(KaraokeStep(0, 1_200), KaraokeStep(11, 2_000), KaraokeStep(17, 2_700)))
        assertEquals(0, WordKaraoke.litTo(o, 1_190))
        assertEquals(11, WordKaraoke.litTo(o, 1_200))
        assertEquals(17, WordKaraoke.litTo(o, 2_699))
        assertEquals(text.length, WordKaraoke.litTo(o, 2_700))
        assertEquals(text.length, WordKaraoke.litTo(o.copy(karaoke = emptyList()), 0))
        assertEquals("#8CFFE14D", WordKaraoke.dim("#FFE14D"))
    }

    @Test
    fun theAssStepsEachUnitWithTheDimAsSecondaryColour() {
        val o = Overlay("ကြွေး Hi ၂၀", 1_005, 3_000, "Pyidaungsu", 60, color = "#FFE14D",
            karaoke = listOf(KaraokeStep(0, 1_200), KaraokeStep(6, 1_500), KaraokeStep(9, 2_000)))
        val ass = AssWriter.write(listOf(o, o.copy(text = "plain", karaoke = emptyList())), RenderPresets.export(Ratio.R16_9)) { null }
        assertTrue("Style: s1,Pyidaungsu,60,&H004DE1FF,&H734DE1FF," in ass, ass)
        assertTrue("Style: s2,Pyidaungsu,60,&H004DE1FF,&H004DE1FF," in ass, "no karaoke, no dim: as before\n$ass")
        // Centiseconds from the Dialogue's start (1.00 s): 20 before the first step, then each step until the next, the last until the end.
        assertTrue("{\\k20}{\\k30}ကြွေး {\\k50}Hi {\\k100}၂၀\n" in ass, ass)
        assertTrue("}plain\n" in ass, ass)
    }

    @Test
    fun theBurnTimesOnlyTheCuesItHasWordsFor() {
        val cues = listOf(SrtCue(0, 2_000, "ဒီည ထွက်သွားရမယ်"), SrtCue(2_000, 4_000, "မိုးမရွာခင်"))
        val style = CaptionStyle()
        val plain = SubtitleBurn.overlays(cues, 1920, 1080, "Pyidaungsu", style, BurnLength.LONG)
        val sung = SubtitleBurn.overlays(cues, 1920, 1080, "Pyidaungsu", style, BurnLength.LONG,
            words = { c -> if (c.startMs == 0L) WordTiming.interpolate(c.text, 200, 1_800) else null })
        assertEquals(plain, sung.map { it.copy(karaoke = emptyList()) }, "the same parts at the same times")
        assertEquals(6, sung[0].karaoke.size)
        assertEquals(200, sung[0].karaoke.first().atMs)
        assertTrue(sung[1].karaoke.isEmpty())
    }
}
