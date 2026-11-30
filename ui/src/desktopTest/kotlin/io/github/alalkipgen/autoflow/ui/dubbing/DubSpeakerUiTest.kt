package io.github.alalkipgen.autoflow.ui.dubbing

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import io.github.alalkipgen.autoflow.core.model.CastGender
import io.github.alalkipgen.autoflow.core.subtitles.SpeakerConfidence
import io.github.alalkipgen.autoflow.ui.BurmeseTestFont
import io.github.alalkipgen.autoflow.ui.components.LocalCompact
import io.github.alalkipgen.autoflow.ui.i18n.LocalUiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.My
import io.github.alalkipgen.autoflow.ui.i18n.UiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.components.LocalMediaThumbnails
import io.github.alalkipgen.autoflow.ui.media.MediaThumbnails
import io.github.alalkipgen.autoflow.ui.subtitles.SubtitleVersions
import io.github.alalkipgen.autoflow.ui.subtitles.SubtitlesFixture
import io.github.alalkipgen.autoflow.ui.textFitProblems
import io.github.alalkipgen.autoflow.ui.theme.LocalUiFontFamily
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * P12-3a: speaker pills on the Dub script — suggested / unsure / confirmed; a tap opens "Who says line #n?" with the frame
 * where the line starts, every speaker, New speaker and No speaker; "To check n" shows only the lines that need the user;
 * Speakers (n) opens the speakers dialog (rename, gender, confirm, merge). Every text fits at 360 / 412 / 840 / 1024 dp ×
 * font 1.0 / 1.3 / 2.0 × EN / MY; with the flag off (no model) the script shows no pill and no speaker row.
 */
@OptIn(ExperimentalTestApi::class)
class DubSpeakerUiTest {
    private inner class Harness(scope: CoroutineScope) {
        val f = SubtitlesFixture(DubSpeakerEditsTest.lines, 60_000, "Dub", scope, dub = true).also { DubSpeakerEditsTest.seed(it) }
        val script = DubScriptModel(f.session, f.fs)
        val model = DubSpeakersModel(f.session, null, null, scope, fs = f.fs, script = script)
        val thumbs = MediaThumbnails(f.fs, null, null)
        val open get() = f.session.open!!
        val doc get() = SubtitleVersions(f.session, f.fs, kotlin.time.Clock.System).read(open.dir, open.project.subtitles!!.current!!)!!
        fun cue(id: String) = doc.cues.single { it.id == id }.let { it.speaker to it.speakerConfidence }
    }

