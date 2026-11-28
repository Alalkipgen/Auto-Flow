package io.github.alalkipgen.autoflow.ui.storyboard

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.JsonSchema
import io.github.alalkipgen.autoflow.ai.TextProvider
import io.github.alalkipgen.autoflow.ai.fake.FakeTextProvider
import io.github.alalkipgen.autoflow.ai.storyboard.StoryboardGenerator
import io.github.alalkipgen.autoflow.ai.storyboard.StoryboardPrompts
import io.github.alalkipgen.autoflow.core.model.SceneLang
import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.model.Mode
import io.github.alalkipgen.autoflow.core.model.Project
import io.github.alalkipgen.autoflow.core.model.ProjectSettings
import io.github.alalkipgen.autoflow.core.store.ProjectStore
import io.github.alalkipgen.autoflow.core.workflow.Blocker
import io.github.alalkipgen.autoflow.core.workflow.Stale
import io.github.alalkipgen.autoflow.ui.projects.CurrentProject
import io.github.alalkipgen.autoflow.ui.projects.OpenProject
import io.github.alalkipgen.autoflow.ui.projects.ProjectIndex
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonElement

/** Delegates to the fake, but [failing] makes every call fail like a 503 that outlasted the retries. */
private class SwitchableText(private val fake: TextProvider = FakeTextProvider()) : TextProvider {
    var failing = false
    val prompts = mutableListOf<String>()
    override suspend fun json(prompt: String, schema: JsonSchema, system: String?): AiResult<JsonElement> =
        if (failing) AiResult.Failed("http_503", "Model overloaded") else fake.json(prompt, schema, system).also { prompts += prompt }
}

class StoryboardServiceTest {
    private val fs = InMemoryFileSystem()
    private val store = ProjectStore(fs)
    private val current = CurrentProject()
    private val session = ProjectSession(fs, store, ProjectIndex(fs, "/h/projects.json"), current)
    private val text = SwitchableText()
    private val service = StoryboardService(session, StoryboardGenerator(text))
    private val dir = "/p/Rain.autoflow"

    private fun open(settings: ProjectSettings = ProjectSettings(durationMs = 30_000, clipMs = 8_000)): Project {
        val p = (store.create(dir, "Rain", Mode.MUSIC_VIDEO, settings) as CoreResult.Ok).value
        current.set(OpenProject(dir, p))
        return p
    }

    private val project get() = current.state.value!!.project

    @Test
    fun generateAllWritesArtifactsShotsAndAVersion() = runTest {
        open()
        assertEquals(StoryboardResult.Blocked(listOf(Blocker.EMPTY_LYRICS)), service.generateAll())
        assertIs<CoreResult.Ok<Unit>>(session.writeLyrics("မိုးတွေရွာနေတယ်\nမင်းကိုသတိရတယ်"))

        assertEquals(StoryboardResult.Done, service.generateAll())
        val p = project
        assertEquals(listOf(0L, 8_000L, 16_000L, 24_000L), p.shots.map { it.startMs }, "30 s at 8 s; 6 s remainder is its own shot")
        assertNotNull(p.analysis)
        assertEquals(listOf(p.currentStoryboard!!), p.storyboards)
        p.shots.forEach { shot ->
            val spec = assertNotNull(service.spec(shot))
            assertEquals(shot.number, spec.shot)
            assertTrue(spec.sceneMy.isNotBlank())
            assertFalse(shot.approvals.storyboard)
            assertFalse(Stale.spec(p, shot, session.lookup()))
        }
        assertEquals(p, (store.open(dir) as CoreResult.Ok).value, "saved to disk")
    }

    /** P10-1 (D-113): English lyrics → English scenes asked for, the original lines as captions, the language kept. */
    @Test
    fun englishLyricsKeepTheirLinesAndTheSceneLanguageIsSaved() = runTest {
        val systems = mutableListOf<String?>()
        val fake = FakeTextProvider()
        val recording = object : TextProvider {
            override suspend fun json(prompt: String, schema: JsonSchema, system: String?): AiResult<JsonElement> {
                systems += system
                return fake.json(prompt, schema, system)
            }
        }
        val englishService = StoryboardService(session, StoryboardGenerator(recording))
        open()
        val lines = listOf("Rain falls on the city", "I still remember you", "So I sing")
        session.writeLyrics(lines.joinToString("\n"))
        assertEquals(StoryboardResult.Done, englishService.generateAll())
        assertEquals(SceneLang.BOTH, project.settings.sceneLang, "English song → Both (P10-2); saved for later regenerates")
        assertTrue(systems.all { it == StoryboardPrompts.systemBoth(SceneLang.ENGLISH) })
        assertTrue(project.shots.all { s -> service.spec(s)!!.let { it.sceneLang == SceneLang.ENGLISH && it.sceneAltMy.isNotBlank() } })
        val captions = project.shots.flatMap { it.lyricsMy.split('\n') }.filter { it.isNotEmpty() }
        assertTrue(captions.isNotEmpty() && captions.all { it in lines }, captions.toString())
        assertTrue(project.shots.none { s -> s.lyricsMy.any { it in '\u1000'..'\u109F' } }, "English captions only")
        systems.clear()
        assertEquals(StoryboardResult.Done, englishService.regenerateShot(1))
        assertTrue(systems.isNotEmpty() && systems.all { it == StoryboardPrompts.systemBoth(SceneLang.ENGLISH) }, "a regenerate keeps the language")
    }

