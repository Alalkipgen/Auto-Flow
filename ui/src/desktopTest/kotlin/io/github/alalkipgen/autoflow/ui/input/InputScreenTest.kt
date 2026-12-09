package io.github.alalkipgen.autoflow.ui.input

import io.github.alalkipgen.autoflow.ui.i18n.*
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.click
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runComposeUiTest
import io.github.alalkipgen.autoflow.ai.fake.FakeTextProvider
import io.github.alalkipgen.autoflow.ai.storyboard.StoryboardGenerator
import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.model.Mode
import io.github.alalkipgen.autoflow.core.model.Project
import io.github.alalkipgen.autoflow.core.model.ProjectSettings
import io.github.alalkipgen.autoflow.core.model.Ratio
import io.github.alalkipgen.autoflow.core.store.ProjectStore
import io.github.alalkipgen.autoflow.ui.components.AfText
import io.github.alalkipgen.autoflow.ui.projects.CurrentProject
import io.github.alalkipgen.autoflow.ui.projects.OpenProject
import io.github.alalkipgen.autoflow.ui.projects.ProjectIndex
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import io.github.alalkipgen.autoflow.ui.storyboard.StoryboardJobs
import io.github.alalkipgen.autoflow.ui.storyboard.StoryboardService
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation

@OptIn(ExperimentalTestApi::class)
class InputScreenTest {
    private val fs = InMemoryFileSystem()
    private val store = ProjectStore(fs)
    private val current = CurrentProject()
    private val session = ProjectSession(fs, store, ProjectIndex(fs, "/h/projects.json"), current)
    private val dir = "/p/Rain.autoflow"

    /** Unconfined: the fake AI never suspends, so a job finishes inside the click. */
    private val jobs = StoryboardJobs(StoryboardService(session, StoryboardGenerator(FakeTextProvider())), CoroutineScope(Dispatchers.Unconfined))

    private fun open(settings: ProjectSettings = ProjectSettings()) {
        val p = (store.create(dir, "Rain", Mode.MUSIC_VIDEO, settings) as CoreResult.Ok).value
        current.set(OpenProject(dir, p))
    }

    private fun onDisk(): Project = (store.open(dir) as CoreResult.Ok).value

    @Test
    fun withoutAProjectItPointsToTheDashboard() = runComposeUiTest {
        setContent { InputScreen(InputModel(session, jobs), jobs, onGenerated = {}) }
        onNodeWithText(UiText.OPEN_PROJECT_FIRST.en).assertExists()
    }

    @Test
    fun fillTheFormConfirmAndGenerate() = runComposeUiTest {
        open()
        var generated = 0
        setContent { InputScreen(InputModel(session, jobs), jobs, onGenerated = { generated++ }) }
        onNodeWithText("Add the lyrics").assertExists()
        onNodeWithText(UiText.GENERATE_STORYBOARD.en).assertIsNotEnabled()

        onNodeWithContentDescription("Lyrics", substring = true).performTextInput("[Chorus]\nမိုးတွေရွာနေတယ်")
        onNodeWithContentDescription("Duration (m:ss)").performTextInput("0:30")
        onNodeWithText("Anime").performScrollTo().performClick()
        onNodeWithText("16:9").performScrollTo().performClick()
        waitForIdle()
        onNodeWithText("Add the lyrics").assertDoesNotExist()
        assertEquals(Ratio.R16_9, onDisk().settings.ratio, "chips save at once")
        assertEquals("Anime", onDisk().settings.videoStyle)

        onNodeWithText(UiText.GENERATE_STORYBOARD.en).performScrollTo().assertIsEnabled().performClick()
        onNodeWithText("about 4 shots of 8s", substring = true).assertExists()
        // The analysis and the storyboard request, as a ≈ range before anything is sent.
        onNodeWithTag("generate-cost").assertTextContains("· 2 requests", substring = true)
        onNodeWithText("Generate").performScrollTo().performClick()
        waitForIdle()
        assertEquals(1, generated)
        assertNotNull(onDisk().currentStoryboard)
        assertEquals(4, onDisk().shots.size)
    }

