package io.github.alalkipgen.autoflow.core.quality

import io.github.alalkipgen.autoflow.core.config.ToolsConfig
import io.github.alalkipgen.autoflow.core.quality.ReadBackPick.Why
import io.github.alalkipgen.autoflow.core.recap.Lexicon
import io.github.alalkipgen.autoflow.core.recap.LexiconEntry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ReadBackPickTest {
    private val config = ToolsConfig.ReadBack()
    private val lexicon = Lexicon(listOf(LexiconEntry("မီရာ", "မီ ရာ")))
    private fun why(text: String, gemini: Boolean = false) = ReadBackPick.why(text, text, gemini, lexicon, config)

    @Test fun geminiTakesAndRiskyLinesAreReadPlainOnesAreNot() {
        assertEquals(Why.GEMINI_VOICE, why("ဒါဆို သွားကြစို့။", gemini = true))
        assertEquals(Why.NUMBER, why("ငါးဖမ်းသမား ၃ ယောက်။"))
        assertEquals(Why.NUMBER, why("Room 7"))
        assertEquals(Why.NAME, why("John က ပြန်လာပြီ။"))
        assertEquals(Why.NAME, why("မီရာ၊ မုန်တိုင်းက ဝင်လာမယ်။"), "a Lexicon word")
        assertNull(why("ဒါဆို သွားကြစို့။"))
        val long = "မုန်တိုင်းဟာ ညမတိုင်ခင် ကျရောက်လာတော့မှာဖြစ်ပါတယ် ဒါပေမဲ့ သူကတော့ အမြဲတမ်းလိုပဲ မီးအိမ်ထွန်းဖို့ ပြင်ဆင်နေပါတယ်"
        assertEquals(Why.LONG, why(long), "≥ ${config.longSyllables} syllables")
        assertNull(ReadBackPick.why(long, long, false, lexicon, config.copy(longSyllables = 200)))
    }

    @Test fun fivePercentOfThePlainTakesTheSameOnesEachTime() {
        val takes = (1..60).map { "au-$it" }
        val risky = setOf("au-3", "au-10")
        val picked = ReadBackPick.pick(takes, { it }, { if (it in risky) Why.NUMBER else null }, 5)
        assertTrue(picked.containsAll(risky))
        assertEquals(2 + 3, picked.size, "58 plain takes × 5 % = 2.9 → 3")
        assertEquals(picked, ReadBackPick.pick(takes.reversed(), { it }, { if (it in risky) Why.NUMBER else null }, 5).sortedBy { takes.indexOf(it) },
            "the sample depends on the takes, not their order")
        assertEquals(1, ReadBackPick.pick(listOf("a", "b"), { it }, { null }, 5).size, "at least one")
        assertEquals(listOf("x"), ReadBackPick.pick(listOf("x"), { it }, { Why.LONG }, 5))
        assertEquals(emptyList(), ReadBackPick.pick(listOf("a", "b"), { it }, { null }, 0), "0 % = risky only")
    }
}
