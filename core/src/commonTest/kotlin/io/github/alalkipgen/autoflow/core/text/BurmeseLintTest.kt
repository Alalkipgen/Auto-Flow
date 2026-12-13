package io.github.alalkipgen.autoflow.core.text

import io.github.alalkipgen.autoflow.core.config.LintConfig
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Burmese lint: every rule with a hit, a miss and an edge case. */
class BurmeseLintTest {
    private val lint = BurmeseLint()
    private fun line(display: String, speech: String = display, slot: Double? = null, id: String = "1") = LintLine(id, display, speech, slot)
    private fun rules(vararg lines: LintLine, options: LintOptions = LintOptions()) = lint.check(lines.toList(), options).map { it.rule }
    private fun only(rule: LintRule, vararg lines: LintLine, options: LintOptions = LintOptions()) = lint.check(lines.toList(), options).filter { it.rule == rule }

    @Test fun l1LatinLettersLeftInTheSpeechText() {
        val hit = only(LintRule.LATIN, line("သူက Facebook ကို သုံးတယ်။"))
        assertEquals(listOf("Facebook"), hit.map { it.params["p"] })
        assertEquals("Facebook", "သူက Facebook ကို သုံးတယ်။".substring(hit.single().start, hit.single().end))
        assertEquals(LintField.SPEECH, hit.single().field)
        assertEquals(emptyList(), only(LintRule.LATIN, line("သူက ဖေ့စ်ဘွတ်ခ် ကို သုံးတယ်။")))
        // Edge: the Lexicon already replaced the name in the speech text → no finding, the display may keep it.
        assertEquals(emptyList(), only(LintRule.LATIN, line("သူက Facebook ကို သုံးတယ်။", "သူက ဖေ့စ်ဘွတ်ခ် ကို သုံးတယ်။")))
        assertEquals(listOf("Dr.Who", "O'Neil"), only(LintRule.LATIN, line("Dr.Who နဲ့ O'Neil")).map { it.params["p"] })
    }

    @Test fun l2LettersFromAnotherScript() {
        val hit = only(LintRule.OTHER_SCRIPT, line("သူ့နာမည်က 李明 ပါ။"))
        assertEquals(listOf("李明"), hit.map { it.params["p"] })
        assertEquals(listOf("こんにちは", "서울", "สวัสดี", "Москва", "नमस्ते"),
            listOf("こんにちは", "서울", "สวัสดี", "Москва", "नमस्ते").flatMap { only(LintRule.OTHER_SCRIPT, line("ဒါ $it ပါ")).map { f -> f.params["p"] } })
        assertEquals(emptyList(), only(LintRule.OTHER_SCRIPT, line("Tom နဲ့ ကော်ဖီ Café ၂၀၂၅ 😀")), "Latin, accents, digits, emoji are not L2")
        // Edge: speech checked on its own only when it differs from the display.
        assertEquals(listOf(LintField.DISPLAY, LintField.SPEECH), only(LintRule.OTHER_SCRIPT, line("李 ပါ", "王 ပါ")).map { it.field })
        assertEquals(1, only(LintRule.OTHER_SCRIPT, line("李 ပါ")).size)
        assertTrue(lint.otherScriptProblem("ဒါ 東京 ပါ")!!.contains("東京"))
        assertNull(lint.otherScriptProblem("ဒါ တိုကျို ပါ"))
    }

    @Test fun l3LikelyZawgyiIsAWarningOnly() {
        val zawgyi = "\u1031\u1019\u102C\u1004\u1039\u1031\u1019\u102C\u1004\u1039" // vowel E typed first + visible killers
        val hit = only(LintRule.ZAWGYI, line(zawgyi))
        assertEquals(LintFix.NONE, hit.single().fix)
        assertEquals(emptyList(), only(LintRule.ZAWGYI, line("မောင်မောင် ရောက်လာတယ်။")))
        assertEquals(emptyList(), only(LintRule.ZAWGYI, line("")))
    }

    @Test fun l4TheSameEndingThreeLinesInARow() {
        val three = arrayOf(line("သူ ရောက်လာတယ်။", id = "1"), line("သူမ ပြုံးတယ်။", id = "2"), line("ကလေး ငိုတယ်။", id = "3"))
        val hit = only(LintRule.SAME_ENDING, *three)
        assertEquals(listOf("1", "2", "3"), hit.map { it.lineId })
        assertEquals("3", hit.first().params["n"])
        assertEquals("တယ်", three[0].display.substring(hit[0].start, hit[0].end))
        // Miss: two in a row, or the longest ending differs (ပါတယ် is not တယ်).
        assertEquals(emptyList(), only(LintRule.SAME_ENDING, three[0], three[1]))
        assertEquals(emptyList(), only(LintRule.SAME_ENDING, three[0], line("သူမ ပြုံးပါတယ်။", id = "2"), three[2]))
        // Edge: a line with no known ending breaks the run; the run length is in every line of it.
        assertEquals(emptyList(), only(LintRule.SAME_ENDING, three[0], three[1], line("ဘာလဲ", id = "x"), three[2]))
        assertEquals(listOf("4", "4", "4", "4"), only(LintRule.SAME_ENDING, *three, line("ခွေး ဟောင်တယ်", id = "4")).map { it.params["n"] })
        assertEquals(emptyList(), only(LintRule.SAME_ENDING, *Array(3) { line("က\u1039တယ်", id = "$it") }), "a stacked consonant is not an ending")
    }

