package io.github.alalkipgen.autoflow.core.ondevice

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** One scoring for both engines. */
class AsrScoreTest {
    @Test
    fun wordsForEnglishCharactersForCjk() {
        assertEquals(listOf("the", "boy", "s", "gold"), AsrScore.units("The boy's, GOLD!", "en"))
        assertEquals(listOf("开", "饭", "9", "点"), AsrScore.units("开饭 9点。", "zh"))
        assertEquals(AsrScore.units("조금만 생각을", "ko"), AsrScore.units("조 금만 생각 을", "ko"), "Korean spacing is not scored")
        assertEquals(listOf("a", "1"), AsrScore.units("Ａ１", "zh"), "full-width ASCII is plain")
    }

    @Test
    fun numbersCanBeLeftOutOnBothSides() {
        val ref = "Predicted with one-hundred percent certainty in 2020"
        val hyp = "predicted with 100% certainty in twenty twenty"
        assertTrue(AsrScore.count(ref, hyp, "en").edits > 0)
        assertEquals(AsrScore.Count(0, 4), AsrScore.count(ref, hyp, "en", numberFree = true))
        assertEquals(0, AsrScore.count("五十円のパン", "50円のパン", "ja", numberFree = true).edits)
    }

    @Test
    fun editDistanceAndRates() {
        assertEquals(1, AsrScore.editDistance(listOf("a", "b", "c"), listOf("a", "c")))
        assertEquals(2, AsrScore.editDistance(emptyList(), listOf("x", "y")))
        assertEquals(0.25, AsrScore.Count(1, 4).rate)
        assertEquals(AsrScore.Count(3, 10), AsrScore.Count(1, 4) + AsrScore.Count(2, 6))
        assertEquals(0.0, AsrScore.Count(0, 0).rate)
    }

    @Test
    fun theGateAllowsThreePoints() {
        assertTrue(AsrScore.passes(AsrScore.Count(8, 100), AsrScore.Count(5, 100)))
        assertFalse(AsrScore.passes(AsrScore.Count(9, 100), AsrScore.Count(5, 100)))
    }

    @Test
    fun cueHitsWithin300Ms() {
        assertEquals(2, AsrScore.cueHits(listOf(1_000, 5_000, 9_000), listOf(9_250, 1_300, 4_500)))
        assertEquals(0, AsrScore.cueHits(listOf(1_000), emptyList()))
    }

    @Test
    fun burmeseIsCountedBySyllableAfterReadBacksNormaliser() {
        assertEquals(listOf("မြန်", "မာ", "စာ"), AsrScore.units("မြန်မာ  စာ။", "my"))
        assertEquals(AsrScore.Count(0, 3), AsrScore.count("မြန်မာ စာ", "မြန်မာစာ ။", "my"), "spaces and punctuation do not count")
        assertEquals(AsrScore.Count(1, 3), AsrScore.count("မြန်မာစာ", "မြန်မာ", "my"))
        assertEquals(AsrScore.count("၅ နှစ်", "5 နှစ်", "my"), AsrScore.Count(0, AsrScore.units("၅ နှစ်", "my").size), "Myanmar and ASCII digits read alike")
    }
}
