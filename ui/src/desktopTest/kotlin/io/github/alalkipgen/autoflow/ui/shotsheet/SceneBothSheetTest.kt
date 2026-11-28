package io.github.alalkipgen.autoflow.ui.shotsheet

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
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
import io.github.alalkipgen.autoflow.core.model.SceneLang
import io.github.alalkipgen.autoflow.core.model.SceneText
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
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

/**
 * P10-2b (D-114): scene language Both on the Shot sheet — the "✨ Add … scenes" confirm card (nothing runs before Add),
 * the MY / EN / Both display toggle (no AI), both scene fields in the edit form, out of date and "✨ Re-sync".
 */
@OptIn(ExperimentalTestApi::class)
class SceneBothSheetTest {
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

    /** A Burmese storyboard (Burmese scenes only), then the project switched to Both as on the Input chips. */
    private fun openBurmeseThenBoth() {
        val p = (store.create(dir, "Rain", Mode.MUSIC_VIDEO, ProjectSettings(durationMs = 16_000, clipMs = 8_000)) as CoreResult.Ok).value
        current.set(OpenProject(dir, p))
        session.writeLyrics("မိုးတွေရွာနေတယ်\nမင်းကိုသတိရတယ်")
        runBlocking { service.generateAll() }
        session.update(dir, project.id) { it.copy(settings = it.settings.copy(sceneLang = SceneLang.BOTH)) }
    }

    private fun spec(i: Int) = service.spec(project.shots[i])!!

    private fun androidx.compose.ui.test.ComposeUiTest.waitForJob() =
        waitUntil(timeoutMillis = 10_000) { jobs.state.value.running == null && jobs.state.value.last != null }

    private fun sheet() = @androidx.compose.runtime.Composable {
        ShotSheetScreen(storyboard, jobs, ShotsModel(session), refs, handoff, readBytes = { runCatching { fs.read(it) }.getOrNull() },
            windowWidthDp = 1100f, onGoToInput = {})
    }

    @Test
    fun addScenesAsksFirstThenFillsOnlyTheMissingLanguage() = runDesktopComposeUiTest(width = 1100, height = 1400) {
        openBurmeseThenBoth()
        val bytes = fs.read("$dir/project.json")
        setContent { sheet()() }
        onNodeWithTag("sheet-add-scenes").performScrollTo().assertExists()
        onNodeWithTag("sheet-add-scenes-later").performClick()
        waitForIdle()
        onNodeWithTag("sheet-add-scenes").assertDoesNotExist()
        assertEquals(JobState(), jobs.state.value, "Not now starts no AI request")
        assertTrue(bytes.contentEquals(fs.read("$dir/project.json")), "Not now never writes the project")
        assertTrue(project.shots.indices.all { spec(it).sceneAltMy.isBlank() })
    }

    @Test
    fun bothScenesToggleEditOutOfDateAndResync() = runDesktopComposeUiTest(width = 1100, height = 1400) {
        openBurmeseThenBoth()
        val burmese = project.shots.indices.map { spec(it).sceneMy }
        setContent { sheet()() }
        onNodeWithTag("sheet-add-scenes-ok").performScrollTo().performClick()
        waitForJob()
        waitForIdle()
        onNodeWithTag("sheet-add-scenes").assertDoesNotExist()
        assertEquals(burmese, project.shots.indices.map { spec(it).sceneMy }, "the Burmese scenes are untouched")
        assertTrue(project.shots.indices.all { spec(it).sceneAltMy.isNotBlank() })

        // Burmese lyrics: the Burmese scene first, the English one below; the toggle only hides (no AI, nothing saved).
        onNodeWithTag("sheet-scene-my").assertExists()
        onNodeWithTag("sheet-scene-en").assertExists()
        val bytes = fs.read("$dir/project.json")
        onNodeWithTag("sheet-scene-view-english").performScrollTo().performClick()
        waitForIdle()
        onNodeWithTag("sheet-scene-my").assertDoesNotExist()
        onNodeWithTag("sheet-scene-en").assertExists()
        onNodeWithTag("sheet-scene-view-both").performScrollTo().performClick()
        waitForIdle()
        onNodeWithTag("sheet-scene-my").assertExists()
        assertTrue(bytes.contentEquals(fs.read("$dir/project.json")), "the display toggle never writes the project")

        // Edit: both fields; changing the Burmese one marks the English one out of date; Re-sync = that shot only.
        val other = project.shots[1].spec
        onNodeWithTag("sheet-story-edit").performScrollTo().performClick()
        waitForIdle()
        onNodeWithTag("sheet-story-scene-en").assertExists()
        onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag("sheet-story-scene-my"))).performTextReplacement("ညမှာ မိုးရွာတယ်")
        onNodeWithTag("sheet-story-save").performScrollTo().performClick()
        waitForIdle()
        assertEquals("ညမှာ မိုးရွာတယ်", spec(0).sceneMy)
        assertEquals(SceneLang.ENGLISH, spec(0).sceneOutOfDate)
        onNodeWithTag("sheet-scene-out-of-date").assertExists()
        onNodeWithTag("sheet-scene-resync").performScrollTo().performClick()
        waitUntil(timeoutMillis = 10_000) { jobs.state.value.running == null && spec(0).sceneOutOfDate == null }
        waitForIdle()
        assertNull(spec(0).sceneOutOfDate)
        assertEquals("ညမှာ မိုးရွာတယ်", spec(0).sceneMy, "Re-sync rewrites only the out-of-date scene")
        assertTrue(SceneText.of(spec(0), SceneLang.ENGLISH).isNotBlank())
        onNodeWithTag("sheet-scene-out-of-date").assertDoesNotExist()
        assertEquals(other, project.shots[1].spec, "that shot only")
    }
}
