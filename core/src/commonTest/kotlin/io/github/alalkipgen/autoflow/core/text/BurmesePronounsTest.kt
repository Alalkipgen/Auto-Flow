package io.github.alalkipgen.autoflow.core.text

import io.github.alalkipgen.autoflow.core.config.PronounConfig
import io.github.alalkipgen.autoflow.core.model.CastGender
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** P12-4 (next-level §6.8): the pronoun table's words found on syllable boundaries, and the register each pair keeps. */
class BurmesePronounsTest {
    private val p = BurmesePronouns()
    private fun words(text: String) = p.find(text).map { it.word }

    @Test fun findsTheTablesWordsWithPersonRegisterAndGender() {
        val hits = p.find("ကျွန်တော် ခင်ဗျားကို ယုံတယ်")
        assertEquals(listOf("ကျွန်တော်", "ခင်ဗျား"), hits.map { it.word })
        assertEquals(listOf(PronounPerson.I, PronounPerson.YOU), hits.map { it.person })
        assertEquals(listOf(PronounRegister.POLITE, PronounRegister.POLITE), hits.map { it.register })
        assertEquals(listOf(CastGender.MALE, CastGender.MALE), hits.map { it.gender })
        val close = p.find("ငါ နင့်ကို ပြောမယ်")
        assertEquals(listOf("ငါ", "နင့်"), close.map { it.word })
        assertEquals(listOf(null, CastGender.FEMALE), close.map { it.gender }, "ငါ is in both rows")
        assertEquals(PronounRegister.CLOSE, close.first().register)
        // Possessive and other spellings count too.
        assertEquals(listOf("ငါ့", "ကျနော့်", "ကျမ", "ရှင့်"), words("ငါ့ အိမ် ကျနော့် အိမ် ကျမ ရှင့် အိမ်"))
        assertEquals("ကျွန်တော်", "ကျွန်တော်".let { t -> p.find(t).single().let { t.substring(it.start, it.end) } })
    }

    @Test fun neverInsideAnotherSyllableOrALookAlikeWord() {
        assertEquals(emptyList(), words("ငါး ကောင် ဝယ်တယ်"), "ငါး fish is not ငါ")
        assertEquals(emptyList(), words("ဒီကိစ္စ ရှင်းတယ်"), "ရှင်း clear is not ရှင်")
        assertEquals(emptyList(), words("ရုပ်ရှင် ကြည့်မယ်"), "ရုပ်ရှင် film is listed in notPronouns")
        assertEquals(emptyList(), words("မင်းသား လာပြီ"))
        assertEquals(emptyList(), words("မြေကြီးပေါ် နင်းမိတယ်"), "နင်း step is not နင်")
        // Edge: an owner's list can drop the exception.
        assertEquals(listOf("ရှင်"), BurmesePronouns(PronounConfig(notPronouns = emptyList())).find("ရုပ်ရှင်").map { it.word })
    }

    @Test fun theTableWordForAGenderAndNoneForUnknown() {
        assertEquals("ကျွန်တော်", p.word(CastGender.MALE, PronounPerson.I, PronounRegister.POLITE))
        assertEquals("ရှင်", p.word(CastGender.FEMALE, PronounPerson.YOU, PronounRegister.POLITE))
        assertEquals("နင်", p.word(CastGender.FEMALE, PronounPerson.YOU, PronounRegister.CLOSE))
        assertNull(p.word(CastGender.UNKNOWN, PronounPerson.I, PronounRegister.CLOSE))
    }

    @Test fun aPairKeepsTheRegisterMostOfItsLinesUse() {
        val lines = listOf(
            PronounLine("1", "ကျွန်တော် သွားမယ်", "S1", "S2"),
            PronounLine("2", "ဟုတ်ကဲ့", "S2", "S1"),
            PronounLine("3", "ခင်ဗျား လာမလား", "S1", "S2"),
            PronounLine("4", "ငါ မသွားဘူး", "S1", "S2"),
            PronounLine("5", "ငါ သိတယ်", "S2", "S1"),
            PronounLine("6", "ကျွန်တော် တစ်ယောက်တည်း", "S1", null),
        )
        val r = p.registers(lines)
        assertEquals(PairRegister(PronounRegister.POLITE, 2, listOf("ကျွန်တော်", "ခင်ဗျား")), r[SpeakerPair("S1", "S2")])
        assertEquals(PronounRegister.CLOSE, r[SpeakerPair("S2", "S1")]!!.register, "each direction is its own pair")
        assertEquals(2, r.size, "a line without a listener is in no pair")
        // A tie goes to the first line with a pronoun.
        val tie = p.registers(listOf(PronounLine("1", "ငါ လာမယ်", "S1", "S2"), PronounLine("2", "ကျွန်တော် လာမယ်", "S1", "S2")))
        assertEquals(PronounRegister.CLOSE, tie.values.single().register)
        assertEquals(emptyMap(), p.registers(listOf(PronounLine("1", "ဟုတ်ကဲ့", "S1", "S2"))), "no pronoun, no register")
    }
}
