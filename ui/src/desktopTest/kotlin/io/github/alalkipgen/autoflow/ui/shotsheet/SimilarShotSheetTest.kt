package io.github.alalkipgen.autoflow.ui.shotsheet

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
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

/** P10-8 (D-119): "Similar to #02" on the Shot sheet — a hint without AI; Rewrite this shot asks first, nothing changes on its own. */
@OptIn(ExperimentalTestApi::class)
class SimilarShotSheetTest {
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
    fun aRepeatedShotShowsAHintAndRewriteAsksFirst() = runDesktopComposeUiTest(width = 1100, height = 1400) {
        val p = (store.create(dir, "Rain", Mode.MUSIC_VIDEO, ProjectSettings(durationMs = 24_000, clipMs = 8_000)) as CoreResult.Ok).value
        current.set(OpenProject(dir, p))
        session.writeLyrics("မိုးတွေရွာနေတယ်\nမင်းကိုသတိရတယ်")
        runBlocking { service.generateAll() }
        val first = service.spec(project.shots[0])!!.copy(subjectEn = "a woman", actionEn = "walks alone in the rain", settingEn = "neon street at night")
        service.editSpec(1, first)
        service.editSpec(2, service.spec(project.shots[1])!!.copy(subjectEn = "a woman", actionEn = "walking alone in rain", settingEn = "neon street, night"))
        service.editSpec(3, service.spec(project.shots[2])!!.copy(subjectEn = "a cat", actionEn = "sleeps", settingEn = "bedroom window"))
        setContent { sheet()() }
        onNodeWithTag("sheet-story-similar").performScrollTo().assertExists()
        onNodeWithText("Similar to #02").assertExists()
        val bytes = fs.read("$dir/project.json")
        onNodeWithTag("sheet-story-rewrite-similar").performScrollTo().performClick()
        waitForIdle()
        onNodeWithTag("confirm-new-take").assertExists()
        onNodeWithTag("confirm-new-take-back").performClick()
        waitForIdle()
        assertEquals(JobState(), jobs.state.value, "asking starts nothing")
        assertTrue(bytes.contentEquals(fs.read("$dir/project.json")), "a hint never changes the project")
    }
}
