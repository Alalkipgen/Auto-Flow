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
import io.github.alalkipgen.autoflow.core.model.ArtifactKind
import io.github.alalkipgen.autoflow.core.model.CoreJson
import io.github.alalkipgen.autoflow.core.model.Mode
import io.github.alalkipgen.autoflow.core.recap.AiJob
import io.github.alalkipgen.autoflow.core.recap.AiJobRunner
import io.github.alalkipgen.autoflow.core.recap.AiJobState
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
import io.github.alalkipgen.autoflow.core.watch.Highlights
import io.github.alalkipgen.autoflow.core.watch.RecapWatch
import io.github.alalkipgen.autoflow.media.render.RenderJob
import io.github.alalkipgen.autoflow.media.render.RenderQueue
import io.github.alalkipgen.autoflow.media.render.RenderState
import io.github.alalkipgen.autoflow.media.watch.ShortClip
import io.github.alalkipgen.autoflow.media.watch.WatchProxy
import io.github.alalkipgen.autoflow.ui.BurmeseTestFont
import io.github.alalkipgen.autoflow.ui.components.LocalCompact
import io.github.alalkipgen.autoflow.ui.i18n.LocalUiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.My
import io.github.alalkipgen.autoflow.ui.i18n.UiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.media.MediaTasks
import io.github.alalkipgen.autoflow.ui.projects.CurrentProject
import io.github.alalkipgen.autoflow.ui.projects.OpenProject
import io.github.alalkipgen.autoflow.ui.projects.ProjectIndex
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import io.github.alalkipgen.autoflow.ui.textFitProblems
import io.github.alalkipgen.autoflow.ui.theme.LocalUiFontFamily
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The Story step's Shorts ideas card — under approved beats the clips best first (time, length, top
 * importance, what happens) and Copy times, which puts one line per clip on the clipboard; no clip says so; hidden
 * until the beats are approved (no flag); Save clip queues the copy and shows how it ends;
 * every text fits at 360 / 1024 dp × font 1.0 / 2.0 × EN / MY.
 */
@OptIn(ExperimentalTestApi::class)
class ShortsIdeasCardTest {
    private class Runner : AiJobRunner {
        override val jobs = MutableStateFlow<List<AiJob>>(emptyList())
        override suspend fun enqueue(job: AiJob): String = job.id.also { jobs.value = jobs.value + job.copy(state = AiJobState.RUNNING) }
        override suspend fun cancel(id: String) { jobs.value = jobs.value.filterNot { it.id == id } }
        override suspend fun refresh() = Unit
    }

    /** The render queue as Save clip sees it: every task queued, its state set by the test. */
    private class Queue : RenderQueue {
        val jobs = mutableListOf<RenderJob>()
        val states = mutableMapOf<String, MutableStateFlow<RenderState>>()
        override fun enqueue(job: RenderJob): String = "r${jobs.size}".also { jobs += job; states[it] = MutableStateFlow(RenderState.Queued) }
        override fun observe(id: String): Flow<RenderState> = states.getValue(id)
        override fun cancel(id: String) { states[id]?.value = RenderState.Cancelled }
    }

    private class Harness(scope: CoroutineScope, ok: Boolean = true, tasks: MediaTasks? = null) {
        val fs = InMemoryFileSystem()
        val store = ProjectStore(fs)
        val current = CurrentProject()
        val session = ProjectSession(fs, store, ProjectIndex(fs, "/h/projects.json"), current)
        val dir = "/p/Recap.autoflow"
        val movie = RecapMovie("source/movie.mp4", 9_000, durationMs = 150_000, width = 1920, height = 1080)
        var copied: String? = null
        val model = WatchBeatsModel(session, WatchLedgerJob(session, fs, FakeWatchProvider(), FakeFiles(now = { System.currentTimeMillis() }),
            proxy = WatchProxyMaker { _, _, _, _, _ -> WatchProxy.Result.Made("/tmp/none.mp4", 1, cached = true) }), Runner(), scope,
            clipboard = { copied = it; ok }, tasks = tasks)

        init {
            val p = (store.create(dir, "Recap", Mode.MOVIE_RECAP) as CoreResult.Ok).value
            current.set(OpenProject(dir, (store.save(dir, p.copy(recap = RecapV2(rightsConfirmed = true, movie = movie,
                scenes = listOf(RecapScene(0, 4_000, picked = true))))) as CoreResult.Ok).value))
        }

        fun ledger(beats: List<Beat>, approve: Boolean = true) {
            val l = BeatLedger(movieKey = BeatLedgers.movieKey(movie), fps = 1.0, windows = 3, beats = beats)
            val id = (ArtifactStore(fs, dir).put(CoreJson.encodeToString(BeatLedger.serializer(), l).encodeToByteArray(), ArtifactKind.BEAT_LEDGER, "json")
                as CoreResult.Ok).value.id
            check(session.update(dir, session.open!!.project.id) { it.copy(recap = it.recap!!.copy(watch = RecapWatch(id, l.movieKey))) } is CoreResult.Ok)
            if (approve) check(model.approve())
        }
    }

