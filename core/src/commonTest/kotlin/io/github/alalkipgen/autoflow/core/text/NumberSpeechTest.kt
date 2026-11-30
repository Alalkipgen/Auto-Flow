package io.github.alalkipgen.autoflow.core.text

import io.github.alalkipgen.autoflow.core.config.SpeechConfig
import io.github.alalkipgen.autoflow.core.readTestResource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Numbers as words (P11-5a, next-level §6.2): the converter, the SAFE / AMBIGUOUS / SKIP rules and the fixture file. */
class NumberSpeechTest {
    private val speech = NumberSpeech()

    private data class Row(val written: String, val spoken: String, val kind: NumberSpeech.Kind)

    private val rows = readTestResource("numbers/my-words.tsv").lines().filter { it.isNotBlank() && !it.startsWith("#") }.map {
        val (w, s, k) = it.split('\t')
        Row(w, s, NumberSpeech.Kind.valueOf(k))
    }

    @Test fun everyFixtureRowIsSpokenAndClassifiedAsWritten() {
        assertTrue(rows.size >= 40, "${rows.size} rows")
        for (row in rows) {
            assertEquals(row.spoken, speech.speak(row.written), row.written)
            assertEquals(row.kind, speech.analyze(row.written).first().kind, row.written)
        }
    }

    @Test fun integersUseCreakyPlacesOnlyWhenMoreDigitsFollow() {
        assertEquals("ဆယ်", MyNumberWords.integer(10))
        assertEquals("ဆယ့်တစ်", MyNumberWords.integer(11))
        assertEquals("နှစ်ဆယ်", MyNumberWords.integer(20))
        assertEquals("တစ်ရာ့တစ်ဆယ့်ငါး", MyNumberWords.integer(115), "only the numbers 10–19 drop the leading တစ်")
        assertEquals("တစ်ထောင့်တစ်", MyNumberWords.integer(1001))
        assertEquals("တစ်သောင်း", MyNumberWords.integer(10_000))
        assertEquals("တစ်သန်းတစ်", MyNumberWords.integer(1_000_001))
        assertNull(MyNumberWords.integer(10_000_000))
        assertNull(MyNumberWords.integer(-1))
        assertEquals("သုံးဒသမသုညငါး", MyNumberWords.decimal(3, "05"))
        assertEquals("သုံးဒသမငါး", MyNumberWords.decimal(3, "၅"), "Myanmar digits count as digits")
        assertNull(MyNumberWords.decimal(3, ""))
    }

    @Test fun numbersInsideSentencesAreFoundAndPunctuationStaysOutside() {
        assertEquals("ဒီနှစ် နှစ်ထောင့်နှစ်ဆယ့်ခြောက် မှာ ဆယ်ရာခိုင်နှုန်း တက်တယ်။", speech.speak("ဒီနှစ် 2026 မှာ 10% တက်တယ်။"))
        assertEquals("ကား ငါးစီး၊ လူ ဆယ်ယောက်။", speech.speak("ကား 5 စီး၊ လူ 10 ယောက်။"))
        assertEquals("တစ်ရာ, နှစ်ရာ.", speech.speak("100, 200."), "a trailing comma or full stop is not a decimal")
        assertEquals("(ဆယ့်ငါး)", speech.speak("(15)"))
        assertEquals("နှစ်ထောင့်နှစ်ဆယ့်ငါးခုနှစ်", speech.speak("၂၀၂၅ခုနှစ်"), "a number touching Myanmar letters")
        assertEquals("ငါး မှာ", speech.speak("5 မှာ"), "not a unit: the space stays")
        assertEquals("ဘာမှ မရှိ", speech.speak("ဘာမှ မရှိ"))
        assertEquals("", speech.speak(""))
    }

    @Test fun ambiguousNumbersStayAsWrittenWithASuggestionWhenOneIsClear() {
        fun suggestion(text: String) = speech.analyze(text).single().also { assertEquals(NumberSpeech.Kind.AMBIGUOUS, it.kind, text) }.spoken
        assertEquals("ဆယ်နာရီ သုံးဆယ်မိနစ်", suggestion("10:30"))
        assertEquals("နှစ်ပုံ တစ်ပုံ", suggestion("1/2"))
        assertEquals("ငါး ကနေ ဆယ်", suggestion("5-10"))
        assertNull(suggestion("2-1"), "a score or a range the other way round: no guess")
        assertEquals("နှစ်ထောင့်နှစ်ဆယ့်ခြောက်ခုနှစ် ဆယ့်တစ်လ သုံးဆယ်ရက်", suggestion("30/11/2026"))
        assertEquals(suggestion("30/11/2026"), suggestion("2026-11-30"))
        assertEquals(suggestion("30/11/2026"), suggestion("30.11.2026"), "a dotted date is a date, not a version")
        assertEquals("သုညသုညခုနစ်", suggestion("007"))
        assertNull(suggestion("12,345,678"))
        assertEquals("date", speech.analyze("12/25/2026").single().reason, "month first is also a valid date")
        assertEquals("format", speech.analyze("40/13/2026").single().reason, "no valid day and month: not a date, still ambiguous")
    }

    @Test fun skippedTokensAreNeverTouched() {
        for (t in listOf("v3.5.1", "A12", "X-2000", "#2026", "@user1", "ko1@example.com", "www.site1.com", "09-123456789", "0912345678"))
            assertEquals(t, speech.speak(t), t)
        assertEquals("version", speech.analyze("1.2.3").single().reason)
        assertEquals("phone", speech.analyze("0912345678").single().reason)
    }

    @Test fun unitsAndCurrencyComeFromTheConfig() {
        val custom = NumberSpeech(SpeechConfig.Numbers(units = listOf("ပုဒ်"), currency = mapOf("€" to "ယူရို"), percent = "ရာခိုင်နှုန်း"))
        assertEquals("ဆယ်ပုဒ်", custom.speak("10 ပုဒ်"))
        assertEquals("ငါးယူရို", custom.speak("€5"))
        assertEquals("\$ငါး", custom.speak("\$5"), "a symbol missing from the config is not read")
        assertEquals(NumberSpeech.Kind.SAFE, speech.analyze("2026 ခုနှစ်").single().kind, "a year before ခုနှစ် stays SAFE")
    }
}
