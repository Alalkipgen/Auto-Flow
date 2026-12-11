package io.github.alalkipgen.autoflow.core.voice.nara

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/** The parts the parity set cannot reach (it has no Latin): names, the Latin hook, number forms. Expected = the reference's output. */
class NaraFrontendTest {
    @Test
    fun romanisedNamesBecomeTheirSoundsOnlyNextToAnotherName() {
        fun names(t: String) = NaraText.names(t).joinToString("") { it.first }
        assertEquals("ko\u2192 \u0294a\u028A\u0274\u2192 w\u026A\u0274\u2192 နဲ့ တွေ့တယ်။", names("Ko Aung Win နဲ့ တွေ့တယ်။"))
        assertEquals("Win က လာတယ်။", names("Win က လာတယ်။")) // ambiguous alone
        assertEquals("\u0294u\u2197 ti\u0274\u2192 ပါ။", names("U Tin ပါ။"))
        assertEquals("Hello Ma", names("Hello Ma"))
        assertEquals("ဒေါ်k\u02B0i\u0274\u2192", names("ဒေါ်Khin")) // a vowel sign is not a word character
        assertEquals(listOf(true, false, true, false), NaraText.names("U Tin ပါ။").map { it.second })
    }

    @Test
    fun latinRunsGoThroughTheHookAndNamesDoNot() {
        val asked = mutableListOf<String>()
        val frontend = NaraFrontend { asked += it; "h\u025Bl\u02C8o\u028A" }
        assertEquals("h \u025B l \u02C8 o \u028A pa\u2192", frontend.phonemes("Hello ပါ"))
        assertEquals(listOf("Hello"), asked)
        val names = NaraFrontend { fail("names are not Latin words: $it") }
        assertEquals("ko \u0294 a \u028A \u0274 , ko\u2192", names.phonemes("Ko Aung ကို"))
        assertEquals("pa\u2192", NaraFrontend().phonemes("Zzz ပါ")) // no sounds for a Latin word: it is left out
    }

    @Test
    fun numbersAreReadAsTheReferenceReadsThem() {
        assertEquals(
            "နှစ်ထောင့်နှစ်ဆယ့်ငါး ခုနှစ်မှာ သုံးသိန်းငါးသောင်း ကျပ်၊ ဆယ် ရာခိုင်နှုန်း နဲ့ ငါးထောင် ကျပ် သုည ဒသမ ခုနစ် ငါး သုည တစ် နှစ်",
            NaraNumbers.verbalize("၂၀၂၅ ခုနှစ်မှာ ၃၅၀,၀၀၀ ကျပ်၊ ၁၀% နဲ့ 5k Ks 0.75 ဝ၁၂"),
        )
        assertEquals("တစ်သိန်းတစ်သိန်း", NaraNumbers.numberWords(10_000_100_000L)) // lakhs of lakhs
    }

    @Test
    fun longTextIsCutIntoPassagesOfAtMost200Characters() {
        val sentence = "မြန်မာ".repeat(10) + " " + "စာ".repeat(30) + "။"
        val passages = NaraFrontend().passages((sentence + " ").repeat(6))
        assertTrue(passages.size > 1)
        assertTrue(passages.all { it.length <= 200 }, passages.map { it.length }.toString())
        assertEquals(sentence.repeat(6).replace(" ", ""), passages.joinToString("").replace(" ", ""))
    }
}
