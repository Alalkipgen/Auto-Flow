package io.github.alalkipgen.autoflow.ui.subtitles

import io.github.alalkipgen.autoflow.core.config.ToolsConfig
import io.github.alalkipgen.autoflow.core.model.ChatExport
import io.github.alalkipgen.autoflow.core.model.CoreJson
import io.github.alalkipgen.autoflow.core.model.SubtitlesTool
import io.github.alalkipgen.autoflow.core.subtitles.ChatTranslate
import io.github.alalkipgen.autoflow.core.subtitles.myHash
import io.github.alalkipgen.autoflow.platform.FileShare
import io.github.alalkipgen.autoflow.platform.PlatformResult
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ChatTranslateModelTest {
    private class Share : FileShare {
        val shared = mutableListOf<String>()
        override fun open(path: String, mime: String): PlatformResult<Unit> = PlatformResult.Ok(Unit)
        override fun share(path: String, mime: String, title: String): PlatformResult<Unit> { shared += path; return PlatformResult.Ok(Unit) }
    }

    private val f = SubtitlesFixture(listOf(SubtitlesFixture.Line(1_000, 2_500, "Where are you going?"),
        SubtitlesFixture.Line(3_000, 4_000, "Home."), SubtitlesFixture.Line(5_000, 6_000, "Fine.", my = "ကောင်းပြီ။")), 10_000)
    private val share = Share()
    private val copied = mutableListOf<String>()
    private val chat = ChatTranslateModel(f.session, f.fs, share, null, CoroutineScope(Dispatchers.Unconfined),
        clipboard = { copied += it; PlatformResult.Ok(Unit) })

    init { // the third line's Burmese came from Translate: it is not sent again
        val v = SubtitleVersions(f.session, f.fs, kotlin.time.Clock.System)
        val doc = v.read(f.dir, project().subtitles!!.current!!)!!
        v.save(f.dir, doc.copy(cues = doc.cues.map { if (it.id == "c3") it.copy(myFrom = myHash(it.text)) else it }))
    }

    private fun project() = f.session.projectAt(f.dir)!!
    private fun saved() = f.fs.read("${f.dir}/project.json").decodeToString()
    private fun artifacts() = f.fs.list("${f.dir}/artifacts").flatMap { k -> f.fs.list("${f.dir}/artifacts/$k").map { "$k/$it" } }

    private fun answer(vararg lines: String) = buildString {
        append("Here is the translation:\n```srt\n")
        listOf("00:01,000 → 00:02,500", "00:03,000 → 00:04,000").forEachIndexed { i, t -> append("${i + 1}\n$t\n${lines[i]}\n\n") }
        append("```\nHope this helps!")
    }

    @Test
    fun exportWritesTheLinesLeftAndWaitsInTheProject() {
        chat.export(replaceEdited = false)
        val wait = assertNotNull(project().subtitles?.chat)
        assertEquals(ChatExport(project().subtitles!!.current!!), wait)
        val path = share.shared.single()
        assertTrue(path.startsWith("${f.dir}/exports/") && path.endsWith("-chat.srt"), path)
        val text = f.fs.read(path).decodeToString()
        assertTrue("Where are you going?" in text && "Home." in text && "Fine." !in text, text)
        assertEquals(2, ChatTranslate.parse(text).size)
    }

    @Test
    fun theExportedFileImportedUnchangedIsRefusedAndNothingChanges() {
        chat.export(replaceEdited = false)
        val before = saved() to artifacts()
        chat.check(f.dir, f.fs.read(share.shared.single()).decodeToString())
        val n = assertNotNull(chat.state.value.notice)
        assertEquals(UiText.CHAT_REFUSED, n.key)
        assertEquals("Not imported, nothing changed: line 1 is not Burmese.", n.text(io.github.alalkipgen.autoflow.ui.i18n.UiLanguage.ENGLISH))
        assertNull(chat.state.value.confirm)
        assertEquals(before, saved() to artifacts())
    }

    @Test
    fun aMissingCueIsRefusedNamingIt() {
        chat.export(replaceEdited = false)
        val before = saved() to artifacts()
        chat.check(f.dir, "1\n00:00:01,000 --> 00:00:02,500\nဘယ်သွားမလို့လဲ။\n")
        val n = assertNotNull(chat.state.value.notice)
        assertEquals("Not imported, nothing changed: the file sent had 2 lines and the answer has 1; line 2 is the first that does not match.",
            n.text(io.github.alalkipgen.autoflow.ui.i18n.UiLanguage.ENGLISH))
        assertEquals(before, saved() to artifacts())
    }

    @Test
    fun goodLinesFillANewVersionAfterTheConfirm() {
        chat.export(replaceEdited = false)
        val base = project().subtitles!!.current!!
        chat.check(f.dir, answer("ဘယ်သွားမလို့လဲ။", ""))
        val c = assertNotNull(chat.state.value.confirm)
        assertEquals(1, c.good.size)
        assertEquals(listOf(ChatTranslate.Issue(2, ChatTranslate.Problem.EMPTY)), c.bad)
        assertNotNull(project().subtitles?.chat) // nothing saved before Fill
        chat.fill()
        val tool = project().subtitles!!
        assertNull(tool.chat)
        assertTrue(tool.current != base)
        val doc = SubtitleVersions(f.session, f.fs, kotlin.time.Clock.System).read(f.dir, tool.current!!)!!
        assertEquals(listOf("ဘယ်သွားမလို့လဲ။", null, "ကောင်းပြီ။"), doc.cues.map { it.textMy })
        assertEquals(listOf("c1", "c2", "c3"), doc.cues.map { it.id })
        assertEquals(listOf(1_000L, 3_000L, 5_000L), doc.cues.map { it.startMs })
        assertEquals(UiText.SUB_TRANSLATE_DONE, chat.state.value.notice?.key)
        assertTrue(chat.state.value.ok)
    }

    @Test
    fun cancelStopsWaitingAndBackKeepsIt() {
        chat.export(replaceEdited = false)
        chat.check(f.dir, answer("ဘယ်သွားမလို့လဲ။", "အိမ်။"))
        chat.back()
        assertNotNull(project().subtitles?.chat)
        chat.cancel()
        assertNull(project().subtitles?.chat)
        assertEquals(UiText.SUB_TRANSLATE_CANCELLED, chat.state.value.notice?.key)
    }

    @Test
    fun noWaitIsNotWrittenAndTheConfirmOpensWithoutATextService() {
        assertFalse("chat" in CoreJson.encodeToString(SubtitlesTool.serializer(), SubtitlesTool()))
        val job = SubtitleTranslateJob(f.session, f.fs, null, ToolsConfig())
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val translate = SubtitleTranslateModel(f.session, job, null, ToolsConfig(), scope, chat = true)
        translate.ask()
        val c = assertNotNull(translate.state.value.confirm)
        assertEquals(2, c.lines)
        assertFalse(c.service)
        assertNull(translate.start()) // Start stays off: only the chat app can translate here
        assertNotNull(translate.state.value.confirm)
        val plain = SubtitleTranslateModel(f.session, job, null, ToolsConfig(), scope)
        plain.ask()
        assertEquals(UiText.GEMINI_UNAVAILABLE, plain.state.value.notice?.key)
    }

    @Test
    fun copyInstructionsCarriesTheCardsStyleAndNamesAndTheLinesOnAsk() {
        chat.export(replaceEdited = false, style = "formal", names = listOf(io.github.alalkipgen.autoflow.core.subtitles.TranslateName(" Tom ", "တွမ်"),
            io.github.alalkipgen.autoflow.core.subtitles.TranslateName("", "")))
        assertEquals(listOf(io.github.alalkipgen.autoflow.core.subtitles.TranslateName("Tom", "တွမ်")), project().subtitles?.chat?.names)
        chat.copyInstructions(withLines = false)
        chat.copyInstructions(withLines = true)
        val (brief, all) = copied
        assertTrue("Formal Burmese" in brief && "- Tom = တွမ်" in brief && "Where are you going?" !in brief, brief)
        assertTrue(all.startsWith(brief) && "00:00:01,000 --> 00:00:02,500\nWhere are you going?" in all, all)
        assertEquals(UiText.CHAT_COPIED, chat.state.value.notice?.key)
    }

    @Test
    fun theLinesLeftGoOutAgainAfterFill() {
        chat.export(replaceEdited = false)
        chat.check(f.dir, answer("ဘယ်သွားမလို့လဲ။", "Home."))
        chat.fill()
        assertEquals(1, chat.state.value.left)
        chat.exportLeft()
        assertEquals(1, ChatTranslate.parse(f.fs.read(share.shared.last()).decodeToString()).size)
        assertNotNull(project().subtitles?.chat)
    }

    @Test
    fun aLongFilmWaitsForOnePartAtATime() {
        val long = SubtitlesFixture((0 until 130).map { SubtitlesFixture.Line(it * 2_000L, it * 2_000L + 1_000, "Line $it") }, 300_000)
        val m = ChatTranslateModel(long.session, long.fs, share, null, CoroutineScope(Dispatchers.Unconfined))
        m.export(replaceEdited = false)
        val wait = assertNotNull(long.session.projectAt(long.dir)?.subtitles?.chat)
        assertEquals(200_000L, wait.toMs)
        assertEquals(100 to 130, m.counts(long.dir, wait))
    }
}
