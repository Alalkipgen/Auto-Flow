package io.github.alalkipgen.autoflow.core.quality

import io.github.alalkipgen.autoflow.core.config.ToolsConfig
import io.github.alalkipgen.autoflow.core.quality.ReadBackOp.Kind
import io.github.alalkipgen.autoflow.core.recap.Lexicon
import io.github.alalkipgen.autoflow.core.recap.LexiconEntry
import kotlin.test.Test
import kotlin.test.assertEquals

/** What read-back heard against the text, after the same normalisation on both sides. */
class ReadBackCompareTest {
    private val compare = ReadBackCompare()

    @Test
    fun spacesPunctuationAndZeroWidthDoNotCount() {
        val r = compare.compare("ကျွန်တော် သွားမယ်။", "ကျွန်\u200Bတော်၊ သွား  မယ်")
        assertEquals(0.0, r.cer)
        assertEquals(ReadBackFinding.SAME, r.finding)
        assertEquals(listOf("ကျွန်", "တော်", "သွား", "မယ်"), r.ops.map { it.intended })
    }

    @Test
    fun myanmarNfcComposesUuAndOrdersTheMarks() {
        assertEquals("\u1026", ReadBackCompare.nfc("\u1025\u102E"))
        assertEquals("\u1000\u1037\u103A", ReadBackCompare.nfc("\u1000\u103A\u1037"), "dot below before asat")
        assertEquals("Café", ReadBackCompare.nfc("Café"), "other text unchanged")
        assertEquals(ReadBackFinding.SAME, compare.compare("\u1026\u1038", "\u1025\u102E\u1038").finding)
    }

    @Test
    fun numbersAreComparedAsWordsInEitherScript() {
        assertEquals(0.0, compare.compare("၅၀၀ ကျပ်", "ငါးရာကျပ်").cer, "Myanmar digits with a unit")
        assertEquals(0.0, compare.compare("ငါးရာ", "500").cer, "ASCII digits")
        assertEquals(0.0, compare.compare("ဖုန်း 09 123 4567", "ဖုန်း ၀၉ ၁၂၃ ၄၅၆၇").cer, "the same number rules on both sides")
    }

    @Test
    fun theLexiconIsAppliedToTheIntendedTextOnly() {
        val lexicon = Lexicon(listOf(LexiconEntry("AI", "အေအိုင်")))
        assertEquals(ReadBackFinding.SAME, compare.compare("AI ကောင်းတယ်", "အေအိုင် ကောင်းတယ်", lexicon).finding)
        assertEquals(ReadBackFinding.BAD, compare.compare("AI ကောင်းတယ်", "အေအိုင် ကောင်းတယ်").finding, "without it the letters differ")
    }

    @Test
    fun theDiffNamesMissingExtraAndChangedSyllables() {
        val changed = compare.compare("ကျွန်တော် သွားမယ်", "ကျွန်တော် သွားဘူး")
        assertEquals(0.25, changed.cer)
        assertEquals(ReadBackFinding.DIFF, changed.finding, "0.25 is not above the BAD line")
        assertEquals(ReadBackOp(Kind.CHANGED, "မယ်", "ဘူး"), changed.ops.last())

        val missing = compare.compare("ကျွန်တော် သွားမယ်", "ကျွန်တော်မယ်")
        assertEquals(listOf(Kind.SAME, Kind.SAME, Kind.MISSING, Kind.SAME), missing.ops.map { it.kind })
        assertEquals("သွား", missing.ops[2].intended)

        val extra = compare.compare("သွားမယ်", "အခု သွားမယ်")
        assertEquals(listOf(Kind.EXTRA, Kind.EXTRA, Kind.SAME, Kind.SAME), extra.ops.map { it.kind })
        assertEquals(1.0, extra.cer)
        assertEquals(100, extra.percent)
    }

    @Test
    fun stackedAndKilledConsonantsStayInTheirSyllable() {
        assertEquals(listOf("မင်္ဂ", "လာ", "ပါ"), compare.units(compare.normalize("မင်္ဂလာပါ")))
        assertEquals(listOf("ပေါ်", "ကန်", "a", "i"), compare.units(compare.normalize("ပေါ် ကန် AI")))
    }

    @Test
    fun thresholdsAreStrictAndConfigurable() {
        val ten = "ကခဂဃငစဆဇဈည"
        assertEquals(ReadBackFinding.SAME, compare.compare(ten, "ကခဂဃငစဆဇဈဉ").finding, "exactly 10 % is not above 10 %")
        val strict = ReadBackCompare(ToolsConfig.ReadBack(diffCer = 0.05, badCer = 0.09))
        assertEquals(ReadBackFinding.BAD, strict.compare(ten, "ကခဂဃငစဆဇဈဉ").finding)
        assertEquals(0.0, compare.compare("", "").cer)
        assertEquals(ReadBackFinding.BAD, compare.compare("။", "ဟုတ်").finding, "nothing to say, something heard")
    }
    @Test
    fun soundAlikeSyllablesCountAsTheSameWhenAsked() {
        val heard = ReadBackCompare(soundAlike = true)
        assertEquals(0.0, heard.compare("လက်မှတ်တစ်စောင်", "လက်မှတ်တစ်ဆောင်").cer, "စ and ဆ")
        assertEquals(0.0, heard.compare("အဘွားနဲ့အတူ", "အဖွားနဲ့အတူ").cer, "ဘ and ဖ")
        assertEquals(0.0, heard.compare("ကြင်နာ", "ကျင်နာ").cer, "ြ and ျ")
        assertEquals(0.0, heard.compare("ကမ်း ကပ်", "ကန်း ကတ်").cer, "-မ် and -န်, -ပ် and -တ်")
        assertEquals(ReadBackFinding.BAD, heard.compare("တန်", "နတ်").finding, "a syllable's first letter stays first")
        assertEquals(ReadBackFinding.BAD, heard.compare("ကျပ်", "ကျက်").finding, "-က် does not rhyme with -ပ်")
        assertEquals(ReadBackFinding.BAD, ReadBackCompare().compare("အဘွား", "အဖွား").finding, "the spelling counts by default")
        assertEquals(listOf("ဘွား"), heard.compare("အဘွား", "အဖွား").ops.mapNotNull { it.intended }.drop(1), "the steps keep the written syllables")
    }
}