    @Test fun l5TalkAboutTheVideo() {
        val hit = only(LintRule.META_TALK, line("ဒီဗီဒီယိုမှာ သူ ပြေးတာကို မြင်ရပါတယ်။"))
        assertEquals(listOf("ဒီဗီဒီယိုမှာ", "မြင်ရပါတယ်"), hit.map { it.params["p"] })
        assertEquals(emptyList(), only(LintRule.META_TALK, line("သူ အမြန် ပြေးတယ်။")))
        // Edge: a phrase inside a longer syllable does not count.
        assertEquals(emptyList(), BurmeseLint(LintConfig(metaTalk = listOf("ပြထား"))).check(listOf(line("ပြထားး"))).filter { it.rule == LintRule.META_TALK })
    }

    @Test fun l6TooLongForItsSlot() {
        val text = "ဒီနေ့ မနက် သူ ဈေးကို သွားပြီး ငါး ဝယ်တယ်"
        val n = io.github.alalkipgen.autoflow.core.audio.AudioCheck.syllables(text)
        assertEquals(LintFix.AI, only(LintRule.TOO_LONG, line(text, slot = n / 4.5)).single().fix)
        assertEquals(emptyList(), only(LintRule.TOO_LONG, line(text, slot = n / 3.5)))
        assertEquals(emptyList(), only(LintRule.TOO_LONG, line(text)), "no slot, no check")
        assertEquals(emptyList(), only(LintRule.TOO_LONG, line(text, slot = 0.0)))
        assertEquals(1, BurmeseLint(LintConfig(maxSyllablesPerSecond = 3.0)).check(listOf(line(text, slot = n / 3.5))).count { it.rule == LintRule.TOO_LONG })
        // A Recap story's Voice pace replaces the config's rate for its lines, either way.
        assertEquals(1, only(LintRule.TOO_LONG, line(text, slot = n / 3.5), options = LintOptions(maxSyllablesPerSecond = 3.2)).size)
        assertEquals(0, BurmeseLint(LintConfig(maxSyllablesPerSecond = 3.0)).check(listOf(line(text, slot = n / 3.5)),
            LintOptions(maxSyllablesPerSecond = 4.0)).count { it.rule == LintRule.TOO_LONG })
    }

    @Test fun l7AmbiguousNumbersOnlyWhileNumbersAsWordsIsOn() {
        val on = LintOptions(numbersAsWords = true)
        val hit = only(LintRule.NUMBER, line("ပွဲက ၁၀:၃၀ မှာ စမယ်", "ပွဲက ၁၀:၃၀ မှာ စမယ်"), options = on)
        assertEquals(LintFix.DETERMINISTIC, hit.single().fix)
        assertEquals("ပွဲက ${hit.single().suggestion} မှာ စမယ်", hit.single().apply("ပွဲက ၁၀:၃၀ မှာ စမယ်"))
        assertEquals(hit.single().suggestion, hit.single().params["w"])
        assertEquals(emptyList(), only(LintRule.NUMBER, line("ပွဲက ၁၀:၃၀ မှာ စမယ်")), "off: no L7")
        assertEquals(emptyList(), only(LintRule.NUMBER, line("လူ ၅၀၀ ရှိတယ်"), options = on), "SAFE numbers are spoken already")
        // Edge: a range that falls has no suggestion → warn only.
        assertEquals(LintFix.NONE, only(LintRule.NUMBER, line("ရလဒ် ၂-၁"), options = on).single().fix)
    }

    @Test fun l8EmptyOrTheSameAsTheLineBefore() {
        assertEquals(listOf("lint_empty"), only(LintRule.REPEAT, line("  ")).map { it.messageKey })
        assertEquals(listOf("2"), only(LintRule.REPEAT, line("သူ လာတယ်", id = "1"), line("သူ  လာတယ်", id = "2")).map { it.lineId })
        assertEquals(emptyList(), only(LintRule.REPEAT, line("သူ လာတယ်", id = "1"), line("သူ သွားတယ်", id = "2")))
        // Edge: only the line right before counts.
        assertEquals(emptyList(), only(LintRule.REPEAT, line("က", id = "1"), line("ခ", id = "2"), line("က", id = "3")))
    }

    @Test fun l9QuotesOnlyForReportedSpeech() {
        val text = "သူက “ငါ လာမယ်” လို့ ပြောတယ်။"
        val hit = only(LintRule.QUOTE, line(text), options = LintOptions(reportedSpeech = true))
        assertEquals("“ငါ လာမယ်”", text.substring(hit.single().start, hit.single().end))
        assertEquals(emptyList(), only(LintRule.QUOTE, line(text)))
        assertEquals(emptyList(), only(LintRule.QUOTE, line("သူက လာမယ်လို့ ပြောတယ်။"), options = LintOptions(reportedSpeech = true)))
    }

