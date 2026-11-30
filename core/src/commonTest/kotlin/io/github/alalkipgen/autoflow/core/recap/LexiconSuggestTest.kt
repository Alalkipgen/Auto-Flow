package io.github.alalkipgen.autoflow.core.recap

import io.github.alalkipgen.autoflow.core.config.LexiconStarter
import kotlin.test.*

/** P11-7: suggested pronunciations — never spoken until confirmed; confirm / reject / edit round trip. */
class LexiconSuggestTest {
    private val fb = LexiconSuggest.entry("Facebook", " ဖေ့စ်ဘွတ် ")
    private val block = RecapBlock("b1", emptyList(), "Facebook မှာ တင်လိုက်တယ်")

    @Test fun unconfirmedEntriesNeverReachTts() {
        val lexicon = Lexicon(listOf(fb))
        assertEquals(LexiconEntry("Facebook", "ဖေ့စ်ဘွတ်", inside = false, suggested = true), fb)
        assertEquals("Facebook မှာ တင်လိုက်တယ်", lexicon.apply(block.textMy))
        assertEquals(SpokenText.hash(block), SpokenText.hash(block, lexicon), "a suggestion leaves the takes current")
        assertEquals(emptyList(), lexicon.confirmed)
        assertEquals(emptySet(), Lexicon(listOf(fb.copy(inside = null))).matchesChanged(listOf("Facebooks")))
        val confirmed = Lexicon(LexiconSuggest.confirm(lexicon.entries, 0)!!)
        assertEquals("ဖေ့စ်ဘွတ် မှာ တင်လိုက်တယ်", SpokenText.of(block, confirmed))
        assertNotEquals(SpokenText.hash(block), SpokenText.hash(block, confirmed), "confirming marks the old takes stale")
    }

    @Test fun confirmRejectEditRoundTrip() {
        val mine = LexiconEntry("Ann", "အန်", inside = false)
        val list = LexiconSuggest.merge(listOf(mine), listOf(fb, LexiconSuggest.entry("CEO", "စီအီးအို")))
        val edited = LexiconSuggest.edit(list, 1, " ဖေ့ဘွတ် ")!!
        assertEquals(LexiconEntry("Facebook", "ဖေ့ဘွတ်", inside = false, suggested = true), edited[1], "an edit stays suggested")
        assertEquals("Facebook", Lexicon(edited).apply("Facebook"))
        val confirmed = LexiconSuggest.confirm(edited, 1)!!
        assertEquals(LexiconEntry("Facebook", "ဖေ့ဘွတ်", inside = false), confirmed[1])
        assertEquals("ဖေ့ဘွတ်", Lexicon(confirmed).apply("Facebook"))
        val rejected = LexiconSuggest.reject(confirmed, 2)!!
        assertEquals(listOf(mine, confirmed[1]), rejected)
        assertEquals("CEO", Lexicon(rejected).apply("CEO"))
        assertNull(LexiconSuggest.reject(rejected, 5)); assertNull(LexiconSuggest.confirm(rejected, -1)); assertNull(LexiconSuggest.edit(rejected, 0, "  "))
    }

    @Test fun mergeNeverOverwritesAnEntry() {
        val mine = LexiconEntry("Facebook", "ဖေ့စ်ဘုတ်")
        assertEquals(listOf(mine), LexiconSuggest.merge(listOf(mine), listOf(fb, LexiconSuggest.entry("X", " "))))
        assertEquals(listOf(fb), LexiconSuggest.merge(emptyList(), listOf(fb, fb.copy(spoken = "ဖေ"))))
    }

    @Test fun wordsAreTheLatinHitsAfterTheLexiconThenTranscriptNames() {
        val lexicon = Lexicon(listOf(LexiconEntry("CEO", "စီအီးအို"), LexiconSuggest.entry("Viber", "ဗိုက်ဘာ")))
        val words = LexiconSuggest.words(
            speech = listOf("CEO က Facebook ပေါ်မှာ Viber နဲ့ ပြောတယ်", "Facebook ကို ပိတ်လိုက်တယ်"),
            transcript = listOf("Then Anna called NASA. The FBI came, and I'm sure Anna knew."), lexicon = lexicon)
        assertEquals(listOf("Facebook", "Anna", "NASA", "FBI"), words.map { it.word }, "confirmed CEO is spoken, Viber is already suggested")
        assertEquals("CEO က Facebook ပေါ်မှာ Viber နဲ့ ပြောတယ်".replace("CEO", "စီအီးအို"), words[0].context)
        assertEquals(listOf("A", "B"), LexiconSuggest.words(listOf("A B C"), emptyList(), Lexicon.EMPTY, max = 2).map { it.word })
        val long = "က".repeat(200) + " Zed " + "ခ".repeat(200)
        assertTrue(LexiconSuggest.words(listOf(long), emptyList(), Lexicon.EMPTY).single().let { "Zed" in it.context && it.context.length == LexiconSuggest.CONTEXT })
    }

    @Test fun theStarterListAnswersFirstInTheWordsOwnCase() {
        val starter = LexiconStarter(entries = listOf(LexiconEntry("Facebook", "ဖေ့စ်ဘွတ်"), LexiconEntry("OK", "အိုကေ")))
        val (found, left) = LexiconSuggest.fromStarter(listOf(LexiconWord("facebook", ""), LexiconWord("Anna", ""), LexiconWord("ok", "")), starter)
        assertEquals(listOf(LexiconSuggest.entry("facebook", "ဖေ့စ်ဘွတ်"), LexiconSuggest.entry("ok", "အိုကေ")), found)
        assertEquals(listOf("Anna"), left.map { it.word })
        assertEquals(LexiconStarter(), LexiconStarter.parse("{ broken"))
    }
}
