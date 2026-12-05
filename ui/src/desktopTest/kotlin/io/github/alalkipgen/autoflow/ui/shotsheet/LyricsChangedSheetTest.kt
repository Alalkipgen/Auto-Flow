package io.github.alalkipgen.autoflow.ui.shotsheet

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onNodeWithTag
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

/** The "Lyrics changed" banner on the Shot sheet — three choices, nothing runs on its own. */
@OptIn(ExperimentalTestApi::class)
class LyricsChangedSheetTest {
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
    fun lyricsChangedBannerAsksAndCaptionsOnlyClearsIt() = runDesktopComposeUiTest(width = 1100, height = 1400) {
        val p = (store.create(dir, "Rain", Mode.MUSIC_VIDEO, ProjectSettings(durationMs = 16_000, clipMs = 8_000)) as CoreResult.Ok).value
        current.set(OpenProject(dir, p))
        session.writeLyrics("မိုးတွေရွာနေတယ်\nမင်းကိုသတိရတယ်")
        runBlocking { service.generateAll() }
        val holder = project.shots.first { it.lyricsMy.contains("မင်းကိုသတိရတယ်") }.number
        val expected = project.shots.first { it.number == holder }.lyricsMy.replace("မင်းကိုသတိရတယ်", "မင်းကို အမြဲသတိရတယ်")
        service.approve(holder)
        session.writeLyrics("မိုးတွေရွာနေတယ်\nမင်းကို အမြဲသတိရတယ်")
        setContent { sheet()() }
        onNodeWithTag("lyrics-changed").performScrollTo().assertExists()
        val bytes = fs.read("$dir/project.json")
        onNodeWithTag("lyrics-rewrite").performScrollTo().performClick()
        waitForIdle()
        onNodeWithTag("confirm-lyrics-rewrite").assertExists()
        onNodeWithTag("lyrics-rewrite-shot-$holder").assertExists()
        // Picking the kept shot makes a request, and its ≈ cost shows before anything is sent.
        onNodeWithTag("lyrics-rewrite-shot-$holder").performClick()
        waitForIdle()
        onNodeWithTag("lyrics-rewrite-cost").assertTextContains("· 1 requests", substring = true)
        onNodeWithTag("confirm-lyrics-rewrite-back").performClick()
        waitForIdle()
        onNodeWithTag("lyrics-new-version").performScrollTo().performClick()
        waitForIdle()
        onNodeWithTag("confirm-regenerate-all").assertExists()
        onNodeWithTag("confirm-regenerate-all-back").performClick()
        waitForIdle()
        assertEquals(JobState(), jobs.state.value, "asking starts nothing")
        assertTrue(bytes.contentEquals(fs.read("$dir/project.json")), "nothing is written before a choice")
        onNodeWithTag("lyrics-captions-only").performScrollTo().performClick()
        waitUntil(timeoutMillis = 10_000) { jobs.state.value.running == null && project.storyboards.size == 2 }
        waitForIdle()
        onNodeWithTag("lyrics-changed").assertDoesNotExist()
        assertEquals(expected, project.shots.first { it.number == holder }.lyricsMy)
        assertTrue(project.shots.first { it.number == holder }.approvals.storyboard)
    }
}