    /** "✎ Write it myself" needs no lyrics and no AI; with a storyboard it asks first (new version). */
    @Test
    fun writeItMyselfMakesEmptyShotsAndAsksBeforeANewVersion() = runComposeUiTest {
        open()
        var generated = 0
        setContent { InputScreen(InputModel(session, jobs), jobs, onGenerated = { generated++ }) }
        onNodeWithTag("input-write-myself").performScrollTo().assertIsNotEnabled()
        onNodeWithContentDescription("Duration (m:ss)").performTextInput("0:30")
        waitForIdle()
        onNodeWithText(UiText.GENERATE_STORYBOARD.en).assertIsNotEnabled()
        onNodeWithTag("input-write-myself").performScrollTo().assertIsEnabled().performClick()
        waitForIdle()
        assertEquals(1, generated)
        assertEquals(4, onDisk().shots.size)
        assertEquals(null, onDisk().analysis, "no AI analysis")
        onNodeWithTag("input-write-myself").performScrollTo().performClick()
        waitForIdle()
        onNodeWithTag("confirm-write-myself-back").performClick()
        waitForIdle()
        assertEquals(1, onDisk().storyboards.size, "Back changes nothing")
        onNodeWithContentDescription("Lyrics", substring = true).performTextInput("မိုးတွေရွာနေတယ်")
        onNodeWithTag("input-write-myself").performScrollTo().performClick()
        onNodeWithTag("confirm-write-myself-ok").performClick()
        waitForIdle()
        assertEquals(2, generated)
        assertEquals(2, onDisk().storyboards.size, "the old version is kept")
    }

    @Test
    fun aRunningJobLocksTheFormAndCanBeCancelled() = runComposeUiTest {
        open()
        jobs.run("Regenerating shot 2") { awaitCancellation() }
        setContent { InputScreen(InputModel(session, jobs), jobs, onGenerated = {}) }
        onNodeWithText(UiText.GENERATE_STORYBOARD.en).performScrollTo().assertIsNotEnabled()
        onNodeWithText("16:9").performScrollTo().performClick()
        assertEquals(Ratio.R9_16, onDisk().settings.ratio, "locked")
        runOnIdle { jobs.cancel() }
        waitForIdle()
        onNodeWithText(StoryboardJobs.CANCELLED.message).assertExists()
        onNodeWithText(UiText.GENERATE_STORYBOARD.en).assertExists()
    }

    /** The trash button asks first; Cancel keeps the character, Remove removes it. */
    @Test
    fun removingACharacterAsksFirst() = runComposeUiTest {
        open()
        val model = InputModel(session, jobs)
        model.addCharacter(); model.setCharacterToken(0, "HERO"); model.setCharacterName(0, "Maung")
        setContent { InputScreen(model, jobs, onGenerated = {}) }
        onNodeWithContentDescription("Remove Maung").performScrollTo().performClick()
        onNodeWithTag("confirm-remove-character").assertExists()
        onNodeWithText("Remove “Maung”?").assertExists()
        onNodeWithText("Shots that use {{HERO}} lose this description", substring = true).assertExists()
        onNodeWithTag("character-remove-cancel").performClick()
        onNodeWithTag("confirm-remove-character").assertDoesNotExist()
        assertEquals(listOf("HERO"), model.state.value.characters.map { it.token }, "Cancel keeps it")
        onNodeWithContentDescription("Remove Maung").performScrollTo().performClick()
        onNodeWithTag("character-remove-confirm").performClick()
        onNodeWithTag("confirm-remove-character").assertDoesNotExist()
        assertEquals(emptyList(), model.state.value.characters, "Remove removes it")
        onNodeWithTag("character-0").assertDoesNotExist()
    }

