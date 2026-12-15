package io.github.alalkipgen.autoflow.core.subtitles

import io.github.alalkipgen.autoflow.core.subtitles.ChatTranslate.Problem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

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
}
