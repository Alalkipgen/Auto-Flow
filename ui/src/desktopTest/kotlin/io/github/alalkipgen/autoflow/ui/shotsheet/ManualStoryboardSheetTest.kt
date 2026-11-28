package io.github.alalkipgen.autoflow.ui.shotsheet

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import io.github.alalkipgen.autoflow.ai.fake.FakeTextProvider
import io.github.alalkipgen.autoflow.ai.storyboard.StoryboardGenerator
import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.model.Mode
import io.github.alalkipgen.autoflow.core.model.ProjectSettings
import io.github.alalkipgen.autoflow.core.store.ProjectStore
import io.github.alalkipgen.autoflow.platform.PlatformResult
import io.github.alalkipgen.autoflow.ui.handoff.FlowHandoffModel
import io.github.alalkipgen.autoflow.ui.projects.CurrentProject
import io.github.alalkipgen.autoflow.ui.projects.OpenProject
import io.github.alalkipgen.autoflow.ui.projects.ProjectIndex
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import io.github.alalkipgen.autoflow.ui.references.ReferencesModel
import io.github.alalkipgen.autoflow.ui.settings.FakePicker
import io.github.alalkipgen.autoflow.ui.shots.ShotsModel
import io.github.alalkipgen.autoflow.ui.storyboard.JobState
import io.github.alalkipgen.autoflow.ui.storyboard.StoryboardJobs
import io.github.alalkipgen.autoflow.ui.storyboard.StoryboardModel
import io.github.alalkipgen.autoflow.ui.storyboard.StoryboardService
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers

/** P10-4 (D-115): "✎ Write it myself" from the Shot sheet's empty state — empty shots, lyrics attached (estimated), no AI. */
@OptIn(ExperimentalTestApi::class)
class ManualStoryboardSheetTest {
    private val fs = InMemoryFileSystem()
    private val store = ProjectStore(fs)
    private val current = CurrentProject()
    private val session = ProjectSession(fs, store, ProjectIndex(fs, "/h/projects.json"), current)
    private val service = StoryboardService(session, StoryboardGenerator(FakeTextProvider()))
    private val jobs = StoryboardJobs(service, CoroutineScope(Dispatchers.Unconfined))
    private val storyboard = StoryboardModel(session, service, jobs)
    private val refs = ReferencesModel(session, { PlatformResult.Ok(Unit) }, { PlatformResult.Ok(Unit) }, FakePicker())
    private val handoff = FlowHandoffModel(session, { PlatformResult.Ok(Unit) }, { PlatformResult.Ok(Unit) }, FakePicker(),
        nowMs = { 1_794_477_600_000L })
    private val dir = "/p/Rain.autoflow"
    private val project get() = current.state.value!!.project

    @Test
    fun writeItMyselfFromTheEmptyState() = runDesktopComposeUiTest(width = 1100, height = 1400) {
        val p = (store.create(dir, "Rain", Mode.MUSIC_VIDEO, ProjectSettings(durationMs = 16_000, clipMs = 8_000)) as CoreResult.Ok).value
        current.set(OpenProject(dir, p))
        session.writeLyrics("မိုးတွေရွာနေတယ်\nမင်းကိုသတိရတယ်")
        setContent {
            ShotSheetScreen(storyboard, jobs, ShotsModel(session), refs, handoff, readBytes = { runCatching { fs.read(it) }.getOrNull() },
                windowWidthDp = 1100f, onGoToInput = {})
        }
        onNodeWithTag("shot-sheet-write-myself").performClick()
        waitForIdle()
        assertEquals(2, project.shots.size)
        assertEquals(listOf("မိုးတွေရွာနေတယ်", "မင်းကိုသတိရတယ်"), project.shots.map { it.lyricsMy })
        assertEquals(JobState(), jobs.state.value.copy(last = null), "no AI run")
        onNodeWithTag("shot-sheet-empty").assertDoesNotExist()
        onNodeWithTag("sheet-lyrics-estimated").assertExists()
        // An empty scene can be saved (Save is enabled with nothing written).
        onNodeWithTag("sheet-story-edit").performScrollTo().performClick()
        waitForIdle()
        onNodeWithTag("sheet-story-save").performScrollTo().performClick()
        waitForIdle()
        onNodeWithTag("sheet-story-form").assertDoesNotExist()
        assertTrue(service.spec(project.shots[0])!!.sceneMy.isBlank())
    }

    /**
     * P10-4 done-when: with fake providers and no API key, Input → Shot sheet → clip prompt — write it myself, write the
     * scene, the missing English prompt is flagged in the Prompt step, "✨ English prompt", approve, compile.
     */
    @Test
    fun inputToShotSheetToClipPromptWithoutAnalysis() = runDesktopComposeUiTest(width = 1100, height = 1400) {
        val p = (store.create(dir, "Rain", Mode.MUSIC_VIDEO, ProjectSettings(durationMs = 16_000, clipMs = 8_000)) as CoreResult.Ok).value
        current.set(OpenProject(dir, p))
        session.writeLyrics("မိုးတွေရွာနေတယ်\nမင်းကိုသတိရတယ်")
        var onSheet by androidx.compose.runtime.mutableStateOf(false)
        val input = io.github.alalkipgen.autoflow.ui.input.InputModel(session, jobs)
        setContent {
            if (!onSheet) io.github.alalkipgen.autoflow.ui.input.InputScreen(input, jobs, onGenerated = { onSheet = true })
            else ShotSheetScreen(storyboard, jobs, ShotsModel(session), refs, handoff, readBytes = { runCatching { fs.read(it) }.getOrNull() },
                windowWidthDp = 1100f, onGoToInput = {})
        }
        onNodeWithTag("input-write-myself").performScrollTo().performClick()
        waitForIdle()
        assertTrue(onSheet)
        assertEquals(null, project.analysis)
        onNodeWithTag("sheet-english-all").assertExists()
        onNodeWithTag("sheet-prompt-no-english").performScrollTo().assertExists()
        onNodeWithTag("sheet-story-edit").performScrollTo().performClick()
        waitForIdle()
        onNode(androidx.compose.ui.test.hasSetTextAction() and androidx.compose.ui.test.hasAnyAncestor(androidx.compose.ui.test.hasTestTag("sheet-story-scene-my")))
            .performTextReplacement("ညမှာ မိုးရွာတယ်")
        onNodeWithTag("sheet-story-save").performScrollTo().performClick()
        waitForIdle()
        onNodeWithTag("sheet-prompt-english").performScrollTo().performClick()
        waitUntil(timeoutMillis = 10_000) { jobs.state.value.running == null && service.spec(project.shots[0])!!.subjectEn.isNotBlank() }
        waitForIdle()
        assertEquals("ညမှာ မိုးရွာတယ်", service.spec(project.shots[0])!!.sceneMy)
        onNodeWithTag("sheet-prompt-no-english").assertDoesNotExist()
        onNodeWithTag("sheet-story-approve").performScrollTo().performClick()
        waitForIdle()
        onNodeWithTag("sheet-prompt-compile").performScrollTo().performClick()
        waitForIdle()
        assertTrue(project.shots[0].promptIr != null, "the clip prompt is made")
        onNodeWithTag("sheet-prompt-text").assertExists()
    }
}
