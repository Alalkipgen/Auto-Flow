package io.github.alalkipgen.autoflow.ui.recap

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.alalkipgen.autoflow.ai.fake.FakeFiles
import io.github.alalkipgen.autoflow.ai.fake.FakeWatchProvider
import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.io.joinPath
import io.github.alalkipgen.autoflow.core.model.ArtifactKind
import io.github.alalkipgen.autoflow.core.model.CoreJson
import io.github.alalkipgen.autoflow.core.model.Mode
import io.github.alalkipgen.autoflow.core.recap.AiJob
import io.github.alalkipgen.autoflow.core.recap.AiJobKind
import io.github.alalkipgen.autoflow.core.recap.AiJobRunner
import io.github.alalkipgen.autoflow.core.recap.AiJobState
import io.github.alalkipgen.autoflow.core.recap.BudgetStop
import io.github.alalkipgen.autoflow.core.recap.RunBudget
import io.github.alalkipgen.autoflow.core.recap.RecapMovie
import io.github.alalkipgen.autoflow.core.recap.RecapScene
import io.github.alalkipgen.autoflow.core.recap.RecapV2
import io.github.alalkipgen.autoflow.core.store.ArtifactStore
import io.github.alalkipgen.autoflow.core.store.ProjectStore
import io.github.alalkipgen.autoflow.core.watch.Beat
import io.github.alalkipgen.autoflow.core.watch.BeatLedger
import io.github.alalkipgen.autoflow.core.watch.BeatLedgers
import io.github.alalkipgen.autoflow.core.watch.BeatRules
import io.github.alalkipgen.autoflow.core.watch.BeatType
import io.github.alalkipgen.autoflow.core.watch.LedgerGap
import io.github.alalkipgen.autoflow.core.watch.RecapWatch
import io.github.alalkipgen.autoflow.media.watch.WatchProxy
import io.github.alalkipgen.autoflow.ui.BurmeseTestFont
import io.github.alalkipgen.autoflow.ui.components.LocalCompact
import io.github.alalkipgen.autoflow.ui.i18n.LocalUiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.My
import io.github.alalkipgen.autoflow.ui.i18n.UiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.projects.CurrentProject
import io.github.alalkipgen.autoflow.ui.projects.OpenProject
import io.github.alalkipgen.autoflow.ui.projects.ProjectIndex
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import io.github.alalkipgen.autoflow.ui.subtitles.VideoTranscriber
import io.github.alalkipgen.autoflow.ui.textFitProblems
import io.github.alalkipgen.autoflow.ui.theme.LocalUiFontFamily
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import io.github.alalkipgen.autoflow.platform.JvmFs
import io.github.alalkipgen.autoflow.ui.shell.StudioV2Dest
import io.github.alalkipgen.autoflow.ui.shell.StudioV2Shell
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The Story step's Beats card — Watch the video asks first in a glass dialog (parts, upload, cost range, the
 * copy deleted after the run), the running job with its progress and Resume, the beats with their problem in amber, the
 * edit dialog, and Approve only on a valid ledger; every text fits at 360 / 412 / 840 / 1024 dp × font 1.0 / 1.3 / 2.0 ×
 * EN / MY; with no model provided the Story step shows no card. No flag — Watch is a visible opt-in with
 * 0.5 fps first on its cost card and 1 fps beside it, suggested when the device hears little speech.
 */
@OptIn(ExperimentalTestApi::class)
class WatchBeatsCardTest {
    private class Runner : AiJobRunner {
        override val jobs = MutableStateFlow<List<AiJob>>(emptyList())
        override suspend fun enqueue(job: AiJob): String = job.id.also { jobs.value = jobs.value + job.copy(state = AiJobState.RUNNING) }
        override suspend fun cancel(id: String) { jobs.value = jobs.value.filterNot { it.id == id } }
        override suspend fun refresh() = Unit
    }

