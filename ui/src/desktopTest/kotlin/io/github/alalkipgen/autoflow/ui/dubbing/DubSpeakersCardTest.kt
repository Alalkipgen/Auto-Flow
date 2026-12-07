package io.github.alalkipgen.autoflow.ui.dubbing

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.alalkipgen.autoflow.ai.fake.FakeTranscribeProvider
import io.github.alalkipgen.autoflow.core.recap.AiJob
import io.github.alalkipgen.autoflow.core.recap.AiJobKind
import io.github.alalkipgen.autoflow.core.recap.AiJobRunner
import io.github.alalkipgen.autoflow.core.recap.AiJobState
import io.github.alalkipgen.autoflow.media.audio.SpanPcm
import io.github.alalkipgen.autoflow.ui.BurmeseTestFont
import io.github.alalkipgen.autoflow.ui.components.LocalCompact
import io.github.alalkipgen.autoflow.ui.i18n.LocalUiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.My
import io.github.alalkipgen.autoflow.ui.i18n.UiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.subtitles.SubtitleVersions
import io.github.alalkipgen.autoflow.ui.subtitles.SubtitlesFixture
import io.github.alalkipgen.autoflow.ui.subtitles.SubtitlesFixture.Line
import io.github.alalkipgen.autoflow.ui.textFitProblems
import io.github.alalkipgen.autoflow.ui.theme.LocalUiFontFamily
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The Voice step's Speakers card — the summary, ✨ Find speakers asking first in a glass dialog with the cost range
 * and what is sent, the job card with progress and Resume; every text fits at 360 / 412 / 840 / 1024 dp × font 1.0 / 1.3 /
 * 2.0 × EN / MY; without the model the Voice step shows no card.
 */
@OptIn(ExperimentalTestApi::class)
class DubSpeakersCardTest {
    private val lines = listOf(
        Line(1_000, 3_000, "We have to leave tonight.", "ဒီည ထွက်သွားရမယ်။"),
        Line(10_000, 12_000, "Before the rain starts.", "မိုးမရွာခင် သွားရမယ်။"),
        Line(20_000, 22_000, "Trust me.", "ငါ့ကို ယုံပါ"))

    private class Runner : AiJobRunner {
        override val jobs = MutableStateFlow<List<AiJob>>(emptyList())
        override suspend fun enqueue(job: AiJob): String = job.id.also { id -> jobs.value = jobs.value + job.copy(state = AiJobState.RUNNING) }
        override suspend fun cancel(id: String) { jobs.value = jobs.value.filterNot { it.id == id } }
        override suspend fun refresh() = Unit
    }

    private inner class Harness(scope: CoroutineScope) {
        val f = SubtitlesFixture(lines, 60_000, "Dub", scope, dub = true)
        val runner = Runner()
        val job = DubSpeakerJob(f.session, f.fs, FakeTranscribeProvider(), sound = { _, a, b, _ -> SpanPcm.Result.Read(ShortArray(((b - a) * 16).toInt()), 16_000) })
        val model = DubSpeakersModel(f.session, job, runner, scope)
        val open get() = f.session.open!!
        val doc get() = SubtitleVersions(f.session, f.fs, kotlin.time.Clock.System).read(open.dir, open.project.subtitles!!.current!!)!!
        fun job(state: AiJobState, left: List<String>, error: String? = null) {
            runner.jobs.value = listOf(AiJob("ds-1", AiJobKind.DUB_SPEAKERS, open.dir, left, state, error, initialItemCount = 3))
        }
    }

    private fun ComposeUiTest.text(tag: String) = onNodeWithTag(tag).fetchSemanticsNode().config[SemanticsProperties.Text].joinToString { it.text }

