package io.github.alalkipgen.autoflow.ui.shotsheet

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performScrollTo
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
import kotlinx.coroutines.runBlocking

/** The collapsed story outline on the Shot sheet — edited without AI, then "Write shots from the outline" asks first. */
@OptIn(ExperimentalTestApi::class)
class OutlineSheetTest {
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

    private fun sheet() = @androidx.compose.runtime.Composable {
        ShotSheetScreen(storyboard, jobs, ShotsModel(session), refs, handoff, readBytes = { runCatching { fs.read(it) }.getOrNull() },
            windowWidthDp = 1100f, onGoToInput = {})
    }

    @Test
    fun outlineIsCollapsedEditableAndWritesANewVersionAfterAsking() = runDesktopComposeUiTest(width = 1100, height = 1400) {
        val p = (store.create(dir, "Rain", Mode.MUSIC_VIDEO, ProjectSettings(durationMs = 16_000, clipMs = 8_000)) as CoreResult.Ok).value
        current.set(OpenProject(dir, p))
        session.writeLyrics("မိုးတွေရွာနေတယ်\nမင်းကိုသတိရတယ်")
        runBlocking { service.generateAll() }
        setContent { sheet()() }
        onNodeWithTag("sheet-outline").performScrollTo().assertExists()
        onNodeWithTag("sheet-outline-text").assertDoesNotExist()
        onNodeWithTag("sheet-outline").performClick()
        waitForIdle()
        onNodeWithTag("sheet-outline-text").performScrollTo()
        onNode(androidx.compose.ui.test.hasSetTextAction() and androidx.compose.ui.test.hasAnyAncestor(androidx.compose.ui.test.hasTestTag("sheet-outline-text")))
            .performTextReplacement("မှတ်တိုင်မှာ စောင့်တယ်\nကားပေါ်တက်တယ်")
        waitForIdle()
        onNodeWithTag("sheet-outline-save").performScrollTo().performClick()
        waitForIdle()
        assertEquals(listOf("မှတ်တိုင်မှာ စောင့်တယ်", "ကားပေါ်တက်တယ်"), service.outline())
        assertEquals(1, project.storyboards.size, "saving the outline writes no shots")
        onNodeWithTag("sheet-outline-write").performScrollTo().performClick()
        waitForIdle()
        onNodeWithTag("confirm-regenerate-all").assertExists()
        // From the saved outline: the storyboard request only, no new analysis.
        onNodeWithTag("regenerate-all-cost").assertTextContains("· 1 requests", substring = true)
        assertEquals(JobState(), jobs.state.value, "asking starts nothing")
        onNodeWithTag("confirm-regenerate-all-ok").performClick()
        waitUntil(timeoutMillis = 10_000) { jobs.state.value.running == null && project.storyboards.size == 2 }
        assertEquals(listOf("မှတ်တိုင်မှာ စောင့်တယ်", "ကားပေါ်တက်တယ်"), service.outline(), "the outline is kept")
    }
}