    private class Harness(scope: CoroutineScope, share: Double? = null) {
        val fs = InMemoryFileSystem()
        val store = ProjectStore(fs)
        val current = CurrentProject()
        val session = ProjectSession(fs, store, ProjectIndex(fs, "/h/projects.json"), current)
        val dir = "/p/Recap.autoflow"
        val movie = RecapMovie("source/movie.mp4", 9_000, durationMs = 150_000, width = 1920, height = 1080)
        val runner = Runner()
        var budget = RunBudget()
        val model = WatchBeatsModel(session, WatchLedgerJob(session, fs, FakeWatchProvider(), FakeFiles(now = { System.currentTimeMillis() }),
            proxy = WatchProxyMaker { _, _, _, _, _ -> WatchProxy.Result.Made("/tmp/none.mp4", 1, cached = true) }), runner, scope, budget = { budget },
            speech = share?.let { SpeechShareFake(share = it).check })

        init {
            val p = (store.create(dir, "Recap", Mode.MOVIE_RECAP) as CoreResult.Ok).value
            current.set(OpenProject(dir, (store.save(dir, p.copy(recap = RecapV2(rightsConfirmed = true, movie = movie,
                scenes = listOf(RecapScene(0, 4_000, picked = true))))) as CoreResult.Ok).value))
        }

        fun ledger(beats: List<Beat>, gaps: List<LedgerGap> = emptyList()) {
            val l = BeatLedger(movieKey = BeatLedgers.movieKey(movie), fps = 1.0, windows = 3, beats = beats, gaps = gaps)
            val id = (ArtifactStore(fs, dir).put(CoreJson.encodeToString(BeatLedger.serializer(), l).encodeToByteArray(), ArtifactKind.BEAT_LEDGER, "json")
                as CoreResult.Ok).value.id
            check(session.update(dir, session.open!!.project.id) { it.copy(recap = it.recap!!.copy(watch = RecapWatch(id, l.movieKey))) } is CoreResult.Ok)
        }

        /** Job `wl-1` stopped at its budget before its next window. */
        fun budgetStop(stop: BudgetStop) {
            val folder = VideoTranscriber.jobDir(dir, "wl-1")
            fs.createDirectories(folder)
            fs.writeDurably(joinPath(folder, WatchLedgerJob.BUDGET), CoreJson.encodeToString(WatchBudget.serializer(), WatchBudget(stop.limitTokens, stop)).encodeToByteArray())
        }

        fun job(state: AiJobState, left: List<String>, error: String? = null) {
            runner.jobs.value = listOf(AiJob("wl-1", AiJobKind.WATCH_LEDGER, dir, left, state, error, initialItemCount = 3))
        }
    }

    private val beats = listOf(
        Beat(BeatRules.id(1), 1_000, 9_000, BeatType.VISUAL, "မိုးရွာနေတဲ့ မြို့လမ်းပေါ်မှာ စက်ရုပ်တစ်ကောင် လျှောက်လာတယ်", importance = 2),
        Beat(BeatRules.id(2), 10_000, 16_500, BeatType.DIALOGUE, "သူမက တံခါးကို ဖွင့်ပြီး လှမ်းခေါ်တယ်", "We have to leave tonight, before the rain starts.",
            importance = 4),
        Beat(BeatRules.id(3), 20_000, 45_000, BeatType.MIXED, "နှစ်ယောက်သား ထွက်ပြေးကြတယ်", "Run!", importance = 5))

    private fun ComposeUiTest.text(tag: String) = onNodeWithTag(tag).fetchSemanticsNode().config[SemanticsProperties.Text].joinToString { it.text }