    /** P10-2 (D-114): editing one scene marks the other out of date; "✨ Re-sync" rewrites only it, the prompt and approval stay. */
    @Test
    fun editMarksTheOtherSceneAndResyncFixesOnlyThatShot() = runTest {
        open(ProjectSettings(durationMs = 16_000, clipMs = 8_000, sceneLang = SceneLang.BOTH))
        session.writeLyrics("မိုးတွေရွာနေတယ်\nမင်းကိုသတိရတယ်")
        assertEquals(StoryboardResult.Done, service.generateAll())
        val shot = project.shots.first()
        val before = service.spec(shot)!!
        assertTrue(before.sceneAltMy.isNotBlank(), "Both: the second scene came in the same request")
        assertEquals(StoryboardResult.Done, service.editSpec(1, before.copy(sceneMy = "ညမှာ မိုးရွာတယ်")))
        val edited = service.spec(project.shots.first())!!
        assertEquals(SceneLang.ENGLISH, edited.sceneOutOfDate)
        val otherShot = project.shots[1].spec
        assertEquals(StoryboardResult.Done, service.approve(1))
        val approved = project.shots.first()
        assertEquals(StoryboardResult.Done, service.resyncScene(1))
        val synced = project.shots.first()
        val spec = service.spec(synced)!!
        assertEquals(null, spec.sceneOutOfDate)
        assertEquals("ညမှာ မိုးရွာတယ်", spec.sceneMy)
        assertTrue(synced.approvals.storyboard, "a scene-only change keeps the approval")
        assertEquals(edited.copy(sceneAltMy = spec.sceneAltMy, sceneOutOfDate = null), spec, "only the out-of-date scene changed")
        assertEquals(otherShot, project.shots[1].spec, "that shot only")
        assertNotEquals(approved.spec, synced.spec)
    }

    /** P10-4 (D-115): "✎ Write it myself" = empty shots with the original lyrics, no AI call, lyrics optional. */
    @Test
    fun writeItMyselfMakesEmptyShotsWithoutAi() = runTest {
        open()
        text.failing = true // any AI call would fail the action
        assertEquals(StoryboardResult.Done, service.writeItMyself(), "no lyrics needed")
        assertEquals(4, project.shots.size)
        assertTrue(project.shots.all { service.spec(it)!!.let { s -> s.sceneMy.isBlank() && s.subjectEn.isBlank() && s.lyricsMy.isBlank() } })
        assertEquals(null, project.analysis)
        session.writeLyrics("မိုးတွေရွာနေတယ်\nမင်းကိုသတိရတယ်")
        assertEquals(StoryboardResult.Done, service.writeItMyself())
        assertEquals(2, project.storyboards.size, "a new version; the old one is kept")
        val specs = project.shots.map { service.spec(it)!! }
        assertEquals(listOf("မိုးတွေရွာနေတယ်", "မင်းကိုသတိရတယ်"), specs.map { it.lyricsMy }.filter { it.isNotEmpty() })
        assertTrue(specs.filter { it.lyricsMy.isNotEmpty() }.all { it.lyricsEstimated }, "no sync = estimated")
        assertEquals(specs.map { it.lyricsMy }, project.shots.map { it.lyricsMy })
        assertEquals(SceneLang.BURMESE, project.settings.sceneLang)
        assertTrue(project.shots.none { it.approvals.storyboard })
    }

