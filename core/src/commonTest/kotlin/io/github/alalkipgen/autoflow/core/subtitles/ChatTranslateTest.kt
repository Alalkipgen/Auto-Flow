package io.github.alalkipgen.autoflow.core.subtitles

import io.github.alalkipgen.autoflow.core.subtitles.ChatTranslate.Problem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ChatTranslateTest {
    private val doc = SubtitleDoc(source = "tx:x", nextId = 5, cues = listOf(
        SubtitleCue("c2", 2_500, 3_000, "World"),
        SubtitleCue("c1", 1_000, 2_000, "Hello"),
        SubtitleCue("c3", 4_000, 5_000, "Done", textMy = "ပြီးပြီ", myFrom = myHash("Done")),
        SubtitleCue("c4", 6_000, 7_000, "Mine", textMy = "ကိုယ့်ဟာ", myEdited = true),
    ))
    private val sent = ChatTranslate.lines(doc, replaceEdited = false)
    private val my1 = "မင်္ဂလာပါ"
    private val my2 = "ကမ္ဘာ"

    private fun answer(vararg cues: String) = ChatTranslate.parse(cues.joinToString("\n\n"))

    @Test
    fun theExportIsTranslatesLinesInTimeOrder() {
        assertEquals(listOf("c1", "c2"), sent.map { it.id }, "no Burmese yet; typed lines only with Also replace my edits")
        assertEquals(listOf("c1", "c2", "c4"), ChatTranslate.lines(doc, replaceEdited = true).map { it.id })
        assertEquals(listOf("c2"), ChatTranslate.lines(doc, false, fromMs = 2_000).map { it.id }, "a part by time")
        assertEquals("1\n00:00:01,000 --> 00:00:02,000\nHello\n\n2\n00:00:02,500 --> 00:00:03,000\nWorld\n\n", ChatTranslate.srt(sent))
    }

    @Test
    fun aChatAppsAnswerIsReadThroughItsHabits() {
        val text = "Here is the translation:\n\n```srt\n၁\n00:01,000 → 00:02,000\n$my1\n2\n00:00:02.500 --> 00:00:03,000\n$my2 ၂၀၂၄\n```\nHope this helps!"
        val cues = ChatTranslate.parse(text)
        assertEquals(listOf(ChatTranslate.Cue(1, 1_000, 2_000, my1), ChatTranslate.Cue(2, 2_500, 3_000, "$my2 ၂၀၂၄")), cues,
            "fence and talk dropped, Myanmar digits in number lines, no hours, an arrow and a dot; digits in the text stay")
        val ok = assertIs<ChatTranslate.Check.Ok>(ChatTranslate.check(sent, cues))
        assertEquals(listOf(TranslatedLine("c1", my1, myHash("Hello")), TranslatedLine("c2", "$my2 ၂၀၂၄", myHash("World"))), ok.good)
        val (applied, n) = SubtitleTranslate.apply(doc, ok.good)
        assertEquals(2, n)
        assertEquals(my1, applied.cues.first { it.id == "c1" }.textMy)
    }

    @Test
    fun aChangedFileIsRefusedWithTheCueNamed() {
        fun refused(vararg cues: String) = assertIs<ChatTranslate.Check.Refused>(ChatTranslate.check(sent, answer(*cues))).issue
        val one = "1\n00:00:01,000 --> 00:00:02,000\n$my1"
        assertEquals(Problem.COUNT, refused(one).problem, "stopped halfway")
        assertEquals(2, refused(one).cue)
        assertEquals(Problem.TIME, refused(one, "2\n00:00:02,600 --> 00:00:03,000\n$my2").problem)
        assertEquals(1, refused("1\n00:00:01,000 --> 00:00:03,000\n$my1 $my2").cue, "two cues merged")
        assertEquals(Problem.NUMBER, refused(one, "3\n00:00:02,500 --> 00:00:03,000\n$my2").problem, "renumbered")
        assertEquals(Problem.NO_CUES, refused("Sorry, I cannot help with that.").problem)
    }

    @Test
    fun badLinesStayAndTheExportedFileBackUnchangedFillsNothing() {
        val unchanged = assertIs<ChatTranslate.Check.Ok>(ChatTranslate.check(sent, ChatTranslate.parse(ChatTranslate.srt(sent))))
        assertEquals(emptyList(), unchanged.good)
        assertEquals(listOf(Problem.NOT_BURMESE, Problem.NOT_BURMESE), unchanged.bad.map { it.problem })
        val mixed = assertIs<ChatTranslate.Check.Ok>(ChatTranslate.check(sent, answer("1\n00:00:01,000 --> 00:00:02,000\n${my1}你好",
            "2\n00:00:02,500 --> 00:00:03,000\n\u1031\u1000 \u1031\u1001")))
        assertEquals(listOf(Problem.OTHER_SCRIPT, Problem.ZAWGYI), mixed.bad.map { it.problem })
        assertEquals(listOf(1, 2), mixed.bad.map { it.cue })
    }

    @Test
    fun theInstructionsCarryTheRulePack() {
        val plain = ChatTranslate.instructions(doc, sent, ChatTranslate.Brief(names = listOf(TranslateName("Tom", "တွမ်"))))
        assertTrue("Translate these 2 subtitle lines (.srt) into natural Burmese, to be read on screen." in plain, plain)
        assertTrue("- Only the same .srt: the same 2 cues" in plain && "- Tom = တွမ်" in plain && "Everyday spoken Burmese" in plain, plain)
        assertTrue("Characters" !in plain && "Who speaks" !in plain && "about as short as the original" in plain, plain)
        val cast = TranslateCast(listOf(CastFact("s1", "မောင်မောင်", io.github.alalkipgen.autoflow.core.model.CastGender.MALE, confirmed = true),
            CastFact("s2")), mapOf("c2" to CastLine("s1", "s2")),
            male = io.github.alalkipgen.autoflow.core.config.PronounWords(iPolite = listOf("ကျွန်တော်"), youPolite = listOf("ခင်ဗျား")))
        val dub = ChatTranslate.instructions(doc, sent, ChatTranslate.Brief("formal", memory = io.github.alalkipgen.autoflow.core.prompt.StoryFacts(
            confirmed = listOf("မောင်မောင် is Tom"), suggested = listOf("Tom may be a doctor")), cast = cast, syllablesPerSecond = 4.0))
        assertTrue("spoken over the picture as a dub" in dub && "Formal Burmese" in dub, dub)
        assertTrue("- မောင်မောင် is Tom" in dub && "- Tom may be a doctor" in dub, dub)
        assertTrue("s1 = မောင်မောင် (male, unknown); s2 (unknown, unknown, a guess)" in dub && "Lines (cue: speaker to listener): 2: s1 to s2" in dub, dub)
        assertTrue("A male speaker says I = ကျွန်တော် (polite) or - (close), you = ခင်ဗျား (polite)" in dub, dub)
        // The room runs to the next line's start: 1.0 → 2.5 s = 6 syllables; 2.5 → 4.0 s = 6, not 0.5 s = 2.
        assertTrue("(cue: syllables): 1: 6, 2: 6" in dub, dub)
    }

    @Test
    fun aLongFilmGoesOutInParts() {
        val many = (0 until 250).map { SubtitleCue("c$it", it * 2_000L, it * 2_000L + 1_000, "Line $it") }
        assertEquals(200_000L, ChatTranslate.partEnd(many))
        assertEquals(100, ChatTranslate.lines(SubtitleDoc(source = "tx:x", nextId = 250, cues = many), false, toMs = ChatTranslate.partEnd(many)).size)
        assertEquals(null, ChatTranslate.partEnd(many.take(100)))
    }
}