    private fun ComposeUiTest.state(tag: String) = onNodeWithTag(tag).fetchSemanticsNode().config[SemanticsProperties.StateDescription]
    private fun ComposeUiTest.text(tag: String) = onNodeWithTag(tag).fetchSemanticsNode().config[SemanticsProperties.Text].joinToString { it.text }
    /** A tap by its click action; [scroll] first brings a script line into view (dialog controls are tapped as they are). */
    private fun ComposeUiTest.tap(tag: String, scroll: Boolean = false) {
        if (scroll) onNodeWithTag(tag).performScrollTo()
        onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick); waitForIdle()
    }

    @Test fun pillsPickerAndSpeakersDialogWorkAndFitEveryLayout() {
        for (width in listOf(360, 412, 840, 1024)) for (font in listOf(1f, 1.3f, 2f)) for (language in UiLanguage.entries)
            runDesktopComposeUiTest(width = width, height = 1400) {
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
                try {
                    val h = Harness(scope)
                    setContent {
                        CompositionLocalProvider(LocalCompact provides (width < 600), LocalDensity provides Density(1f, font),
                            LocalUiLanguage provides language, LocalUiFontFamily provides BurmeseTestFont.family,
                            LocalDubSpeakers provides h.model, LocalMediaThumbnails provides h.thumbs) {
                            DubbingScreen(h.script, h.f.model, h.f.session, h.f.editor, onBack = {},
                                player = { _, _, m, _ -> androidx.compose.foundation.layout.Box(m) })
                        }
                    }
                    waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("dub-line-speaker-c1").fetchSemanticsNodes().isNotEmpty() }
                    val where = "${language.code} $width/$font"
                    val mine = listOf(UiText.SPEAKER, UiText.SPEAKER_UNSURE, UiText.SPEAKER_NEW, UiText.SPEAKER_NONE, UiText.SPEAKERS_HELP,
                        UiText.SPEAKER_MERGE, UiText.CAST_CONFIRM, UiText.CAST_SUGGESTED).map { it.text(language) } +
                        UiText.SPEAKER_SUGGESTED_PILL.text(language, "name" to "S1") + UiText.SPEAKER_WHO.text(language, "n" to 4) +
                        UiText.SPEAKERS_N.text(language, "n" to 2) + UiText.SPEAKER_FACTS.text(language, "n" to 2, "m" to 2)
                    fun fits() {
                        assertEquals(emptyList(), textFitProblems(width, font, minNodes = 3), where)
                        assertEquals(emptyList(), textFitProblems(width, font, strict = true, minNodes = 3)
                            .filter { p -> mine.any { it.take(10) in p.replace("\u200B", "") } }, where)
                    }
                    assertEquals("suggested", state("dub-line-speaker-c1"), where)
                    assertEquals(My.breakSyllables(UiText.SPEAKER_SUGGESTED_PILL.text(language, "name" to "S1")), text("dub-line-speaker-c1"), where)
                    onNodeWithTag("dub-rows").performScrollToKey("c4"); waitForIdle()
                    assertEquals("unsure", state("dub-line-speaker-c4"), where)
                    assertEquals(My.breakSyllables(UiText.SPEAKERS_N.text(language, "n" to 2)), text("dub-speakers-manage"), where)
                    onNodeWithTag("dub-speakers-only-check").assertExists()
                    fits()

                    // Who says line #4? — the frame, the speakers, New / No speaker; a choice is the user's.
                    tap("dub-line-speaker-c4", scroll = true)
                    onNodeWithTag("dub-speaker-pick").assertExists()
                    onNodeWithTag("dub-speaker-frame").assertExists()
                    onNodeWithTag("dub-speaker-pick-new").assertExists()
                    onNodeWithTag("dub-speaker-pick-none").assertExists()
                    onNodeWithTag("dub-speaker-pick-confirm").assertExists()
                    fits()
                    tap("dub-speaker-pick-S2")
                    onNodeWithTag("dub-speaker-pick").assertDoesNotExist()
                    assertEquals("S2" to SpeakerConfidence.CONFIRMED, h.cue("c4"), where)
                    waitUntil(timeoutMillis = 5_000) { runCatching { state("dub-line-speaker-c4") == "confirmed" }.getOrDefault(false) }

                    // To check: only the lines that still need the user.
                    tap("dub-speakers-only-check")
                    onNodeWithTag("dub-row-c4").assertDoesNotExist()
                    onNodeWithTag("dub-rows").performScrollToKey("c1"); waitForIdle()
                    onNodeWithTag("dub-row-c1").assertExists()
                    tap("dub-speakers-only-check")
                    onNodeWithTag("dub-rows").performScrollToKey("c4"); waitForIdle()
                    onNodeWithTag("dub-row-c4").assertExists()

                    // Speakers (2): rename S1, S2 is a man, merge S2 into S1.
                    tap("dub-speakers-manage")
                    onNodeWithTag("dub-speakers-dialog-manage").assertExists()
                    onNodeWithTag("dub-speaker-S1").assertExists()
                    fits()
                    onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag("dub-speaker-S1-name"))).performTextReplacement("ကိုအောင်"); waitForIdle()
                    tap("dub-speaker-S1-save")
                    assertEquals("ကိုအောင်", h.open.project.dubbing!!.speakers.first().nameMy, where)
                    tap("dub-speaker-S2-gender-male")
                    assertEquals(CastGender.MALE, h.open.project.dubbing!!.speakers.single { it.id == "S2" }.gender, where)
                    tap("dub-speaker-S1-confirm")
                    assertEquals("confirmed", state("dub-speaker-S1-state"), where)
                    tap("dub-speaker-S2-merge-S1")
                    assertEquals(listOf("S1"), h.open.project.dubbing!!.speakers.map { it.id }, where)
                    onNodeWithTag("dub-speaker-S2").assertDoesNotExist()
                    assertEquals(listOf("S1", "S1", "S1", "S1"), h.doc.cues.map { it.speaker }, where)
                    fits()
                    tap("dub-speakers-manage-close")
                    onNodeWithTag("dub-speakers-dialog-manage").assertDoesNotExist()
                    onNodeWithTag("dub-rows").performScrollToKey("c4"); waitForIdle()
                    assertEquals("ကိုအောင်", text("dub-line-speaker-c4").replace("\u200B", ""), where)
                } finally { scope.cancel() }
            }
    }

    @Test fun withTheFlagOffTheScriptHasNoSpeakers() {
        for (width in listOf(360, 1024)) runDesktopComposeUiTest(width = width, height = 1400) {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            try {
                val h = Harness(scope)
                setContent {
                    CompositionLocalProvider(LocalCompact provides (width < 600), LocalUiFontFamily provides BurmeseTestFont.family) {
                        DubbingScreen(h.script, h.f.model, h.f.session, h.f.editor, onBack = {},
                            player = { _, _, m, _ -> androidx.compose.foundation.layout.Box(m) })
                    }
                }
                waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("dub-row-c1").fetchSemanticsNodes().isNotEmpty() }
                onNodeWithTag("dub-line-speaker-c1").assertDoesNotExist()
                onNodeWithTag("dub-speaker-tools").assertDoesNotExist()
            } finally { scope.cancel() }
        }
    }

    @Test fun theFrameIsWhereTheLineStarts() {
        val s = MediaThumbnails.Source("/p", "source/movie.mp4", "v", 600_000, at = 42_000)
        assertEquals(42_000, s.atMs)
        assertEquals(60_000, s.copy(at = null).atMs, "no time = the row thumbnail's 10 %")
        assertEquals(0, s.copy(file = "still.png").atMs, "an image has one frame")
    }
}