    private val beats = listOf(
        Beat(BeatRules.id(1), 1_000, 9_000, BeatType.VISUAL, "မိုးရွာနေတဲ့ မြို့လမ်းပေါ်မှာ စက်ရုပ်တစ်ကောင် လျှောက်လာတယ်", importance = 2),
        Beat(BeatRules.id(2), 10_000, 16_500, BeatType.DIALOGUE, "သူမက တံခါးကို ဖွင့်ပြီး လှမ်းခေါ်တယ်", "We have to leave tonight, before the rain starts.", importance = 4),
        Beat(BeatRules.id(3), 17_000, 35_000, BeatType.MIXED, "နှစ်ယောက်သား မိုးထဲမှာ ထွက်ပြေးကြတယ်", "Run!", importance = 5),
        Beat(BeatRules.id(4), 36_000, 50_000, BeatType.VISUAL, "စက်ရုပ်က တံခါးကို ပိတ်လိုက်တယ်", importance = 3),
        Beat(BeatRules.id(5), 80_000, 96_000, BeatType.VISUAL, "မီးရထား ထွက်သွားတယ်", importance = 4))

    private fun ComposeUiTest.text(tag: String) = onNodeWithTag(tag).fetchSemanticsNode().config[SemanticsProperties.Text].joinToString { it.text }