    @Test fun theCardAsksFirstShowsTheJobAndFitsEveryLayout() {
        for (width in listOf(360, 412, 840, 1024)) for (font in listOf(1f, 1.3f, 2f)) for (language in UiLanguage.entries)
            runDesktopComposeUiTest(width = width, height = 1400) {
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
                try {
                    val h = Harness(scope)
                    val doc = h.doc
                    setContent {
                        CompositionLocalProvider(LocalCompact provides (width < 600), LocalDensity provides Density(1f, font),
                            LocalUiLanguage provides language, LocalUiFontFamily provides BurmeseTestFont.family, LocalDubSpeakers provides h.model) {
                            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(12.dp)) {
                                DubSpeakersCard(h.open, doc, idle = true)
                            }
                        }
                    }
                    waitForIdle()
                    val where = "${language.code} $width/$font"
                    val mine = listOf(UiText.DUB_SPEAKERS, UiText.DUB_SPEAKERS_NONE, UiText.DUB_SPEAKERS_FIND, UiText.DUB_SPEAKERS_INFO, UiText.START,
                        UiText.CANCEL).map { it.text(language) } + UiText.DUB_SPEAKERS_ASK.text(language, "n" to 3, "known" to 0) +
                        UiText.COST_LAST_RUN.text(language, "tokens" to "12,900", "n" to 4, "cached" to "4,096")
                    fun fits() {
                        assertEquals(emptyList(), textFitProblems(width, font, minNodes = 3), where)
                        assertEquals(emptyList(), textFitProblems(width, font, strict = true, minNodes = 3).filter { p -> mine.any { it.take(12) in p.replace("\u200B", "") } }, where)
                    }
                    assertEquals(My.breakSyllables(UiText.DUB_SPEAKERS_NONE.text(language)), text("dub-speakers-summary"), where)
                    onNodeWithTag("dub-speakers-find").assertIsEnabled()
                    fits()
                    // A finished run (another project) — the cost card says what it used and what came from the cache.
                    h.runner.jobs.value = listOf(AiJob("ds-0", AiJobKind.DUB_SPEAKERS, "/p/Other.autoflow", state = AiJobState.DONE,
                        tokens = io.github.alalkipgen.autoflow.core.recap.AiTokens(4, 12_000, 4_096, 900, 0)))
                    onNodeWithTag("dub-speakers-find").performSemanticsAction(SemanticsActions.OnClick); waitForIdle()
                    onNodeWithTag("dub-speakers-dialog").assertExists()
                    assertTrue(text("dub-speakers-cost").isNotBlank() && "…" !in text("dub-speakers-cost"), where)
                    assertEquals(My.breakSyllables(UiText.COST_LAST_RUN.text(language, "tokens" to "12,900", "n" to 4, "cached" to "4,096")),
                        text("dub-speakers-last"), where)
                    onNodeWithTag("dub-speakers-info").assertExists()
                    onNodeWithTag("dub-speakers-find").assertIsNotEnabled()
                    fits()
                    onNodeWithTag("dub-speakers-dialog-cancel").performSemanticsAction(SemanticsActions.OnClick); waitForIdle()
                    onNodeWithTag("dub-speakers-dialog").assertDoesNotExist()
                    assertEquals(listOf("ds-0"), h.runner.jobs.value.map { it.id }, "Cancel sends nothing")

                    h.job(AiJobState.RUNNING, listOf("p2", "p3")); waitForIdle()
                    assertEquals(My.breakSyllables(UiText.DUB_SPEAKERS_PROGRESS.text(language, "k" to 2, "n" to 3)), text("dub-speakers-progress"), where)
                    onNodeWithTag("dub-speakers-resume").assertDoesNotExist()
                    h.job(AiJobState.PAUSED, listOf("p3"), "Gemini is busy."); waitForIdle()
                    onNodeWithTag("dub-speakers-resume").assertIsEnabled()
                    onNodeWithTag("dub-speakers-cancel").assertIsEnabled()
                    fits()
                } finally { scope.cancel() }
            }
    }

    @Test fun startQueuesTheJobAndTheVoiceStepShowsTheCardOnlyWithTheModel() {
        for (width in listOf(360, 1024)) for (on in listOf(true, false)) runDesktopComposeUiTest(width = width, height = 1600) {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            try {
                val h = Harness(scope)
                val script = DubScriptModel(h.f.session, h.f.fs)
                script.open(); check(script.approve())
                val voice = DubVoiceModel(h.f.session, DubSpeakJob(h.f.session, h.f.fs, io.github.alalkipgen.autoflow.ai.fake.FakeTtsProvider()), h.runner, scope,
                    models = listOf("tts-a"))
                setContent {
                    CompositionLocalProvider(LocalCompact provides (width < 600), LocalUiFontFamily provides BurmeseTestFont.family,
                        LocalDubSpeakers provides h.model.takeIf { on }) {
                        DubbingScreen(script, h.f.model, h.f.session, h.f.editor, onBack = {}, player = { _, _, m, _ -> androidx.compose.foundation.layout.Box(m) },
                            voice = voice)
                    }
                }
                waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("dub-voice-rows").fetchSemanticsNodes().isNotEmpty() }
                if (width < 600 && on) { onNodeWithTag("dub-voice-rows").performScrollToKey("speakers"); waitForIdle() }
                if (!on) { onNodeWithTag("dub-speakers-card").assertDoesNotExist(); return@runDesktopComposeUiTest }
                onNodeWithTag("dub-speakers-card").assertExists()
                onNodeWithTag("dub-speakers-find").performScrollTo().performSemanticsAction(SemanticsActions.OnClick); waitForIdle()
                onNodeWithTag("dub-speakers-start").performSemanticsAction(SemanticsActions.OnClick); waitForIdle()
                waitUntil(timeoutMillis = 5_000) { h.runner.jobs.value.isNotEmpty() }
                val queued = h.runner.jobs.value.single()
                assertEquals(AiJobKind.DUB_SPEAKERS to listOf("p1"), queued.kind to queued.items)
                waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("dub-speakers-job").fetchSemanticsNodes().isNotEmpty() }
            } finally { scope.cancel() }
        }
    }

    /** A finished job whose answers did not join says so, and a project without its video says that, not "no lines". */
    @Test fun theNoticesSayWhatHappened() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val h = Harness(scope)
            h.model.ask()
            assertNotNull(h.model.state.value.confirm)
            h.model.start()
            val queued = h.runner.jobs.value.single()
            h.runner.jobs.value = listOf(queued.copy(state = AiJobState.DONE, items = emptyList()))
            assertEquals(UiText.DUB_SPEAKERS_NO_RESULT, h.model.state.value.notice?.key)
            h.runner.jobs.value = emptyList()
            h.f.session.update(h.open.dir, h.open.project.id) { it.copy(subtitles = it.subtitles!!.copy(video = null)) }
            h.model.ask()
            assertEquals(UiText.DUB_LOCK_NO_VIDEO, h.model.state.value.notice?.key)
        } finally { scope.cancel() }
    }
}
