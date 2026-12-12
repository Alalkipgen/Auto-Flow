package io.github.alalkipgen.autoflow.ui.quick

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.JsonSchema
import io.github.alalkipgen.autoflow.ai.SceneSpan
import io.github.alalkipgen.autoflow.ai.TextProvider
import io.github.alalkipgen.autoflow.ai.TranscribeProvider
import io.github.alalkipgen.autoflow.ai.Transcript as AiTranscript
import io.github.alalkipgen.autoflow.ai.TranscriptSegment
import io.github.alalkipgen.autoflow.ai.Usage
import io.github.alalkipgen.autoflow.ai.fake.FakeTtsProvider
import io.github.alalkipgen.autoflow.ai.subtitles.SubtitleTranslator
import io.github.alalkipgen.autoflow.ai.usage.UsageCounter
import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.config.ToolsConfig
import io.github.alalkipgen.autoflow.core.dubbing.DubRules
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.model.ArtifactKind
import io.github.alalkipgen.autoflow.core.model.CoreJson
import io.github.alalkipgen.autoflow.core.model.DubbingTool
import io.github.alalkipgen.autoflow.core.model.Mode
import io.github.alalkipgen.autoflow.core.model.QuickRun
import io.github.alalkipgen.autoflow.core.model.QuickStage
import io.github.alalkipgen.autoflow.core.model.QuickTool
import io.github.alalkipgen.autoflow.core.model.SourceVideo
import io.github.alalkipgen.autoflow.core.model.SubtitlesTool
import io.github.alalkipgen.autoflow.core.recap.AiJobStore
import io.github.alalkipgen.autoflow.core.recap.RpmPacer
import io.github.alalkipgen.autoflow.core.recap.VoiceLock
import io.github.alalkipgen.autoflow.core.store.ArtifactStore
import io.github.alalkipgen.autoflow.core.store.ProjectStore
import io.github.alalkipgen.autoflow.core.subtitles.MediaChunks
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleCue
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleDoc
import io.github.alalkipgen.autoflow.media.playback.MoviePhase
import io.github.alalkipgen.autoflow.media.playback.MovieSnapshot
import io.github.alalkipgen.autoflow.ui.BurmeseTestFont
import io.github.alalkipgen.autoflow.ui.dubbing.DubExportModel
import io.github.alalkipgen.autoflow.ui.dubbing.DubExportModelTest
import io.github.alalkipgen.autoflow.ui.dubbing.DubScriptModel
import io.github.alalkipgen.autoflow.ui.dubbing.DubSpeakJob
import io.github.alalkipgen.autoflow.ui.dubbing.DubVoiceModel
import io.github.alalkipgen.autoflow.ui.i18n.LocalUiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.UiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.jobs.DesktopAiJobRunner
import io.github.alalkipgen.autoflow.ui.jobs.RecapJobProcessor
import io.github.alalkipgen.autoflow.ui.media.MediaTasks
import io.github.alalkipgen.autoflow.ui.projects.CurrentProject
import io.github.alalkipgen.autoflow.ui.projects.DashboardModel
import io.github.alalkipgen.autoflow.ui.projects.OpenProject
import io.github.alalkipgen.autoflow.ui.projects.ProjectIndex
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import io.github.alalkipgen.autoflow.ui.recap.SceneAudioCutter
import io.github.alalkipgen.autoflow.ui.settings.FakePicker
import io.github.alalkipgen.autoflow.ui.settings.SettingsStore
import io.github.alalkipgen.autoflow.ui.subtitles.SubtitleEditorModel
import io.github.alalkipgen.autoflow.ui.subtitles.SubtitlePlayer
import io.github.alalkipgen.autoflow.ui.subtitles.SubtitleTranscribeModel
import io.github.alalkipgen.autoflow.ui.subtitles.SubtitleTranslateJob
import io.github.alalkipgen.autoflow.ui.subtitles.SubtitleTranslateModel
import io.github.alalkipgen.autoflow.ui.subtitles.SubtitlesModel
import io.github.alalkipgen.autoflow.ui.subtitles.SubtitlesScreen
import io.github.alalkipgen.autoflow.ui.subtitles.VideoTranscriber
import io.github.alalkipgen.autoflow.ui.theme.LocalUiFontFamily
import java.util.concurrent.Callable
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlin.test.*