    /** P10-4 (D-115): "✨ English prompt" without an analysis keeps the hand-written scene and the original lyrics. */
    @Test
    fun englishPromptAndTranslateWorkOnAHandWrittenStoryboard() = runTest {
        open(ProjectSettings(durationMs = 16_000, clipMs = 8_000, sceneLang = SceneLang.BOTH))
        session.writeLyrics("မိုးတွေရွာနေတယ်\nမင်းကိုသတိရတယ်")
        assertEquals(StoryboardResult.Done, service.writeItMyself())
        assertEquals(2, service.missingEnglish())
        val first = project.shots[0]
        assertEquals(StoryboardResult.Done, service.editSpec(1, service.spec(first)!!.copy(sceneMy = "ညမှာ မိုးရွာတယ်")))
        assertEquals(StoryboardResult.Done, service.englishPrompt(listOf(1)))
        val spec = service.spec(project.shots[0])!!
        assertEquals("ညမှာ မိုးရွာတယ်", spec.sceneMy, "the user's scene stays")
        assertEquals("မိုးတွေရွာနေတယ်", spec.lyricsMy, "the original lyrics stay")
        assertTrue(spec.lyricsEstimated)
        assertTrue(spec.subjectEn.isNotBlank())
        assertEquals(1, service.missingEnglish())
        assertEquals(StoryboardResult.Done, service.translateScene(1))
        val translated = service.spec(project.shots[0])!!
        assertEquals("ညမှာ မိုးရွာတယ်", translated.sceneMy)
        assertTrue(translated.sceneAltMy.isNotBlank(), "Translate fills the other language")
        assertEquals(spec.subjectEn, translated.subjectEn)
        assertEquals(StoryboardResult.Done, service.englishPrompt())
        assertEquals(0, service.missingEnglish(), "all = every shot without English fields")
        assertEquals("မင်းကိုသတိရတယ်", service.spec(project.shots[1])!!.lyricsMy)
    }

    /** P10-5 (D-116): a lyric change = a banner; Captions only (no AI) makes a new version that keeps approvals and prompts. */
    @Test
    fun captionsOnlyFollowsTheNewLyricsWithoutAi() = runTest {
        open(ProjectSettings(durationMs = 16_000, clipMs = 8_000))
        session.writeLyrics("မိုးတွေရွာနေတယ်\nမင်းကိုသတိရတယ်")
        assertEquals(StoryboardResult.Done, service.generateAll())
        assertEquals(null, service.lyricsChange())
        val holder = project.shots.first { it.lyricsMy.contains("မင်းကိုသတိရတယ်") }.number
        val expected = project.shots.first { it.number == holder }.lyricsMy.replace("မင်းကိုသတိရတယ်", "မင်းကို အမြဲသတိရတယ်")
        assertEquals(StoryboardResult.Done, service.approve(holder))
        session.writeLyrics("မိုးတွေရွာနေတယ်\nမင်းကို အမြဲသတိရတယ်")
        val stale = assertNotNull(service.lyricsChange())
        assertEquals(1, stale.lines)
        assertEquals(listOf(holder), stale.affected)
        assertEquals(listOf(holder), stale.kept, "approved shots are kept by default")
        text.failing = true
        assertEquals(StoryboardResult.Done, service.applyLyricsChange())
        assertEquals(2, project.storyboards.size, "a new version; the old one stays")
        val shot = project.shots.first { it.number == holder }
        assertEquals(expected, shot.lyricsMy)
        assertTrue(shot.approvals.storyboard, "captions only keeps the approval")
        project.shots.forEach { assertFalse(Stale.spec(project, it, session.lookup()), "carried specs stay fresh") }
        assertEquals(null, service.lyricsChange())
    }

    /** P10-5: Rewrite affected shots = one request for the picked shots; the others keep their specs. */
    @Test
    fun rewriteAffectedShotsRewritesOnlyThePickedOnes() = runTest {
        open(ProjectSettings(durationMs = 16_000, clipMs = 8_000))
        session.writeLyrics("မိုးတွေရွာနေတယ်\nမင်းကိုသတိရတယ်")
        assertEquals(StoryboardResult.Done, service.generateAll())
        val before = project.shots.associate { it.number to it.spec }
        session.writeLyrics("မိုးတွေရွာနေတယ်\nမင်းကိုသတိရတယ်\nပြန်လာခဲ့ပါ")
        val stale = assertNotNull(service.lyricsChange())
        assertEquals(1, stale.affected.size)
        val n = stale.affected.single()
        assertEquals(StoryboardResult.Done, service.applyLyricsChange(setOf(n)))
        assertTrue(project.shots.first { it.number == n }.lyricsMy.endsWith("ပြန်လာခဲ့ပါ"))
        project.shots.filter { it.number != n }.forEach { assertEquals(before[it.number], it.spec, "untouched shots keep their spec") }
        assertNotEquals(before[n], project.shots.first { it.number == n }.spec)
        project.shots.forEach { assertFalse(Stale.spec(project, it, session.lookup())) }
    }