    @Test fun theClipsBestFirstAndCopyTimesFitEveryLayout() {
        val clips = Highlights.find(beats)
        assertTrue(clips.size >= 2 && BeatRules.id(3) in clips.first().beatIds, "$clips")
        for (width in listOf(360, 1024)) for (font in listOf(1f, 2f)) for (language in UiLanguage.entries)
            runDesktopComposeUiTest(width = width, height = 2000) {
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
                try {
                    val h = Harness(scope)
                    h.ledger(beats)
                    setContent {
                        val open by h.session.state.collectAsState()
                        CompositionLocalProvider(LocalCompact provides (width < 600), LocalDensity provides Density(1f, font),
                            LocalUiLanguage provides language, LocalUiFontFamily provides BurmeseTestFont.family, LocalWatchBeats provides h.model) {
                            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(12.dp)) { ShortsIdeasCard(open) }
                        }
                    }
                    waitForIdle()
                    val where = "${language.code} $width/$font"
                    onNodeWithTag("shorts-card").assertExists()
                    // How the clips are found sits behind the header's ⓘ, not on the card (no Save clip here: no note about it).
                    onNodeWithTag("shorts-info").performSemanticsAction(SemanticsActions.OnClick); waitForIdle()
                    onNode(hasText(My.breakSyllables(UiText.SHORTS_INTRO.text(language))) and hasAnyAncestor(hasTestTag("info-dialog"))).assertExists()
                    onNode(hasText(My.breakSyllables(UiText.SHORTS_SAVE_NOTE.text(language)))).assertDoesNotExist()
                    assertEquals(emptyList(), textFitProblems(width, font, minNodes = 2), "info $where")
                    onNodeWithTag("info-close").performSemanticsAction(SemanticsActions.OnClick); waitForIdle()
                    onNode(hasText(My.breakSyllables(UiText.SHORTS_INTRO.text(language)))).assertDoesNotExist()
                    clips.forEachIndexed { i, c ->
                        assertEquals(My.breakSyllables("${i + 1}. " + UiText.SHORTS_LINE.text(language, "from" to RecapModel.clock(c.startMs),
                            "to" to RecapModel.clock(c.endMs), "s" to (c.durationMs + 500) / 1000, "peak" to c.peak)), text("shorts-clip-head-$i"), where)
                    }
                    // The first clip's top beat is the importance-5 run: what is seen.
                    assertEquals(My.breakSyllables(beats[2].visualMy), text("shorts-clip-what-0"), where)
                    onNodeWithTag("shorts-clip-${clips.size}").assertDoesNotExist()
                    // No media tasks here: no Save clip.
                    onNodeWithTag("shorts-save-0").assertDoesNotExist()
                    onNodeWithTag("shorts-copied").assertDoesNotExist()
                    onNodeWithTag("shorts-copy").performScrollTo().performSemanticsAction(SemanticsActions.OnClick); waitForIdle()
                    val copied = h.copied!!.lines()
                    assertEquals(clips.size, copied.size, where)
                    assertEquals("1. ${RecapModel.clock(clips[0].startMs)}–${RecapModel.clock(clips[0].endMs)} " +
                        "(${(clips[0].durationMs + 500) / 1000} s) — ${beats[2].visualMy}", copied[0], where)
                    assertEquals(UiText.SHORTS_COPIED.text(language), text("shorts-copied"), where)
                    assertEquals(emptyList(), textFitProblems(width, font, minNodes = 4), where)
                } finally { scope.cancel() }
            }
    }

    @Test fun hiddenUntilApprovedAndNoClipSaysSo() {
        for (language in UiLanguage.entries) runDesktopComposeUiTest(width = 360, height = 1600) {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            try {
                val h = Harness(scope, ok = false)
                setContent {
                    val open by h.session.state.collectAsState()
                    CompositionLocalProvider(LocalCompact provides true, LocalUiLanguage provides language,
                        LocalUiFontFamily provides BurmeseTestFont.family, LocalWatchBeats provides h.model) {
                        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(12.dp)) { ShortsIdeasCard(open) }
                    }
                }
                // No beats, then beats not approved yet: no card.
                waitForIdle(); onNodeWithTag("shorts-card").assertDoesNotExist()
                h.ledger(beats, approve = false); waitForIdle(); onNodeWithTag("shorts-card").assertDoesNotExist()
                // Approved: the card.
                check(h.model.approve()); waitForIdle(); onNodeWithTag("shorts-card").assertExists()
                // The clipboard failed: said in amber.
                onNodeWithTag("shorts-copy").performScrollTo().performSemanticsAction(SemanticsActions.OnClick); waitForIdle()
                assertEquals(My.breakSyllables(UiText.CLIPBOARD_UNAVAILABLE.text(language)), text("shorts-copied"))
                // Approved beats with nothing of importance 4 or 5: no clip, said so, no Copy times.
                h.ledger(beats.map { it.copy(importance = minOf(it.importance, 3)) }); waitForIdle()
                assertEquals(My.breakSyllables(UiText.SHORTS_NONE.text(language)), text("shorts-none"))
                onNodeWithTag("shorts-info").assertDoesNotExist()
                onNodeWithTag("shorts-copy").assertDoesNotExist()
                assertEquals(emptyList(), textFitProblems(360, 1f, minNodes = 2), language.code)
            } finally { scope.cancel() }
        }
    }

    /**
     * Save clip queues one media task — the film's stretch copied into `shorts/` — then shows its progress, where
     * it was saved, or why it failed with the button again; every text fits.
     */
    @Test fun saveClipQueuesTheCopyAndShowsHowItEnds() {
        val clips = Highlights.find(beats)
        for (width in listOf(360, 1024)) for (font in listOf(1f, 2f)) for (language in UiLanguage.entries)
            runDesktopComposeUiTest(width = width, height = 2400) {
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
                try {
                    val queue = Queue()
                    val h = Harness(scope, tasks = MediaTasks(queue, scope))
                    h.ledger(beats)
                    setContent {
                        val open by h.session.state.collectAsState()
                        CompositionLocalProvider(LocalCompact provides (width < 600), LocalDensity provides Density(1f, font),
                            LocalUiLanguage provides language, LocalUiFontFamily provides BurmeseTestFont.family, LocalWatchBeats provides h.model) {
                            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(12.dp)) { ShortsIdeasCard(open) }
                        }
                    }
                    waitForIdle()
                    val where = "${language.code} $width/$font"
                    // With Save clip, the ⓘ also says how it copies the clip.
                    onNodeWithTag("shorts-info").performSemanticsAction(SemanticsActions.OnClick); waitForIdle()
                    onNode(hasText(My.breakSyllables(UiText.SHORTS_SAVE_NOTE.text(language))) and hasAnyAncestor(hasTestTag("info-dialog"))).assertExists()
                    onNodeWithTag("info-close").performSemanticsAction(SemanticsActions.OnClick); waitForIdle()
                    onNodeWithTag("shorts-save-state-0").assertDoesNotExist()
                    onNodeWithTag("shorts-save-0").performScrollTo().performSemanticsAction(SemanticsActions.OnClick); waitForIdle()
                    assertEquals(1, queue.jobs.size, where)
                    assertEquals(ShortClip.task("source/movie.mp4", clips[0].startMs, clips[0].endMs), queue.jobs[0].mediaTask, where)
                    assertEquals(h.dir, queue.jobs[0].workDir, where)
                    onNodeWithTag("shorts-save-0").assertDoesNotExist()
                    assertEquals(My.breakSyllables(UiText.SHORTS_SAVING.text(language, "p" to 0)), text("shorts-save-state-0"), where)
                    queue.states.getValue("r0").value = RenderState.Running(0.5, 2.0); waitForIdle()
                    assertEquals(My.breakSyllables(UiText.SHORTS_SAVING.text(language, "p" to 50)), text("shorts-save-state-0"), where)
                    val out = ShortClip.output("source/movie.mp4", clips[0].startMs, clips[0].endMs)
                    queue.states.getValue("r0").value = RenderState.Done("${h.dir}/$out", 900, clips[0].durationMs, null); waitForIdle()
                    assertEquals(UiText.SHORTS_SAVED.text(language, "file" to out), text("shorts-save-state-0"), where)
                    // The second clip fails: why, in amber, and Save clip again.
                    onNodeWithTag("shorts-save-1").performScrollTo().performSemanticsAction(SemanticsActions.OnClick); waitForIdle()
                    queue.states.getValue("r1").value = RenderState.Failed("ffmpeg failed (exit 1)"); waitForIdle()
                    assertEquals(My.breakSyllables(UiText.SHORTS_SAVE_FAILED.text(language, "detail" to "ffmpeg failed (exit 1)")),
                        text("shorts-save-state-1"), where)
                    onNodeWithTag("shorts-save-1").assertIsEnabled()
                    assertEquals(emptyList(), textFitProblems(width, font, minNodes = 4), where)
                } finally { scope.cancel() }
            }
    }
}