/**
 * Quick Subtitles and Quick Dub — the one Quick card in place of the Source card (nothing sent before
 * Start; Step by step ends it), then the project's own Transcribe and Translate jobs by themselves up to the approval;
 * Quick Subtitles ends on Looks good — Export; Quick Dub waits (sending nothing) for the Dub script's Approve, then speaks
 * every line and makes the dubbed video by itself.
 */
@OptIn(ExperimentalTestApi::class, ExperimentalCoroutinesApi::class)
class QuickRunTest {
    @BeforeTest fun setupDispatcher() { Dispatchers.setMain(Dispatchers.Unconfined) }
    @AfterTest fun resetDispatcher() { Dispatchers.resetMain() }

    private fun waitFor(ms: Long = 20_000, what: String = "", cond: () -> Boolean) = runBlocking {
        try { withTimeout(ms) { while (!cond()) delay(20) } } catch (e: Exception) { fail("timed out: $what") }
    }

    /** A Subtitles project at its Quick card, with Gemini speech ("line n") and a translator that answers "MY:" + text. */
    /** The app on screen or not; records the waiting notifications. */
    private class FakePresence(var background: Boolean = false) : QuickPresence {
        val notified = mutableListOf<Triple<String, String, String>>()
        val cleared = mutableListOf<String>()
        override fun inBackground() = background
        override fun notifyPaused(dir: String, title: String, text: String) { notified += Triple(dir, title, text) }
        override fun clearPaused(dir: String) { cleared += dir }
    }

