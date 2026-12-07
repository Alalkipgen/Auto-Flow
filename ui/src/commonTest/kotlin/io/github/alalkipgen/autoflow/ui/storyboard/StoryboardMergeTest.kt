package io.github.alalkipgen.autoflow.ui.storyboard

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.JsonSchema
import io.github.alalkipgen.autoflow.ai.TextProvider
import io.github.alalkipgen.autoflow.ai.fake.FakeTextProvider
import io.github.alalkipgen.autoflow.ai.storyboard.StoryboardGenerator
import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.model.Mode
import io.github.alalkipgen.autoflow.core.model.ProjectSettings
import io.github.alalkipgen.autoflow.core.model.SceneLang
import io.github.alalkipgen.autoflow.core.model.ShotSpec
import io.github.alalkipgen.autoflow.core.model.StoryboardVersion
import io.github.alalkipgen.autoflow.core.store.ProjectStore
import io.github.alalkipgen.autoflow.ui.projects.CurrentProject
import io.github.alalkipgen.autoflow.ui.projects.OpenProject
import io.github.alalkipgen.autoflow.ui.projects.ProjectIndex
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonElement

/** The fake, but the [pauseAt]th call waits until the test has made its edit. */
private class PausingText(private val fake: TextProvider = FakeTextProvider()) : TextProvider {
    var calls = 0
    var pauseAt = 0
    var asked = CompletableDeferred<Unit>()
    var answer = CompletableDeferred<Unit>()
    override suspend fun json(prompt: String, schema: JsonSchema, system: String?): AiResult<JsonElement> {
        if (++calls == pauseAt) { asked.complete(Unit); answer.await() }
        return fake.json(prompt, schema, system)
    }
}

/** Edits made while the AI is writing stay: a shot the user changed keeps theirs, everything else they did is kept too. */
class StoryboardMergeTest {
    private val fs = InMemoryFileSystem()
    private val store = ProjectStore(fs)
    private val current = CurrentProject()
    private val session = ProjectSession(fs, store, ProjectIndex(fs, "/h/projects.json"), current)
    private val text = PausingText()
    private val service = StoryboardService(session, StoryboardGenerator(text))
    private val dir = "/p/Rain.autoflow"
    private val lyrics = "မိုးတွေရွာနေတယ်\nမင်းကိုသတိရတယ်\nပြန်လာခဲ့ပါ"

    private val project get() = current.state.value!!.project

    private fun open(sceneLang: SceneLang = SceneLang.BURMESE) {
        val settings = ProjectSettings(durationMs = 24_000, clipMs = 8_000, sceneLang = sceneLang)
        current.set(OpenProject(dir, (store.create(dir, "Rain", Mode.MUSIC_VIDEO, settings) as CoreResult.Ok).value))
        session.writeLyrics(lyrics)
    }

    private fun spec(number: Int): ShotSpec = service.spec(project.shots.first { it.number == number })!!

    private fun edit(number: Int, scene: String) = assertEquals(StoryboardResult.Done, service.editSpec(number, spec(number).copy(sceneMy = scene)))

    private fun saveMood(mood: String) = assertTrue(session.save(project.copy(settings = project.settings.copy(mood = mood))) is CoreResult.Ok)

    /** Runs [action] and makes [meanwhile] while its [request]th AI request waits. */
    private suspend fun TestScope.whileWriting(meanwhile: () -> Unit, request: Int = 1,
        action: suspend StoryboardService.() -> StoryboardResult): StoryboardResult {
        text.pauseAt = text.calls + request
        text.asked = CompletableDeferred()
        text.answer = CompletableDeferred()
        val result = async { service.action() }
        text.asked.await()
        meanwhile()
        text.answer.complete(Unit)
        return result.await()
    }

    @Test
    fun englishPromptsKeepTheShotEditedMeanwhile() = runTest {
        open()
        assertEquals(StoryboardResult.Done, service.writeItMyself())
        val result = whileWriting({ edit(2, "ညမှာ မိုးရွာတယ်"); saveMood("blue") }) { englishPrompt() }
        assertEquals(StoryboardResult.KeptEdits(listOf(2)), result)
        assertEquals("ညမှာ မိုးရွာတယ်", spec(2).sceneMy)
        assertTrue(spec(2).subjectEn.isBlank(), "the AI's take of shot 2 is not used")
        assertTrue(spec(1).subjectEn.isNotBlank() && spec(3).subjectEn.isNotBlank(), "shots 1 and 3 get theirs")
        assertEquals("blue", project.settings.mood, "a settings change made meanwhile stays")
        assertEquals(project, (store.open(dir) as CoreResult.Ok).value)
    }