    @Test fun theCardAsksFirstShowsTheBeatsAndTheJobAndFitsEveryLayout() {
        for (width in listOf(360, 412, 840, 1024)) for (font in listOf(1f, 1.3f, 2f)) for (language in UiLanguage.entries)
            runDesktopComposeUiTest(width = width, height = 2400) {
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
                try {
                    val h = Harness(scope, share = 0.1)
                    setContent {
                        val open by h.session.state.collectAsState()
                        CompositionLocalProvider(LocalCompact provides (width < 600), LocalDensity provides Density(1f, font),
                            LocalUiLanguage provides language, LocalUiFontFamily provides BurmeseTestFont.family, LocalWatchBeats provides h.model) {
                            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(12.dp)) {
                                WatchBeatsCard(open, idle = true)
                            }
                        }
                    }
                    waitForIdle()
                    val where = "${language.code} $width/$font"
                    val mine = listOf(UiText.WATCH_BEATS, UiText.WATCH_INTRO, UiText.JOB_WATCH_LEDGER, UiText.START, UiText.CANCEL,
                        UiText.WATCH_APPROVE, UiText.WATCH_AGAIN, UiText.WATCH_LEAVE, UiText.WATCH_ISSUE_LONG, UiText.WATCH_SEEN, UiText.WATCH_SAID,
                        UiText.SAVE, UiText.DISCARD, UiText.UPLOAD_NOTE, UiText.START_ANYWAY, UiText.WATCH_CONTINUE, UiText.WATCH_FPS_HINT).map { it.text(language) } +
                        UiText.WATCH_SUGGEST.text(language, "p" to 10) + UiText.WATCH_FPS_DEFAULT.text(language, "fps" to "0.5") +
                        UiText.WATCH_FPS.text(language, "fps" to "1") +
                        UiText.WATCH_SUMMARY.text(language, "n" to 3, "m" to 1) + UiText.WATCH_GAPS.text(language, "n" to 1) +
                        UiText.WATCH_TIME.text(language, "m" to 1) + UiText.WATCH_BUDGET_OVER.text(language, "hi" to "59,000", "limit" to "10,000") +
                        UiText.WATCH_BUDGET_STOPPED.text(language, "k" to 3, "n" to 3, "limit" to "50,000", "used" to "40,000", "next" to "21,000")
                    fun fits(min: Int = 3) {
                        assertEquals(emptyList(), textFitProblems(width, font, minNodes = min), where)
                        assertEquals(emptyList(), textFitProblems(width, font, strict = true, minNodes = min).filter { p ->
                            mine.any { it.take(12) in p.replace("\u200B", "") } }, where)
                    }
                    // No ledger yet: the intro and Watch the video, which asks first.
                    assertEquals(My.breakSyllables(UiText.WATCH_INTRO.text(language)), text("watch-intro"), where)
                    onNodeWithTag("watch-start").assertIsEnabled()
                    // The device heard little speech (10 %), so a line suggests Watch; nothing was asked or sent.
                    assertEquals(My.breakSyllables(UiText.WATCH_SUGGEST.text(language, "p" to 10)), text("watch-suggest"), where)
                    onNodeWithTag("watch-dialog").assertDoesNotExist()
                    assertTrue(h.runner.jobs.value.isEmpty())
                    fits()
                    onNodeWithTag("watch-start").performSemanticsAction(SemanticsActions.OnClick); waitForIdle()
                    onNodeWithTag("watch-dialog").assertExists()
                    assertTrue(text("watch-cost").isNotBlank() && "…" !in text("watch-cost"), where)
                    // 0.5 fps first and picked, with its measured range and ≈ $; 1 fps beside it.
                    onNodeWithTag("watch-fps-slow").assertIsSelected()
                    onNodeWithTag("watch-fps-fast").assertIsNotSelected()
                    val slowText = text("watch-fps-slow").replace("\u200B", "")
                    assertTrue(slowText.startsWith(UiText.WATCH_FPS_DEFAULT.text(language, "fps" to "0.5")) && "$0.01" in slowText, "$where $slowText")
                    assertTrue("0.5" in text("watch-parts"), where)
                    // What the test run found for the speeds: behind the ⓘ, not under the choices.
                    onNode(hasText(My.breakSyllables(UiText.WATCH_FPS_HINT.text(language)))).assertDoesNotExist()
                    onNodeWithTag("watch-fps-info").performSemanticsAction(SemanticsActions.OnClick); waitForIdle()
                    onNode(hasText(My.breakSyllables(UiText.WATCH_FPS_HINT.text(language))) and hasAnyAncestor(hasTestTag("info-dialog"))).assertExists()
                    fits(2)
                    onNodeWithTag("info-close").performSemanticsAction(SemanticsActions.OnClick); waitForIdle()
                    onNodeWithTag("watch-dialog").assertExists()
                    val slowCost = text("watch-cost")
                    onNodeWithTag("watch-fps-fast").performSemanticsAction(SemanticsActions.OnClick); waitForIdle()
                    onNodeWithTag("watch-fps-fast").assertIsSelected()
                    assertTrue(slowCost != text("watch-cost") && "0.5" !in text("watch-parts"), where)
                    fits()
                    onNodeWithTag("watch-fps-slow").performSemanticsAction(SemanticsActions.OnClick); waitForIdle()
                    onNodeWithTag("watch-upload").assertExists()
                    // The time and Google's upload notice; under the confirm line no budget line.
                    assertEquals(UiText.WATCH_TIME.text(language, "m" to 1), text("watch-time"), where)
                    assertEquals(My.breakSyllables(UiText.UPLOAD_NOTE.text(language)), text("watch-upload-note"), where)
                    onNodeWithTag("watch-budget").assertDoesNotExist()
                    assertEquals(UiText.START.text(language), text("watch-dialog-start").replace("\u200B", ""), where)
                    onNodeWithTag("watch-start").assertIsNotEnabled()
                    fits()
                    onNodeWithTag("watch-dialog-cancel").performSemanticsAction(SemanticsActions.OnClick); waitForIdle()
                    onNodeWithTag("watch-dialog").assertDoesNotExist()
                    assertTrue(h.runner.jobs.value.isEmpty(), "Cancel sends nothing")
                    // Past the budget of Settings → AI: an amber line, and Start anyway.
                    h.budget = RunBudget(limitTokens = 10_000)
                    onNodeWithTag("watch-start").performSemanticsAction(SemanticsActions.OnClick); waitForIdle()
                    onNodeWithTag("watch-budget").assertExists()
                    assertEquals(UiText.START_ANYWAY.text(language), text("watch-dialog-start").replace("\u200B", ""), where)
                    fits()
                    onNodeWithTag("watch-dialog-cancel").performSemanticsAction(SemanticsActions.OnClick); waitForIdle()
                    assertTrue(h.runner.jobs.value.isEmpty())

                    // The job: progress, then Resume when paused.
                    h.job(AiJobState.RUNNING, listOf("w2", "w3")); waitForIdle()
                    assertEquals(My.breakSyllables(UiText.WATCH_PROGRESS.text(language, "k" to 2, "n" to 3)), text("watch-progress"), where)
                    onNodeWithTag("watch-resume").assertDoesNotExist()
                    h.job(AiJobState.PAUSED, listOf("w3"), "Gemini is busy."); waitForIdle()
                    onNodeWithTag("watch-resume").assertIsEnabled()
                    onNodeWithTag("watch-cancel").assertIsEnabled()
                    fits()
                    // Stopped at its budget — where and why in amber, and Continue this run instead of Resume.
                    h.budgetStop(BudgetStop(40_000, 21_000, 50_000))
                    h.job(AiJobState.PAUSED, listOf("w3"), "budget"); waitForIdle()
                    onNodeWithTag("watch-budget-stop").assertExists()
                    onNodeWithTag("watch-continue").assertIsEnabled()
                    onNodeWithTag("watch-resume").assertDoesNotExist()
                    fits()
                    h.runner.jobs.value = emptyList()

                    // The beats: a 25 s beat blocks the approval until it is fixed.
                    h.ledger(beats, listOf(LedgerGap(1, 4, "it is outside this part"))); waitForIdle()
                    assertEquals(My.breakSyllables(UiText.WATCH_SUMMARY.text(language, "n" to 3, "m" to 1)), text("watch-summary"), where)
                    onNodeWithTag("watch-gaps").assertExists()
                    onNodeWithTag("watch-beat-issue-2").assertExists()
                    onNodeWithTag("watch-beat-issue-0").assertDoesNotExist()
                    onNodeWithTag("watch-approve").assertIsNotEnabled()
                    onNodeWithTag("watch-beat-more-2").assertIsNotEnabled()
                    onNodeWithTag("watch-beat-merge-2").assertIsNotEnabled()
                    fits(6)
                    onNodeWithTag("watch-beat-edit-2").performSemanticsAction(SemanticsActions.OnClick); waitForIdle()
                    onNodeWithTag("watch-beat-dialog").assertExists()
                    fits(6)
                    onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag("watch-beat-to"))).performTextReplacement("30.000"); waitForIdle()
                    onNodeWithTag("watch-beat-save").performSemanticsAction(SemanticsActions.OnClick); waitForIdle()
                    onNodeWithTag("watch-beat-dialog").assertDoesNotExist()
                    onNodeWithTag("watch-beat-issue-2").assertDoesNotExist()
                    onNodeWithTag("watch-approve").assertIsEnabled()
                    onNodeWithTag("watch-approve").performSemanticsAction(SemanticsActions.OnClick); waitForIdle()
                    assertTrue(h.session.open!!.project.recap!!.watch!!.approved, where)
                    onNodeWithTag("watch-approve").assertDoesNotExist()
                } finally { scope.cancel() }
            }
    }

    @Test fun startQueuesTheJobAndLeaveTurnsWatchModeOff() = runDesktopComposeUiTest(width = 412, height = 1600) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val h = Harness(scope)
            setContent {
                val open by h.session.state.collectAsState()
                CompositionLocalProvider(LocalCompact provides true, LocalUiFontFamily provides BurmeseTestFont.family, LocalWatchBeats provides h.model) {
                    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) { WatchBeatsCard(open, idle = true) }
                }
            }
            onNodeWithTag("watch-start").performSemanticsAction(SemanticsActions.OnClick); waitForIdle()
            onNodeWithTag("watch-dialog-start").performSemanticsAction(SemanticsActions.OnClick); waitForIdle()
            waitUntil(timeoutMillis = 5_000) { h.runner.jobs.value.isNotEmpty() }
            val queued = h.runner.jobs.value.single()
            assertEquals(AiJobKind.WATCH_LEDGER to listOf("w1", "w2", "w3"), queued.kind to queued.items)
            waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("watch-job").fetchSemanticsNodes().isNotEmpty() }
            h.runner.jobs.value = emptyList()
            h.ledger(beats.take(2)); waitForIdle()
            onNodeWithTag("watch-leave").performSemanticsAction(SemanticsActions.OnClick); waitForIdle()
            onNodeWithTag("watch-leave-dialog").assertExists()
            onNodeWithTag("watch-leave-confirm").performSemanticsAction(SemanticsActions.OnClick); waitForIdle()
            assertEquals(null, h.session.open!!.project.recap!!.watch)
            onNodeWithTag("watch-intro").assertExists()
        } finally { scope.cancel() }
    }

    /** No flag — every Recap shows the card with Watch the video, and nothing runs until Start; enough speech, no suggestion. */
    @Test fun watchIsAVisibleOptInThatRunsNothingByItself() = runDesktopComposeUiTest(width = 412, height = 1600) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val h = Harness(scope, share = 0.6)
            setContent {
                val open by h.session.state.collectAsState()
                CompositionLocalProvider(LocalUiFontFamily provides BurmeseTestFont.family, LocalWatchBeats provides h.model) {
                    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) { WatchBeatsCard(open, idle = true) }
                }
            }
            waitForIdle()
            onNodeWithTag("watch-beats-card").assertExists()
            onNodeWithTag("watch-start").assertIsEnabled()
            onNodeWithTag("watch-suggest").assertDoesNotExist()
            onNodeWithTag("watch-dialog").assertDoesNotExist()
            h.ledger(beats.take(2)); waitForIdle()
            onNodeWithTag("watch-approve").assertIsEnabled()
            onNodeWithTag("watch-leave").assertIsEnabled()
            onNodeWithTag("watch-again").assertIsEnabled()
            assertFalse(h.runner.jobs.value.isNotEmpty())
        } finally { scope.cancel() }
    }

    /** On the Story step the card comes before the script; approving re-reads the Recap screen, which keeps showing. */
    @Test fun theStoryStepShowsTheCardAndKeepsShowingAfterApprove() = runDesktopComposeUiTest(width = 1024, height = 1400) {
        val root = Files.createTempDirectory("watch-beats-story").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val f = QaRecapFixture.create(root)
            val fs = JvmFs()
            val movie = f.project.recap!!.movie!!
            val l = BeatLedger(movieKey = BeatLedgers.movieKey(movie), fps = 1.0, windows = 1, beats = listOf(
                Beat(BeatRules.id(1), 1_000, 4_000, BeatType.VISUAL, "မြင်ကွင်း ၁"), Beat(BeatRules.id(2), 5_000, 9_000, BeatType.VISUAL, "မြင်ကွင်း ၂")))
            val id = (ArtifactStore(fs, f.dir.path).put(CoreJson.encodeToString(BeatLedger.serializer(), l).encodeToByteArray(), ArtifactKind.BEAT_LEDGER, "json")
                as CoreResult.Ok).value.id
            val withLedger = (ProjectStore(fs).save(f.dir.path, f.project.copy(recap = f.project.recap!!.copy(watch = RecapWatch(id, l.movieKey)))) as CoreResult.Ok).value
            val built = f.copy(project = withLedger)
            val (session, _) = TakeWaveformFixture.session(built)
            val recap = RecapModel(session, fs, TakeWaveformFixture.media(root), null, scope, thumbnailCacheDir = File(root, "cache").path)
            val model = WatchBeatsModel(session, WatchLedgerJob(session, fs, FakeWatchProvider(), FakeFiles(now = { System.currentTimeMillis() }),
                proxy = WatchProxyMaker { _, _, _, _, _ -> WatchProxy.Result.Made("/tmp/none.mp4", 1, cached = true) }), Runner(), scope, changed = { recap.refresh() })
            setContent {
                CompositionLocalProvider(LocalUiFontFamily provides BurmeseTestFont.family, LocalWatchBeats provides model) {
                    StudioV2Shell(StudioV2Dest.PROJECTS, {}, 0, 1024f) { StudioRecapScreen(recap, RecapStep.STORY, 1024f, {}, RecapNavigation({}, {}, {})) }
                }
            }
            waitUntil(timeoutMillis = 10_000) { onAllNodesWithTag("watch-beats-card").fetchSemanticsNodes().isNotEmpty() }
            onNodeWithTag("watch-beat-0").assertExists()
            onNodeWithTag("watch-approve").performScrollTo().performSemanticsAction(SemanticsActions.OnClick); waitForIdle()
            assertTrue(session.open!!.project.recap!!.watch!!.approved)
            waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("story-content").fetchSemanticsNodes().isNotEmpty() }
            onNodeWithTag("watch-beats-card").assertExists()
        } finally { scope.cancel(); root.deleteRecursively() }
    }

    /**
     * A Quick Recap started with Watch the video (Watch Mode, no beats yet) says the gate in amber and offers Watch
     * the video and Don't use Watch Mode; left, the card stays as the opt-in; every text fits.
     */
    @Test fun aQuickRecapInWatchModeWithNoBeatsSaysTheGateAndCanLeave() {
        for (width in listOf(360, 1024)) for (font in listOf(1f, 2f)) for (language in UiLanguage.entries)
            runDesktopComposeUiTest(width = width, height = 1600) {
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
                try {
                    val h = Harness(scope)
                    check(h.session.update(h.dir, h.session.open!!.project.id) { it.copy(recap = it.recap!!.copy(watch = RecapWatch())) } is CoreResult.Ok)
                    setContent {
                        val open by h.session.state.collectAsState()
                        CompositionLocalProvider(LocalCompact provides (width < 600), LocalDensity provides Density(1f, font),
                            LocalUiLanguage provides language, LocalUiFontFamily provides BurmeseTestFont.family, LocalWatchBeats provides h.model) {
                            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(12.dp)) { WatchBeatsCard(open, idle = true) }
                        }
                    }
                    waitForIdle()
                    val where = "${language.code} $width/$font"
                    assertEquals(My.breakSyllables(UiText.WATCH_INTRO.text(language)), text("watch-intro"), where)
                    assertEquals(My.breakSyllables(UiText.BLOCKER_NO_LEDGER.text(language)), text("watch-blocker"), where)
                    onNodeWithTag("watch-start").assertIsEnabled()
                    onNodeWithTag("watch-leave").assertIsEnabled()
                    onNodeWithTag("watch-approve").assertDoesNotExist()
                    assertEquals(emptyList(), textFitProblems(width, font, minNodes = 3), where)
                    onNodeWithTag("watch-leave").performSemanticsAction(SemanticsActions.OnClick); waitForIdle()
                    onNodeWithTag("watch-leave-confirm").performSemanticsAction(SemanticsActions.OnClick); waitForIdle()
                    assertEquals(null, h.session.open!!.project.recap!!.watch, where)
                    // Left: the card stays as the opt-in, with no gate and nothing to leave.
                    onNodeWithTag("watch-start").assertIsEnabled()
                    onNodeWithTag("watch-blocker").assertDoesNotExist()
                    onNodeWithTag("watch-leave").assertDoesNotExist()
                } finally { scope.cancel() }
            }
    }
}
