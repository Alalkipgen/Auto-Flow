package io.github.alalkipgen.autoflow.core.text

import io.github.alalkipgen.autoflow.core.audio.WavWords
import io.github.alalkipgen.autoflow.core.recap.Lexicon
import io.github.alalkipgen.autoflow.core.recap.LexiconEntry
import kotlin.math.PI
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WordTimingTest {
    private fun units(text: String) = WordTiming.units(text).map { text.substring(it.first, it.last + 1) }

    @Test
    fun stackedConsonantsKinziAndMedialsStayWithTheirSyllable() {
        assertEquals(listOf("မင်္ဂ", "လာ", "ပါ"), units("မင်္ဂလာပါ။"), "kinzi and the stacked ဂ stay together")
        assertEquals(listOf("ဗုဒ္ဓ"), units("ဗုဒ္ဓ"), "virama")
        assertEquals(listOf("သတ္တ", "ဝါ"), units("သတ္တဝါ"), "stacked consonant")
        assertEquals(listOf("ကျွန်", "တော်"), units("ကျွန်တော်"), "medials and a killed final")
        assertEquals(listOf("Auto", "Flow", "၂၀၂၆", "你", "好"), units("Auto Flow ၂၀၂၆၊ 你好！"), "words, a number, one character each")
        val w = { s: String -> WordTiming.weight(s, s.indices) }
        assertTrue(w("မင်္ဂ") > 1.7, "a kinzi cluster is said as almost two syllables")
        assertTrue(w("ကျွန်") > w("ကာ"), "medials and a final take longer")
        assertTrue(w("ပါ့") < w("ပါး"), "the creaky dot is shorter than the high tone")
    }

    @Test
    fun syllablesSpreadOverTheLineByWeight() {
        val text = "မင်္ဂလာ ပါ"
        val spans = WordTiming.interpolate(text, 1_000, 2_000)
        assertEquals(3, spans.size)
        assertEquals(1_000L, spans.first().startMs)
        assertEquals(2_000L, spans.last().endMs)
        spans.zipWithNext { a, b -> assertEquals(a.endMs, b.startMs, "end to end") }
        assertTrue(spans[0].endMs - spans[0].startMs > spans[1].endMs - spans[1].startMs, "the kinzi cluster is longer")
        assertTrue(spans.all { it.tier == WordTier.SYLLABLES })
    }

    /** Edge's word boundaries for Thiha, as the live service sent them on 2026-12-10 (Offset / Duration in ms). */
    private val thiha = listOf(TimedWord(162, 462, "မင်္ဂလာပါ။"), TimedWord(712, 237, "ဒါက"), TimedWord(1112, 150, "Auto"),
        TimedWord(1262, 312, "Flow"), TimedWord(1575, 300, "အသံ"), TimedWord(1962, 462, "စမ်းသပ်မှု"), TimedWord(2425, 550, "ဖြစ်ပါတယ်၊"),
        TimedWord(2975, 950, "ကျေးဇူးတင်ပါတယ်။"))
    private val sentence = "မင်္ဂလာပါ။ ဒါက Auto Flow အသံ စမ်းသပ်မှု ဖြစ်ပါတယ်၊ ကျေးဇူးတင်ပါတယ်။"

    @Test
    fun edgeWordsTimeTheirSyllables() {
        val spans = WordTiming.fromWords(sentence, thiha, shiftMs = 50)
        assertEquals(WordTiming.units(sentence).size, spans.size, "every syllable gets a span")
        assertEquals(212L, spans.first().startMs)
        val auto = spans.single { sentence.substring(it.textFrom, it.textTo) == "Auto" }
        assertEquals(1_162L to 1_312L, auto.startMs to auto.endMs)
        val last = spans.filter { it.textFrom >= sentence.indexOf("ကျေး") }
        assertEquals(3_025L, last.first().startMs)
        assertEquals(3_975L, last.last().endMs)
        assertTrue(spans.all { it.tier == WordTier.EDGE })
        // The words travel inside the WAV and come back as they went in.
        val wav = byteArrayOf(*"RIFF".encodeToByteArray(), 36, 0, 0, 0, *"WAVEfmt ".encodeToByteArray(), 16, 0, 0, 0, 1, 0, 1, 0, -64, 93, 0, 0,
            -128, -69, 0, 0, 2, 0, 16, 0, *"data".encodeToByteArray(), 0, 0, 0, 0)
        val carried = WavWords.embed(wav, thiha)
        assertEquals(thiha, WavWords.read(carried))
        assertNull(WavWords.read(wav))
        assertTrue(carried.decodeToString(carried.size - 8, carried.size - 4) == "data", "the sound stays last")
    }

    @Test
    fun pausesAnchorThePhraseBreaks() {
        // 0.2 s lead, then a phrase, a 0.25 s pause, a phrase with a 0.12 s pause inside it.
        val rate = 16_000
        val loud = listOf(200L to 1_800L, 2_050L to 2_400L, 2_520L to 3_000L)
        val samples = FloatArray(rate * 3200 / 1000) { i ->
            val ms = i * 1000L / rate
            if (loud.any { ms in it.first until it.second }) 0.3f * sin(2 * PI * 220 * i / rate).toFloat() else 0f
        }
        val pauses = WordTiming.pauses(samples, rate, 200, 3_000)
        assertEquals(listOf(Pause(1_800, 2_050), Pause(2_400, 2_520)), pauses)
        val text = "တစ်ခု နှစ်ခု သုံးခု။ လေးခု ငါးခု"
        val spans = WordTiming.anchored(text, 200, 3_000, pauses)
        val second = spans.first { it.textFrom > text.indexOf('။') }
        assertEquals(2_050L, second.startMs, "the phrase after ။ starts where the pause ends")
        assertEquals(1_800L, spans.last { it.textTo <= text.indexOf('။') + 1 }.endMs)
        assertTrue(spans.all { it.tier == WordTier.PAUSES })
        // No break near a pause: the weights alone.
        assertEquals(WordTiming.interpolate("တစ်ခု နှစ်ခု", 0, 900).map { it.startMs }, WordTiming.anchored("တစ်ခု နှစ်ခု", 0, 900, emptyList()).map { it.startMs })
    }

    @Test
    fun spokenTimesMapBackOntoTheWrittenText() {
        val lexicon = Lexicon(listOf(LexiconEntry("AI", "အေအိုင်", inside = false)), numbers = NumberSpeech())
        val written = "AI က ၅၀၀ ကျပ် ယူတယ်"
        val map = lexicon.applyMapped(written)
        assertEquals(lexicon.apply(written), map.spoken)
        assertEquals(lexicon.apply("  $written "), lexicon.applyMapped("  $written ").spoken)
        val trimmed = lexicon.applyMapped("  $written ").trimmed()
        assertEquals(lexicon.apply("  $written ").trim(), trimmed.spoken)
        val times = WordTimes(trimmed.spoken, WordTiming.interpolate(trimmed.spoken, 0, 3_000))
        val spans = WordTiming.written(times, trimmed)
        val shown = spans.map { "  $written ".substring(it.textFrom, it.textTo) }
        assertEquals("AI", shown.first(), "the spoken အေအိုင် lights the written AI")
        assertEquals(listOf("AI", "က", "၅၀၀", "ကျပ်"), shown.take(4), "the number's words light its digits")
        assertEquals(listOf("ယူ", "တယ်"), shown.takeLast(2))
        spans.zipWithNext { a, b -> assertTrue(a.textTo <= b.textFrom && a.startMs <= b.startMs) }
        assertEquals(emptyList(), WordTiming.written(times.copy(text = "other"), trimmed), "times of another text are not used")
    }

    @Test
    fun transcriberTokensTimeTheLine() {
        val spans = WordTiming.fromTokens("你好，世界", listOf(TimedWord(1_000, 0, "你"), TimedWord(1_200, 0, "好"), TimedWord(1_400, 0, "，"),
            TimedWord(1_500, 0, "世"), TimedWord(1_700, 0, "界")), 2_000)
        assertEquals(listOf(1_000L, 1_200L, 1_500L, 1_700L), spans.map { it.startMs })
        assertEquals(2_000L, spans.last().endMs)
        assertTrue(spans.all { it.tier == WordTier.TOKENS })
        assertEquals(listOf("hello", "world"), WordTiming.fromTokens("hello world", listOf(TimedWord(0, 0, "\u2581hello"), TimedWord(400, 0, "\u2581world")), 900)
            .map { "hello world".substring(it.textFrom, it.textTo) })
    }
    @Test
    fun heardTokensTimeTheTextTheyPairWith() {
        val text = "ကျွန်တော် ရန်ကုန် သွားမယ်။"
        val tokens = listOf(TimedWord(1_000, 0, "\u2581ကျွန်တော်"), TimedWord(1_500, 0, "\u2581ရန်ကုန်"), TimedWord(2_100, 0, "\u2581သွား"), TimedWord(2_400, 0, "မှာ"))
        val spans = WordTiming.fromHeard(text, tokens, 900, 2_800)
        assertEquals(listOf("ကျွန်", "တော်", "ရန်", "ကုန်", "သွား", "မယ်"), spans.map { text.substring(it.textFrom, it.textTo) })
        // တော် starts 5 of the token's 9 letters in; the changed last syllable (မှာ heard for မယ်) still pairs.
        assertEquals(listOf(1_000L, 1_277L, 1_500L, 1_757L, 2_100L, 2_400L), spans.map { it.startMs })
        assertEquals(2_800L, spans.last().endMs)
        assertTrue(spans.all { it.tier == WordTier.TOKENS })
    }

    @Test
    fun anExtraOrAMissingHeardUnitDoesNotShiftTheRest() {
        val spans = WordTiming.fromHeard("a b c d", listOf(TimedWord(0, 0, "\u2581a"), TimedWord(100, 0, "\u2581x"), TimedWord(200, 0, "\u2581b"), TimedWord(600, 0, "\u2581d")), 0, 800)
        assertEquals(listOf(0L, 200L, 400L, 600L), spans.map { it.startMs }, "x is left out; c spreads between b and d")
        assertEquals(emptyList(), WordTiming.fromHeard("a b", emptyList(), 0, 500))
        assertEquals(emptyList(), WordTiming.fromHeard("", listOf(TimedWord(0, 0, "a")), 0, 500))
    }
}