    @Test
    fun aNewTakeKeepsTheUsersEditOfThatShotAndEverythingElse() = runTest {
        open()
        assertEquals(StoryboardResult.Done, service.generateAll())
        val kept = whileWriting({ edit(1, "ကိုယ့်ပြကွက်") }) { regenerateShot(1) }
        assertEquals(StoryboardResult.KeptEdits(listOf(1)), kept)
        assertEquals("ကိုယ့်ပြကွက်", spec(1).sceneMy)

        val done = whileWriting({ edit(2, "ညနေခင်း"); service.approve(3); saveMood("warm") }) { regenerateShot(1) }
        assertEquals(StoryboardResult.Done, done)
        assertNotEquals("ကိုယ့်ပြကွက်", spec(1).sceneMy, "shot 1 gets the new take")
        assertEquals("ညနေခင်း", spec(2).sceneMy, "another shot's edit stays")
        assertTrue(project.shots.first { it.number == 3 }.approvals.storyboard, "an approval made meanwhile stays")
        assertEquals("warm", project.settings.mood)
    }

    @Test
    fun translateAndResyncKeepAShotEditedMeanwhile() = runTest {
        open(SceneLang.BOTH)
        assertEquals(StoryboardResult.Done, service.writeItMyself())
        edit(1, "မိုးရွာတယ်")
        val translated = whileWriting({ edit(1, "မိုးသည်းတယ်") }) { translateScene(1) }
        assertEquals(StoryboardResult.KeptEdits(listOf(1)), translated)
        assertEquals("မိုးသည်းတယ်", spec(1).sceneMy)
        assertTrue(spec(1).sceneAltMy.isBlank(), "the translation of the old scene is not used")

        assertEquals(StoryboardResult.Done, service.translateScene(1))
        edit(1, "မိုးတိတ်သွားပြီ")
        assertEquals(SceneLang.ENGLISH, spec(1).sceneOutOfDate)
        val alt = spec(1).sceneAltMy
        val resynced = whileWriting({ edit(1, "နေထွက်လာပြီ") }) { resyncScene(1) }
        assertEquals(StoryboardResult.KeptEdits(listOf(1)), resynced)
        assertEquals("နေထွက်လာပြီ", spec(1).sceneMy)
        assertEquals(alt, spec(1).sceneAltMy)
        assertEquals(SceneLang.ENGLISH, spec(1).sceneOutOfDate, "still out of date: the user's scene was not translated")
    }

    @Test
    fun addScenesFillsTheOtherShotsAndKeepsTheEditedOne() = runTest {
        open()
        assertEquals(StoryboardResult.Done, service.generateAll())
        val result = whileWriting({ edit(2, "ကိုယ်တိုင်ရေးတယ်") }) { addScenes(SceneLang.BOTH) }
        assertEquals(StoryboardResult.KeptEdits(listOf(2)), result)
        assertEquals(SceneLang.BOTH, project.settings.sceneLang)
        assertEquals("ကိုယ်တိုင်ရေးတယ်", spec(2).sceneMy)
        assertTrue(spec(2).sceneAltMy.isBlank())
        assertTrue(spec(1).sceneAltMy.isNotBlank() && spec(3).sceneAltMy.isNotBlank())
    }

    @Test
    fun rewritingForNewLyricsKeepsTheShotEditedMeanwhile() = runTest {
        open()
        assertEquals(StoryboardResult.Done, service.generateAll())
        session.writeLyrics("$lyrics\nမိုးတိတ်သွားပြီ")
        val affected = service.lyricsChange()!!.affected
        val n = affected.first()
        val other = project.shots.first { it.number !in affected }.number
        val result = whileWriting({ edit(n, "ကိုယ့်ပြကွက်"); edit(other, "တခြားပြကွက်") }) { applyLyricsChange(setOf(n)) }
        assertEquals(StoryboardResult.KeptEdits(listOf(n)), result)
        assertEquals(2, project.storyboards.size, "the new version is made")
        assertEquals("ကိုယ့်ပြကွက်", spec(n).sceneMy)
        assertEquals("တခြားပြကွက်", spec(other).sceneMy, "an edit of a shot the change does not touch stays too")
        val version = (session.readJson(project.currentStoryboard!!, StoryboardVersion.serializer()) as CoreResult.Ok).value
        assertEquals("ကိုယ့်ပြကွက်", version.shots.first { it.number == n }.spec.sceneMy, "the new version holds the user's scene")
    }

    @Test
    fun aWholeNewStoryboardIsNotSavedOverShotsChangedMeanwhile() = runTest {
        open()
        assertEquals(StoryboardResult.Done, service.generateAll())
        val versions = project.storyboards
        val regenerated = whileWriting({ edit(1, "ကိုယ့်ပြကွက်") }, request = 2) { generateAll() }
        assertEquals(StoryboardService.projectChanged, regenerated)
        assertEquals("ကိုယ့်ပြကွက်", spec(1).sceneMy)
        assertEquals(versions, project.storyboards, "no new version")

        val fromOutline = whileWriting({ service.approve(2) }) { writeFromOutline() }
        assertEquals(StoryboardService.projectChanged, fromOutline)
        assertTrue(project.shots.first { it.number == 2 }.approvals.storyboard)

        val settingsOnly = whileWriting({ saveMood("blue") }) { writeFromOutline() }
        assertEquals(StoryboardResult.Done, settingsOnly)
        assertEquals("blue", project.settings.mood, "a settings change made meanwhile stays")
        assertEquals(project, (store.open(dir) as CoreResult.Ok).value)
    }
}