    @Test fun l10FormattingIsStrippedByPreviewAndApply() {
        val hit = only(LintRule.FORMATTING, line("**သူ** ရောက်လာတယ် #ဇာတ်ကား"))
        assertEquals("သူ ရောက်လာတယ် ဇာတ်ကား", hit.single().suggestion)
        assertEquals("သူ ရောက်လာတယ် ဇာတ်ကား", hit.single().apply("**သူ** ရောက်လာတယ် #ဇာတ်ကား"))
        assertEquals(emptyList(), only(LintRule.FORMATTING, line("သူ ရောက်လာတယ်")))
        // Edge: speech with its own symbols gets its own finding; the same text is reported once.
        assertEquals(listOf(LintField.DISPLAY, LintField.SPEECH), only(LintRule.FORMATTING, line("[a]", "_b_")).map { it.field })
        assertEquals(1, only(LintRule.FORMATTING, line("_b_")).size)
    }

    @Test fun findingsComeInLineThenRuleOrderAndACleanScriptHasNone() {
        val f = rules(line("ABC 李 **x**", id = "1"), line("", id = "2"))
        assertEquals(listOf(LintRule.LATIN, LintRule.LATIN, LintRule.OTHER_SCRIPT, LintRule.FORMATTING, LintRule.REPEAT), f)
        assertEquals(emptyList(), rules(line("မောင်မောင်က ဈေးကို သွားတယ်။", id = "1"), line("ပြီးတော့ ငါး ဝယ်ခဲ့ပါတယ်။", id = "2")))
    }

    // L11 on the speech text of dub lines with speakers.
    private fun said(id: String, text: String, speaker: String?, listener: String?, gender: io.github.alalkipgen.autoflow.core.model.CastGender =
        io.github.alalkipgen.autoflow.core.model.CastGender.UNKNOWN) = LintLine(id, text, speaker = speaker, listener = listener, gender = gender)

    @Test fun l11APairLeavingItsRegisterIsFlagged() {
        val lines = arrayOf(
            said("1", "ကျွန်တော် သွားမယ်", "S1", "S2"),
            said("2", "ဟုတ်ကဲ့", "S2", "S1"),
            said("3", "ခင်ဗျား လာမလား", "S1", "S2"),
            said("4", "ငါ မသွားဘူး", "S1", "S2"),
        )
        val hit = only(LintRule.PRONOUN, *lines)
        assertEquals(listOf("4"), hit.map { it.lineId })
        assertEquals("lint_pronoun_pair", hit.single().messageKey)
        assertEquals(mapOf("p" to "ငါ", "w" to "ကျွန်တော်", "n" to "2", "g" to "UNKNOWN"), hit.single().params, "the pair's own word for I")
        assertEquals(LintField.SPEECH, hit.single().field)
        assertEquals(LintFix.AI, hit.single().fix)
        assertEquals("ငါ", "ငါ မသွားဘူး".substring(hit.single().start, hit.single().end))
        // Miss: the same words without speakers, or a line said to someone else, are not a pair switch.
        assertEquals(emptyList(), only(LintRule.PRONOUN, *lines.map { it.copy(speaker = null, listener = null) }.toTypedArray()))
        assertEquals(emptyList(), only(LintRule.PRONOUN, *lines.dropLast(1).toTypedArray(), said("4", "ငါ မသွားဘူး", "S1", "S3")))
        // Edge: ငါး (fish) is no pronoun.
        assertEquals(emptyList(), only(LintRule.PRONOUN, *lines.dropLast(1).toTypedArray(), said("4", "ငါး ဝယ်မယ်", "S1", "S2")))
    }

    @Test fun l11AConfirmedMansLineWithAWomansIWarns() {
        val man = io.github.alalkipgen.autoflow.core.model.CastGender.MALE
        val hit = only(LintRule.PRONOUN, said("1", "ကျွန်မ မသိဘူး", "S1", null, man))
        assertEquals("lint_pronoun_gender", hit.single().messageKey)
        assertEquals(LintSeverity.WARN, hit.single().severity)
        assertEquals(mapOf("p" to "ကျွန်မ", "w" to "ကျွန်တော်", "g" to "MALE"), hit.single().params)
        assertEquals(emptyList(), only(LintRule.PRONOUN, said("1", "ကျွန်တော် မသိဘူး", "S1", null, man)))
        assertEquals(emptyList(), only(LintRule.PRONOUN, said("1", "ကျွန်မ မသိဘူး", "S1", null)), "gender not confirmed")
        // Edge: words both genders use (ငါ, ကျွန်ုပ်) and "you" are never a gender finding.
        assertEquals(emptyList(), only(LintRule.PRONOUN, said("1", "ငါ ရှင့်ကို ကျွန်ုပ် မသိဘူး", "S1", null, man)))
    }
}
