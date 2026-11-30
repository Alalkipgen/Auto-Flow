package io.github.alalkipgen.autoflow.core.recap

import io.github.alalkipgen.autoflow.core.model.ArtifactId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Lexicon and spoken text (5B-7, studio-v2 §2); whole-word matching (P11-1, next-level §6.1). */
class LexiconTest {
    private val lexicon = Lexicon(
        listOf(
            LexiconEntry("NASA", "နာဆာ"),
            LexiconEntry("NASA HQ", "နာဆာ ဌာနချုပ်"),
            LexiconEntry("A", "AB"),
            LexiconEntry("", "ignored"),
        ),
    )

    @Test
    fun longestEntryWinsAndReplacedTextIsNotScannedAgain() {
        assertEquals("နာဆာ ဌာနချုပ် နဲ့ နာဆာ", lexicon.apply("NASA HQ နဲ့ NASA"))
        // Rewritten for P11-1: "AA" is one word now (no match inside it), so non-recursion is shown on two words.
        assertEquals("AB AB", lexicon.apply("A A"))
        assertEquals("AA", lexicon.apply("AA"))
        assertEquals("ဘာမှမပြောင်း", lexicon.apply("ဘာမှမပြောင်း"))
        assertEquals("", lexicon.apply(""))
    }

    @Test
    fun speakAsWinsOverTheCaptionText() {
        val block = RecapBlock("b_1", listOf(RecapClip(0, 1000)), textMy = "NASA က ပြောတယ်", speakMy = " NASA HQ က ပြောတယ် ")
        assertEquals("နာဆာ ဌာနချုပ် က ပြောတယ်", SpokenText.of(block, lexicon))
        assertEquals("NASA က ပြောတယ်", SpokenText.of(block.copy(speakMy = "  ")))
    }

    @Test
    fun hashMatchesV1SoMigratedTakesStayCurrent() {
        val block = RecapBlock("b_1", listOf(RecapClip(0, 1000)), textMy = "  ညမှာ ရထား ထွက်တယ်။ ")
        assertEquals(RecapRules.textHash(block.textMy), SpokenText.hash(block))
    }

    @Test
    fun lexiconOrSpeakAsChangeMakesTakesStale() {
        val block = RecapBlock("b_1", listOf(RecapClip(0, 1000)), textMy = "NASA က ပြောတယ်")
        val take = BlockTake("b_1", ArtifactId("au_0123456789ab"), TakeSource.TTS, durationMs = 1000, spokenHash = SpokenText.hash(block))
        assertFalse(SpokenText.isStale(take, block))
        assertTrue(SpokenText.isStale(take, block, lexicon))
        assertTrue(SpokenText.isStale(take, block.copy(speakMy = "နာဆာ က ပြောတယ်")))
    }

    private val ann = LexiconEntry("Ann", "အန်")

    @Test
    fun latinEntriesMatchWholeWordsOnly() {
        val lex = Lexicon(listOf(ann))
        assertEquals("Anna met အန်.", lex.apply("Anna met Ann."))
        assertEquals("အန်'s book", lex.apply("Ann's book"))
        assertEquals("အန်", lex.apply("Ann"))
        assertEquals("ဒါ အန်၊ ဟိုဟာ အန်။", lex.apply("ဒါ Ann၊ ဟိုဟာ Ann။"))
        assertEquals("Ann2 xAnn", lex.apply("Ann2 xAnn"), "a digit or letter on either side is the same word")
        assertEquals("အန်က ပြောတယ်", lex.apply("Annက ပြောတယ်"), "a Myanmar letter next to a Latin edge is a boundary")
    }

    @Test
    fun insideTrueKeepsTheOldAnywhereMatchForThatEntryOnly() {
        val lex = Lexicon(listOf(ann.copy(inside = true), LexiconEntry("Bo", "ဘို", inside = false)))
        assertEquals("အန်a met အန်. Bob ဘို", lex.apply("Anna met Ann. Bob Bo"))
        assertEquals("Anna", Lexicon(listOf(ann.copy(inside = false))).apply("Anna"))
        assertEquals("Anna", Lexicon(listOf(ann)).apply("Anna"), "null (saved before P11-1) matches like false")
    }

