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
    fun thaiAndHindiKeepTheirVowelSigns() {
        // สวัสดี: ส ว ั ส ด ี — the two vowel signs are combining marks and stay characters of their own.
        assertEquals(listOf("ส", "ว", "\u0E31", "ส", "ด", "\u0E35"), AsrScore.units("สวัสดี ", "th"))
        assertEquals(AsrScore.units("สวัสดีครับ", "th"), AsrScore.units("สวัสดี ครับ", "th"), "Thai spacing is not scored")
        // नमस्ते दुनिया: two words, not split at the virama or the vowel signs.
        assertEquals(listOf("नमस्ते", "दुनिया"), AsrScore.units("नमस्ते, दुनिया।", "hi"))
    }

    @Test
    fun theFloorIsTwiceTheBarAndNeverUnderFifteen() {
        assertEquals(15.0, AsrScore.floor(5.3))
        assertEquals(35.2, AsrScore.floor(17.6))
        // Bar 5 + 3 = 8 %, floor 16 %: 16 % is within the floor, 17 % is not.
        assertTrue(AsrScore.withinFloor(AsrScore.Count(16, 100), AsrScore.Count(5, 100)))
        assertFalse(AsrScore.withinFloor(AsrScore.Count(17, 100), AsrScore.Count(5, 100)))
        assertTrue(AsrScore.onEdge(9.0, 8.0), "1 point over the bar")
        assertTrue(AsrScore.onEdge(14.0, 5.0), "1 point under the 15 % floor")
        assertFalse(AsrScore.onEdge(11.0, 8.0))
    }

    @Test
    fun theScriptGuardCountsLettersInTheLanguagesOwnScript() {
        assertEquals(6 to 6, AsrScore.script("สวัสดี 123", "th"))
        assertEquals(0 to 9, AsrScore.script("Kuch almon", "hi"), "Hindi written in Latin letters")
        assertEquals(5 to 5, AsrScore.script("今日はいい", "ja"))
        assertTrue(AsrScore.scriptPasses(19 to 20) && !AsrScore.scriptPasses(18 to 20))
        assertTrue(AsrScore.scriptPasses(0 to 0) && AsrScore.scriptPasses(null), "nothing written, or no script listed")
        assertEquals(null, AsrScore.script("abc", "xx"))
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