    @Test
    fun suggestTimingsAsksFirst() = runComposeUiTest {
        open(ProjectSettings(durationMs = 30_000))
        fs.writeDurably("$dir/source/lyrics.txt", "One line\nSecond line".encodeToByteArray())
        fs.writeDurably("$dir/source/song.mp3", byteArrayOf(1, 2, 3))
        val model = InputModel(session, jobs)
        setContent { InputScreen(model, jobs, onGenerated = {}) }
        onNodeWithText(UiText.LYRICS_NOT_SYNCED.en).performScrollTo().assertIsDisplayed()
        onNodeWithText(UiText.SUGGEST_TIMINGS.en).performScrollTo().performClick()
        onNodeWithTag("confirm-suggest-timings").assertExists()
        onNodeWithText(UiText.SUGGEST_TIMINGS_CONFIRM.en).assertExists()
        onNodeWithTag("suggest-timings-cost").assertTextContains("· 1 requests", substring = true)
        onNodeWithTag("confirm-suggest-timings-back").performClick()
        onNodeWithTag("confirm-suggest-timings").assertDoesNotExist()
        assertEquals(null, jobs.state.value.gemini, "Back sends nothing")
        onNodeWithText(UiText.SUGGEST_TIMINGS.en).performScrollTo().performClick()
        onNodeWithTag("confirm-suggest-timings-send").assertIsEnabled()
    }

    /** The optional MV idea and Avoid are saved with the draft. */
    @Test
    fun mvIdeaAndAvoidAreSaved() = runComposeUiTest {
        open()
        var shown by mutableStateOf(true)
        setContent { if (shown) InputScreen(InputModel(session, jobs), jobs, onGenerated = {}) else AfText("elsewhere") }
        onNodeWithContentDescription("MV idea", substring = true).performScrollTo().performTextInput("a girl waits for a bus")
        onNodeWithContentDescription("Avoid", substring = true).performScrollTo().performTextInput("crying")
        shown = false
        waitForIdle()
        assertEquals("a girl waits for a bus", onDisk().settings.mvIdea)
        assertEquals("crying", onDisk().settings.avoid)
    }

    @Test
    fun leavingTheScreenSavesTheDraft() = runComposeUiTest {
        open()
        var shown by mutableStateOf(true)
        setContent { if (shown) InputScreen(InputModel(session, jobs), jobs, onGenerated = {}) else AfText("elsewhere") }
        onNodeWithContentDescription("Mood", substring = true).performTextInput("nostalgic")
        assertEquals("", onDisk().settings.mood)
        shown = false
        waitForIdle()
        assertEquals("nostalgic", onDisk().settings.mood)
    }
    @Test
    fun burmeseControlsKeepEnglishPromptValuesAndBurmeseLyrics() = runDesktopComposeUiTest(width = 412, height = 760) {
        open()
        setContent { CompositionLocalProvider(LocalUiLanguage provides UiLanguage.BURMESE) {
            InputScreen(InputModel(session, jobs), jobs, onGenerated = {})
        } }
        onNodeWithContentDescription(UiText.LYRICS_HINT.my!!).performTextInput("မိုးတွေရွာနေတယ်")
        onNodeWithText(UiText.STYLE_CINEMATIC.my!!).performScrollTo().assertIsDisplayed().performMouseInput { click() }
        waitForIdle()
        assertEquals("Cinematic", onDisk().settings.videoStyle, "only the display label is translated")
        assertEquals("မိုးတွေရွာနေတယ်", session.readLyrics())
        onNodeWithText(UiText.MODE_MIXED.my!!).performScrollTo().assertIsDisplayed().performMouseInput { click() }
        waitForIdle()
        assertEquals(io.github.alalkipgen.autoflow.core.model.StoryboardMode.MIXED, onDisk().settings.storyboardMode)
        onNodeWithText(UiText.GENERATE_STORYBOARD.my!!).performScrollTo().assertIsDisplayed().assertIsNotEnabled()
        assertEquals("Rain", onDisk().name)
    }

}