    @Test
    fun myanmarEntriesMatchOnSyllableBoundaries() {
        val lex = Lexicon(listOf(LexiconEntry("နေ", "nay"), LexiconEntry("င်", "X"), LexiconEntry("မင်း", "Min")))
        assertEquals("nayတယ်", lex.apply("နေတယ်"))
        assertEquals("နေ့", lex.apply("နေ့"), "the tone mark after it belongs to the same syllable")
        assertEquals("Minသား", lex.apply("မင်းသား"), "longest first; the killed final is never matched alone")
        assertEquals("Min၊ Min။", lex.apply("မင်း၊ မင်း။"))
        assertEquals("ကမ္ဘာ", Lexicon(listOf(LexiconEntry("ဘာ", "Y"))).apply("ကမ္ဘာ"), "a stacked consonant does not start a syllable")
        assertEquals("ဒီY", Lexicon(listOf(LexiconEntry("ဘာ", "Y"))).apply("ဒီဘာ"))
    }

    @Test
    fun mixedEntriesUseTheLatinRuleOnLatinEdgesAndTheSyllableRuleOnMyanmarEdges() {
        val lex = Lexicon(listOf(LexiconEntry("AI ပညာ", "အေအိုင် ပညာ"), LexiconEntry("COVID-19", "ကိုဗစ်")))
        assertEquals("အေအိုင် ပညာရှင်", lex.apply("AI ပညာရှင်"))
        assertEquals("XAI ပညာ", lex.apply("XAI ပညာ"))
        assertEquals("ကိုဗစ် ရောဂါ COVID-190", lex.apply("COVID-19 ရောဂါ COVID-190"))
    }

    @Test
    fun matchesChangedMarksOnlyUnreviewedEntriesWhoseMatchesDiffer() {
        val lex = Lexicon(listOf(ann, LexiconEntry("NASA", "နာဆာ"), LexiconEntry("Bob", "ဘော့", inside = false),
            LexiconEntry("Jo", "ဂျို", inside = true)))
        assertEquals(setOf(0), lex.matchesChanged(listOf("Anna met Ann.", "NASA က Bobby နဲ့ Joe")))
        assertEquals(emptySet(), lex.matchesChanged(listOf("Ann.", "NASA")), "same matches as before: no mark")
        assertEquals(emptySet(), lex.matchesChanged(emptyList()))
        val reviewed = Lexicon(lex.entries.toMutableList().also { it[0] = ann.copy(inside = false) })
        assertEquals(emptySet(), reviewed.matchesChanged(listOf("Anna met Ann.")), "Keep whole words removes the mark")
        val inside = Lexicon(lex.entries.toMutableList().also { it[0] = ann.copy(inside = true) })
        assertEquals(emptySet(), inside.matchesChanged(listOf("Anna met Ann.")), "Also inside words removes the mark")
    }

    @Test
    fun boundaryMatchingStalesOnlyTakesWhoseEffectiveTextChanged() {
        val anywhere = Lexicon(listOf(ann.copy(inside = true)))
        val whole = Lexicon(listOf(ann))
        val changed = RecapBlock("b_1", listOf(RecapClip(0, 1000)), textMy = "Anna က ပြောတယ်")
        val same = RecapBlock("b_2", listOf(RecapClip(0, 1000)), textMy = "Ann က ပြောတယ်")
        fun take(b: RecapBlock) = BlockTake(b.id, ArtifactId("au_0123456789ab"), TakeSource.TTS, durationMs = 1000,
            spokenHash = SpokenText.hash(b, anywhere))
        assertTrue(SpokenText.isStale(take(changed), changed, whole), "changed effective text → ⚠ Stale")
        assertFalse(SpokenText.isStale(take(same), same, whole), "unchanged effective text → the take is reused")
        assertFalse(LexiconEntry("a", "b").inside != null, "new field is optional with a null default")
    }
}