    /** P10-6 (D-117): synced lyrics = cuts on the sung lines and exact lyrics per shot; otherwise estimated (labelled). */
    @Test
    fun syncedLyricsDriveTheCutsAndTheLyrics() = runTest {
        open(ProjectSettings(durationMs = 24_000, clipMs = 8_000))
        session.writeLyrics("[Verse]\nမိုးတွေရွာနေတယ်\nမင်းကိုသတိရတယ်\nပြန်လာခဲ့ပါ")
        assertEquals(StoryboardResult.Done, service.generateAll())
        assertTrue(service.timingEstimated(), "no sync = estimated")
        val lines = listOf(io.github.alalkipgen.autoflow.core.lyrics.LyricLine("မိုးတွေရွာနေတယ်", 3_000, 9_000),
            io.github.alalkipgen.autoflow.core.lyrics.LyricLine("မင်းကိုသတိရတယ်", 9_000, 15_000),
            io.github.alalkipgen.autoflow.core.lyrics.LyricLine("ပြန်လာခဲ့ပါ", 15_000, 21_000))
        session.saveLyricTimings(io.github.alalkipgen.autoflow.core.lyrics.LyricTimings(lines = lines))
        assertEquals(StoryboardResult.Done, service.generateAll())
        assertFalse(service.timingEstimated())
        val starts = project.shots.map { it.startMs }
        assertTrue(listOf(3_000L, 9_000L, 15_000L).all { it in starts }, "cuts on the sung lines: $starts")
        assertTrue(project.shots.all { it.durationMs <= 8_000 })
        assertEquals(lines.map { it.text }, project.shots.map { it.lyricsMy }.filter { it.isNotEmpty() }, "exact lyrics per shot")
        assertTrue(project.shots.none { service.spec(it)!!.lyricsEstimated })
    }

    /** P10-2: one language → Both = "✨ Add … scenes": only empty scenes are filled, in one request per language. */
    @Test
    fun addScenesFillsOnlyTheMissingLanguage() = runTest {
        open()
        session.writeLyrics("မိုးတွေရွာနေတယ်\nမင်းကိုသတိရတယ်")
        assertEquals(StoryboardResult.Done, service.generateAll())
        assertEquals(SceneLang.BURMESE, project.settings.sceneLang)
        val scenes = project.shots.map { service.spec(it)!!.sceneMy }
        assertEquals(mapOf(SceneLang.ENGLISH to project.shots.size), service.missingScenes(SceneLang.BOTH))
        assertEquals(StoryboardResult.Done, service.addScenes(SceneLang.BOTH))
        assertEquals(SceneLang.BOTH, project.settings.sceneLang)
        assertEquals(scenes, project.shots.map { service.spec(it)!!.sceneMy }, "the Burmese scenes are untouched")
        assertTrue(project.shots.all { service.spec(it)!!.sceneAltMy.isNotBlank() })
        assertEquals(emptyMap(), service.missingScenes(SceneLang.BOTH))
        project.shots.forEach { assertFalse(Stale.spec(project, it, session.lookup())) }
    }

    @Test
    fun aLateBatchCannotWriteIntoTheProjectOpenedDuringTheRequest() = runTest {
        open()
        session.writeLyrics("Synthetic lyrics")
        val otherDir = "/p/Other.autoflow"
        val other = (store.create(otherDir, "Other", Mode.MUSIC_VIDEO) as CoreResult.Ok).value
        val before = listOf(dir, otherDir).associateWith { fs.read("$it/project.json") to fs.list("$it/artifacts") }
        val batchStarted = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val fake = FakeTextProvider()
        val provider = object : TextProvider {
            var calls = 0
            override suspend fun json(prompt: String, schema: JsonSchema, system: String?): AiResult<JsonElement> {
                if (++calls == 2) { batchStarted.complete(Unit); release.await() }
                return fake.json(prompt, schema, system)
            }
        }
        val result = async { StoryboardService(session, StoryboardGenerator(provider)).generateAll() }
        batchStarted.await()
        current.set(OpenProject(otherDir, other))
        release.complete(Unit)
        assertEquals(StoryboardService.projectChanged, result.await())
        for ((path, snapshot) in before) {
            assertContentEquals(snapshot.first, fs.read("$path/project.json"))
            assertEquals(snapshot.second, fs.list("$path/artifacts"))
        }
    }