    private inner class SubsFixture(textAi: Boolean = true, presence: QuickPresence? = null) {
        val fs = InMemoryFileSystem(); val store = ProjectStore(fs); val current = CurrentProject()
        val index = ProjectIndex(fs, "/app/projects.json")
        val dir = "/p/Film.autoflow"
        val session = ProjectSession(fs, store, index, current)
        val settings = SettingsStore(fs, "/app/s.json")
        val heard = mutableListOf<String?>()
        val translated = mutableListOf<String>()
        val gemini = object : TranscribeProvider {
            override suspend fun transcribe(audio: ByteArray, lang: String, mime: String, lines: List<String>): AiResult<AiTranscript> = error("not used")
            override suspend fun transcribeScenes(audio: ByteArray, mime: String, scenes: List<SceneSpan>, lang: String?): AiResult<List<List<TranscriptSegment>>> {
                heard += lang
                return AiResult.Ok(listOf(listOf(TranscriptSegment(1_000, 2_500, "line ${heard.size}"))), Usage("gemini-test"))
            }
        }
        val text = object : TextProvider {
            override suspend fun json(prompt: String, schema: JsonSchema, system: String?): AiResult<JsonElement> {
                val input = Json.parseToJsonElement(prompt.substringBefore("\n\n")).jsonObject
                val lines = input["lines"]!!.jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.content to it.jsonObject["text"]!!.jsonPrimitive.content }
                translated += lines.map { it.second }
                return AiResult.Ok(buildJsonObject { putJsonArray("lines") { lines.forEach { (id, t) -> addJsonObject { put("id", id); put("textMy", "MY:$t") } } } }, Usage("t"))
            }
        }
        init {
            val created = (store.create(dir, "Film", Mode.SUBTITLES) as CoreResult.Ok).value
            val project = created.copy(subtitles = SubtitlesTool(video = SourceVideo("source/movie.mp4", 9, 60_000, 1920, 800, 25.0, true),
                quick = QuickRun(QuickTool.SUBTITLES)))
            current.set(OpenProject(dir, (store.save(dir, project) as CoreResult.Ok).value))
        }
        val runScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val cutter = SceneAudioCutter { _, chunk, out, _ -> fs.writeDurably(out, chunk.ranges.joinToString { "${it.inMs}-${it.outMs}" }.encodeToByteArray()); null }
        val transcriber = VideoTranscriber(session, fs, null, gemini, cutter = cutter, pauses = { _, _ -> emptyList<MediaChunks.Pause>() })
        val config = ToolsConfig()
        val translateJob = SubtitleTranslateJob(session, fs, SubtitleTranslator(text).takeIf { textAi }, config)
        val runner = DesktopAiJobRunner(AiJobStore(fs, "/app/ai-jobs"), runScope, RecapJobProcessor({ null }, { transcriber }, { translateJob }),
            pacer = { RpmPacer(6_000) })
        val model = SubtitlesModel(session, fs, DashboardModel(fs, store, index, settings, FakePicker(), current), null, MainScope(), probe = { null })
        val editor = SubtitleEditorModel(session, fs, MainScope())
        val transcribe = SubtitleTranscribeModel(session, transcriber, runner, UsageCounter(fs, "/app/usage.json"), config, runScope)
        val translate = SubtitleTranslateModel(session, translateJob, runner, config, runScope)
        val quick = QuickRunModel(session, transcribe, translate, null, null, null, runScope, presence)
        fun tool() = (store.open(dir) as CoreResult.Ok).value.subtitles!!
        fun doc() = CoreJson.decodeFromString(SubtitleDoc.serializer(), (ArtifactStore(fs, dir).readBytes(tool().current!!) as CoreResult.Ok).value.decodeToString())
    }

    private val noDecoder: SubtitlePlayer = { _, _, m, report ->
        LaunchedEffect(Unit) { report(MovieSnapshot(phase = MoviePhase.FAILED, problem = "no decoder")) }
        Box(m)
    }

    private fun ComposeUiTest.show(f: SubsFixture) = setContent {
        CompositionLocalProvider(LocalDensity provides Density(1f, 1f), LocalUiLanguage provides UiLanguage.ENGLISH,
            LocalUiFontFamily provides BurmeseTestFont.family) {
            SubtitlesScreen(f.model, f.session, f.editor, player = noDecoder, transcribe = f.transcribe, translate = f.translate, quick = f.quick)
        }
    }

    private fun ComposeUiTest.tap(tag: String) = onNodeWithTag(tag).performScrollTo().performMouseInput { click() }
    private fun ComposeUiTest.waitTag(tag: String, ms: Long = 15_000) = waitUntil(timeoutMillis = ms) { onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }

    @Test fun theQuickCardReplacesTheSourceCardSendsNothingAndStepByStepEndsIt() = runDesktopComposeUiTest(width = 412, height = 1400) {
        val f = SubsFixture()
        show(f)
        waitTag("quick-card")
        onNodeWithTag("quick-card-title").assertTextEquals("Quick Subtitles")
        onNodeWithTag("subtitles-transcribe").assertDoesNotExist()
        onNodeWithTag("quick-cost-transcribe").assertExists() // Gemini's ≈ range before anything is sent
        onNodeWithTag("quick-run-start").assertIsEnabled()
        onNodeWithTag("quick-blocked").assertDoesNotExist()
        assertTrue(f.heard.isEmpty() && f.runner.jobs.value.isEmpty(), "nothing is sent or queued before Start")
        tap("quick-step-by-step")
        waitTag("subtitles-transcribe")
        onNodeWithTag("quick-card").assertDoesNotExist()
        assertNull(f.tool().quick, "Step by step ends the run; the project stays a normal Subtitles project")
        assertTrue(f.heard.isEmpty())
        f.runScope.cancel()
    }

    @Test fun withoutATextServiceTheCardSaysWhyAndStartIsOff() = runDesktopComposeUiTest(width = 412, height = 1400) {
        val f = SubsFixture(textAi = false)
        show(f)
        waitTag("quick-card")
        onNodeWithTag("quick-blocked").assertTextContains("Translating needs a text AI service", substring = true)
        onNodeWithTag("quick-run-start").assertIsNotEnabled()
        assertNull(f.quick.start(), "Start refuses while blocked")
        assertEquals(QuickStage.CONFIRM, f.tool().quick?.stage)
        assertFalse(f.quick.offered(QuickTool.SUBTITLES), "Home does not offer it here")
        f.runScope.cancel()
    }

    @Test fun startTranscribesTranslatesStopsOnceForTheLinesThenLooksGoodEndsTheRun() = runDesktopComposeUiTest(width = 412, height = 1400) {
        val f = SubsFixture()
        assertTrue(f.quick.offered(QuickTool.SUBTITLES))
        show(f)
        waitTag("quick-run-start")
        tap("quick-run-start")
        waitFor(what = "the run reaches the approval") { f.tool().quick?.stage == QuickStage.REVIEW }
        assertEquals(1, f.heard.size, "one Transcribe request for one minute")
        assertEquals(listOf("line 1"), f.translated, "the new lines were translated by themselves")
        assertEquals(listOf("MY:line 1"), f.doc().cues.map { it.textMy })
        waitTag("quick-review-export")
        onNodeWithTag("quick-banner-step").assertTextEquals("Quick Subtitles · step 3 of 3")
        onNodeWithTag("quick-banner-stage").assertTextEquals("Check the lines. When they look right, open Export.")
        tap("quick-review-export")
        // The project's run is cleared first, then the model says it finished: wait for both.
        waitFor(what = "the run ends") { f.tool().quick == null && f.quick.state.value.finished != null }
        assertEquals(QuickTool.SUBTITLES, f.quick.state.value.finished)
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("quick-banner").fetchSemanticsNodes().isEmpty() }
        f.runScope.cancel()
    }

    @Test fun inTheBackgroundTheRunWaitsBeforeItsNextStepNamesItAndContinueGoesOn() {
        val presence = FakePresence(background = true)
        val f = SubsFixture(presence = presence)
        f.quick.start()!!.let { runBlocking { it.join() } }
        assertEquals(QuickStage.TRANSCRIBE, f.tool().quick?.stage, "the run keeps its stage")
        assertTrue(f.heard.isEmpty() && f.runner.jobs.value.isEmpty(), "no step is started in the background")
        val ui = f.quick.state.value
        assertFalse(ui.running)
        assertEquals(UiText.QUICK_PAUSED_BACKGROUND, ui.notice?.key)
        assertEquals("Waiting before “Speech → text”: Android does not start it while the app is in the background.",
            ui.notice!!.text(UiLanguage.ENGLISH))
        assertEquals(listOf(Triple(f.dir, "Quick Subtitles is waiting · Film", "Next: Speech → text. Open the project and tap Continue.")), presence.notified)

        presence.background = false
        f.quick.proceed()
        assertEquals(listOf(f.dir), presence.cleared, "Continue takes the waiting notification away")
        waitFor(what = "the run reaches the approval") { f.tool().quick?.stage == QuickStage.REVIEW }
        assertEquals(1, f.heard.size)
        assertEquals(1, presence.notified.size)
        f.runScope.cancel()
    }

    /** Android's presence with the app in the background but the run's foreground job held (QuickRunService). */
    private class HoldingPresence : QuickPresence {
        val holds = java.util.Collections.synchronizedList(mutableListOf<Pair<String, String>>())
        val released = java.util.Collections.synchronizedList(mutableListOf<String>())
        val notified = java.util.Collections.synchronizedList(mutableListOf<String>())
        override fun inBackground() = true
        override fun notifyPaused(dir: String, title: String, text: String) { notified += text }
        override fun hold(dir: String, title: String, text: String): Boolean { holds += title to text; return true }
        override fun release(dir: String) { released += dir }
    }

    @Test fun holdingTheAppInTheForegroundTheRunGoesOnInTheBackgroundShowsItsStepAndLetsGoAtTheApproval() {
        val presence = HoldingPresence()
        val f = SubsFixture(presence = presence)
        f.quick.start()!!.let { runBlocking { it.join() } }
        assertEquals(QuickStage.REVIEW, f.tool().quick?.stage, "both steps ran with the app in the background")
        assertEquals(1, f.heard.size)
        assertTrue(presence.notified.isEmpty(), "a held run never waits")
        assertEquals(listOf("Quick Subtitles is running · Film", "Quick Subtitles is running · Film"), presence.holds.map { it.first })
        assertEquals("Step 1 of 3: Speech → text", presence.holds[0].second)
        assertTrue(presence.holds[1].second.startsWith("Step 2 of 3: Translate to Burmese"), presence.holds[1].second)
        assertEquals(listOf(f.dir), presence.released, "waiting on the lines, the run lets the app go")
        f.runScope.cancel()
    }

    @Test fun aRunCutOffMidStepGoesOnFromThatStepWhenItsProjectOpensAndOneStoppedHereWaitsForContinue() {
        val f = SubsFixture(presence = FakePresence(background = true))
        f.quick.start()!!.let { runBlocking { it.join() } }
        assertEquals(UiText.QUICK_PAUSED_BACKGROUND, f.quick.state.value.notice?.key)
        assertEquals(null, f.quick.attach(), "stopped here with a reason: opening the project again waits for Continue")

        // The app is killed and opened again: a new model on the same project goes on from the saved step by itself.
        val again = QuickRunModel(f.session, f.transcribe, f.translate, null, null, null, f.runScope, null)
        again.attach()!!.let { runBlocking { it.join() } }
        assertEquals(QuickStage.REVIEW, f.tool().quick?.stage)
        assertEquals(1, f.heard.size)

        // Killed while translating (Speech → text finished): only Translate runs again, Speech → text is not heard again.
        val open = f.session.open!!
        f.session.update(open.dir, open.project.id) { p -> p.copy(subtitles = p.subtitles?.copy(quick = p.subtitles?.quick?.copy(stage = QuickStage.TRANSLATE))) }
        QuickRunModel(f.session, f.transcribe, f.translate, null, null, null, f.runScope, null).attach()!!.let { runBlocking { it.join() } }
        assertEquals(QuickStage.REVIEW, f.tool().quick?.stage)
        assertEquals(1, f.heard.size, "the finished step is not done again")
        f.runScope.cancel()
    }

    /** A Dubbing project whose Quick Dub waits on the Dub script's Approve; Gemini TTS (fake) and a render queue the test finishes. */
    private inner class DubFixture {
        val fs = InMemoryFileSystem(); val store = ProjectStore(fs); val current = CurrentProject()
        val session = ProjectSession(fs, store, ProjectIndex(fs, "/h/projects.json"), current)
        val dir = "/p/Dub.autoflow"
        val config = ToolsConfig()
        val doc = SubtitleDoc(source = "srt", nextId = 3, cues = listOf(
            SubtitleCue("c1", 0, 2_000, "Hi.", textMy = "ဟိုင်း"),
            SubtitleCue("c2", 3_000, 6_000, "Fine.", textMy = "ကောင်းပါတယ်။"),
        ))
        init {
            val p = (store.create(dir, "Dub", Mode.DUBBING) as CoreResult.Ok).value
            val st = (ArtifactStore(fs, dir).put(CoreJson.encodeToString(SubtitleDoc.serializer(), doc).encodeToByteArray(), ArtifactKind.SUBTITLES, "json") as CoreResult.Ok).value.id
            val saved = (store.save(dir, p.copy(subtitles = SubtitlesTool(video = SourceVideo("source/movie.mp4", 9, 8_000, 1920, 1080, 25.0), current = st,
                quick = QuickRun(QuickTool.DUB, QuickStage.REVIEW)), dubbing = DubbingTool(lock = VoiceLock("gemini", "tts-a", "Charon", "my")))) as CoreResult.Ok).value
            current.set(OpenProject(dir, saved))
        }
        /** The fixture's one worker thread (a daemon), so [settle] can tell when its coroutines have all run as far as they can. */
        private val worker = ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS, LinkedBlockingQueue()) { r -> Thread(r, "quick-dub").apply { isDaemon = true } }
        val scope = CoroutineScope(SupervisorJob() + worker.asCoroutineDispatcher())
        val tts = FakeTtsProvider(msPerChar = 100)
        val speak = DubSpeakJob(session, fs, tts, config)
        val runner = DesktopAiJobRunner(AiJobStore(fs, "/files/ai-jobs"), scope, RecapJobProcessor({ null }, { null }, { null }, { null }, { speak }),
            pacer = { RpmPacer(6_000) })
        val script = DubScriptModel(session, fs, config)
        val voice = DubVoiceModel(session, speak, runner, scope, config, models = listOf("tts-a"))
        val queue = DubExportModelTest.Queue()
        val export = DubExportModel(session, fs, MediaTasks(queue, scope), scope)
        val quick = QuickRunModel(session, null, null, script, voice, export, scope)
        fun project() = (store.open(dir) as CoreResult.Ok).value

        /** Waits until the worker is free with nothing queued: every coroutine of the fixture is suspended or done. */
        fun settle() {
            repeat(1_000) { if (worker.submit(Callable { worker.queue.isEmpty() }).get(10, TimeUnit.SECONDS)) return }
            fail("the Quick Dub fixture never settles")
        }
    }

    @Test fun quickDubWaitsForApproveThenSpeaksEveryLineAndMakesTheVideo() {
        val f = DubFixture()
        assertEquals(VoiceLock("gemini", "tts-a", "Charon", "my"), f.quick.quickLock(), "no Edge here: the Voice step's Gemini default")
        f.quick.attach()
        f.settle()
        assertTrue(f.runner.jobs.value.isEmpty() && f.queue.jobs.isEmpty(), "nothing is spoken or made before the Dub script's Approve")
        assertEquals(QuickStage.REVIEW, f.project().subtitles?.quick?.stage)
        assertTrue(f.quick.state.value.running, "it listens for Approve")

        f.script.open()
        assertTrue(f.script.approve())
        waitFor(what = "the voices are made") { f.project().subtitles?.quick?.stage == QuickStage.EXPORT }
        val tool = f.project().dubbing!!
        assertTrue(DubRules.isApproved(tool, f.doc))
        assertEquals(2, f.doc.cues.count { DubRules.currentTake(tool, it, io.github.alalkipgen.autoflow.core.recap.Lexicon.EMPTY) != null }, "every line has its take")
        // The export's render tasks run one after another; the test plays the render queue.
        var done = 0
        waitFor(what = "the dubbed video is made") {
            if (f.queue.jobs.size > done) f.queue.done(done++)
            // The project's run is cleared first, then the model says it finished: wait for both.
            f.project().subtitles?.quick == null && f.quick.state.value.finished != null
        }
        assertEquals(QuickTool.DUB, f.quick.state.value.finished)
        assertNotNull(f.export.done(), "the dubbed video is the export draft")
        assertTrue(f.queue.jobs.last().mediaTask!!.output.contains("-dub-"), f.queue.jobs.last().mediaTask!!.output)
        f.scope.cancel()
    }

    @Test fun stepByStepWhileWaitingStopsListeningAndLeavesTheProjectAsItIs() {
        val f = DubFixture()
        f.quick.attach()
        waitFor(what = "listening") { f.quick.state.value.running }
        f.quick.stepByStep()
        assertNull(f.project().subtitles?.quick)
        assertFalse(f.quick.state.value.running)
        f.script.open()
        assertTrue(f.script.approve())
        f.settle()
        assertTrue(f.runner.jobs.value.isEmpty(), "after Step by step, Approve no longer starts Speak")
        f.scope.cancel()
    }
}