    @Test
    fun approvalsRegenerateAndEditFollowD21() = runTest {
        open()
        session.writeLyrics("မိုး")
        service.generateAll()
        assertEquals(StoryboardResult.Done, service.approveAll())
        assertTrue(project.shots.all { it.approvals.storyboard })

        val before = project.shots[1].spec
        assertEquals(StoryboardResult.Done, service.regenerateShot(2))
        assertNotEquals(before, project.shots[1].spec)
        assertEquals(listOf(true, false, true, true), project.shots.map { it.approvals.storyboard })

        val edited = service.spec(project.shots[0])!!.copy(sceneMy = "ကော်ဖီဆိုင်ထဲမှာ")
        assertEquals(StoryboardResult.Done, service.editSpec(1, edited))
        assertEquals("ကော်ဖီဆိုင်ထဲမှာ", service.spec(project.shots[0])!!.sceneMy)
        assertFalse(project.shots[0].approvals.storyboard)

        assertEquals(StoryboardResult.Done, service.regenerateShot(1, keepScene = true))
        assertEquals("ကော်ဖီဆိုင်ထဲမှာ", service.spec(project.shots[0])!!.sceneMy, "the user's scene is kept")

        assertEquals(StoryboardResult.Done, service.approve(1))
        assertTrue(project.shots[0].approvals.storyboard)
        assertEquals(StoryboardResult.Done, service.approve(1, approved = false))
        assertFalse(project.shots[0].approvals.storyboard)
    }

    @Test
    fun failuresLeaveTheProjectUnchangedAndOldVersionsCanBeRestored() = runTest {
        open()
        session.writeLyrics("မိုး")
        service.generateAll()
        val v1 = project
        text.failing = true
        assertEquals(StoryboardResult.Failed("Model overloaded"), service.generateAll())
        assertEquals(v1, project)
        text.failing = false

        session.save(project.copy(settings = project.settings.copy(durationMs = 16_000)))
        assertEquals(StoryboardResult.Done, service.generateAll())
        assertEquals(2, project.shots.size)
        assertEquals(2, project.storyboards.size)

        assertEquals(StoryboardResult.Done, service.switchVersion(v1.currentStoryboard!!))
        assertEquals(v1.currentStoryboard, project.currentStoryboard)
        assertEquals(v1.shots.map { it.spec }, project.shots.map { it.spec }, "same spec ids again (content-addressed)")
        assertIs<StoryboardResult.Failed>(service.regenerateShot(9))
    }

    /** P10-7 (D-118): the outline comes with the analysis, is edited without AI, and "Write shots from the outline" skips the analysis. */
    @Test
    fun outlineIsEditableAndDrivesANewVersionWithoutAnotherAnalysis() = runTest {
        open()
        assertIs<CoreResult.Ok<Unit>>(session.writeLyrics("မိုးတွေရွာနေတယ်\nမင်းကိုသတိရတယ်"))
        assertEquals(StoryboardResult.Done, service.generateAll())
        assertTrue(service.outline().isNotEmpty(), "the fake analysis has an outline")
        val before = project
        text.prompts.clear()
        assertEquals(StoryboardResult.Done, service.editOutline(listOf(" မှတ်တိုင်မှာ စောင့်တယ် ", "", "ကားပေါ်တက်တယ်")))
        assertTrue(text.prompts.isEmpty(), "editing is no AI call")
        assertEquals(listOf("မှတ်တိုင်မှာ စောင့်တယ်", "ကားပေါ်တက်တယ်"), service.outline())
        assertNotEquals(before.analysis, project.analysis)
        assertEquals("user", session.lookup()(project.analysis!!)?.provider, "saved as the user's")
        assertEquals(before.currentStoryboard, project.currentStoryboard, "the shots are untouched")

        assertEquals(StoryboardResult.Done, service.writeFromOutline())
        assertEquals(1, text.prompts.size, "only the storyboard request")
        assertTrue("Follow the story outline" in text.prompts.single() && "ကားပေါ်တက်တယ်" in text.prompts.single())
        assertNotEquals(before.currentStoryboard, project.currentStoryboard)
        assertEquals(listOf("မှတ်တိုင်မှာ စောင့်တယ်", "ကားပေါ်တက်တယ်"), service.outline(), "the edited outline is kept")

        text.prompts.clear()
        val third = service.spec(project.shots[2])!!.sceneMy
        assertEquals(StoryboardResult.Done, service.regenerateShot(2))
        assertTrue("shot 3 (neighbour): $third" in text.prompts.single(), "one take sees its neighbours and the scene list")
    }

}
