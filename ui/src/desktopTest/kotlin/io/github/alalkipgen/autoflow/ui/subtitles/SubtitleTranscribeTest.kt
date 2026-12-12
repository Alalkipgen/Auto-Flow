package io.github.alalkipgen.autoflow.ui.subtitles

import io.github.alalkipgen.autoflow.ui.TestScopes
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.SceneSpan
import io.github.alalkipgen.autoflow.ai.TranscribeProvider
import io.github.alalkipgen.autoflow.ai.Transcript as AiTranscript
import io.github.alalkipgen.autoflow.ai.TranscriptSegment
import io.github.alalkipgen.autoflow.ai.Usage
import io.github.alalkipgen.autoflow.ai.usage.UsageCounter
import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.config.ToolsConfig
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.model.ArtifactId
import io.github.alalkipgen.autoflow.core.model.ArtifactKind
import io.github.alalkipgen.autoflow.core.model.CoreJson
import io.github.alalkipgen.autoflow.core.model.Mode
import io.github.alalkipgen.autoflow.core.model.SourceVideo
import io.github.alalkipgen.autoflow.core.model.SubtitlesTool
import io.github.alalkipgen.autoflow.core.recap.AiJobState
import io.github.alalkipgen.autoflow.core.recap.AiJobStore
import io.github.alalkipgen.autoflow.core.recap.RpmPacer
import io.github.alalkipgen.autoflow.core.store.ArtifactStore
import io.github.alalkipgen.autoflow.core.store.ProjectStore
import io.github.alalkipgen.autoflow.core.subtitles.MediaChunks
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleCue
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleDoc
import io.github.alalkipgen.autoflow.media.playback.MoviePhase
import io.github.alalkipgen.autoflow.media.playback.MovieSnapshot
import io.github.alalkipgen.autoflow.ui.BurmeseTestFont
import io.github.alalkipgen.autoflow.ui.i18n.LocalUiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.My
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.i18n.UiLanguage
import io.github.alalkipgen.autoflow.ui.jobs.DesktopAiJobRunner
import io.github.alalkipgen.autoflow.ui.jobs.RecapJobProcessor
import io.github.alalkipgen.autoflow.ui.projects.CurrentProject
import io.github.alalkipgen.autoflow.ui.projects.DashboardModel
import io.github.alalkipgen.autoflow.ui.projects.OpenProject
import io.github.alalkipgen.autoflow.ui.projects.ProjectIndex
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import io.github.alalkipgen.autoflow.ui.recap.SceneAudioCutter
import io.github.alalkipgen.autoflow.ui.settings.FakePicker
import io.github.alalkipgen.autoflow.ui.settings.SettingsStore
import io.github.alalkipgen.autoflow.ui.textFitProblems
import io.github.alalkipgen.autoflow.ui.theme.LocalUiFontFamily
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlin.test.*

/**
 * Transcribe in the Subtitles tool — confirm card (nothing sent), the job with progress, Pause / Resume / Cancel,
 * Done. Chinese is offered free on this device first (the models downloaded on request), Gemini beside it.
 */
@OptIn(ExperimentalTestApi::class, ExperimentalCoroutinesApi::class)
class SubtitleTranscribeTest {
    @BeforeTest fun setupDispatcher() { Dispatchers.setMain(Dispatchers.Unconfined) }
    private val scopes = TestScopes()
    @AfterTest fun resetDispatcher() { scopes.close(); Dispatchers.resetMain() }

    private inner class Fixture(hasAudio: Boolean = true, withDoc: Boolean = false, onDevice: Boolean = false, withGemini: Boolean = true, qwen: Boolean = false,
        val budget: io.github.alalkipgen.autoflow.core.recap.RunBudget = io.github.alalkipgen.autoflow.core.recap.RunBudget()) {
        val fs = InMemoryFileSystem(); val store = ProjectStore(fs); val current = CurrentProject()
        val index = ProjectIndex(fs, "/app/projects.json")
        val dir = "/p/Film.autoflow"
        val session = ProjectSession(fs, store, index, current)
        val settings = SettingsStore(fs, "/app/s.json")
        val usage = UsageCounter(fs, "/app/usage.json")
        val sent = mutableListOf<Pair<String, String?>>()
        var gate: Pair<Int, CompletableDeferred<Unit>>? = null
        val gemini = object : TranscribeProvider {
            override suspend fun transcribe(audio: ByteArray, lang: String, mime: String, lines: List<String>): AiResult<AiTranscript> = error("not used")
            override suspend fun transcribeScenes(audio: ByteArray, mime: String, scenes: List<SceneSpan>, lang: String?): AiResult<List<List<TranscriptSegment>>> {
                sent += audio.decodeToString() to lang
                val n = sent.size
                gate?.takeIf { it.first == n }?.second?.await()
                return AiResult.Ok(listOf(listOf(TranscriptSegment(1_000, 2_500, "line $n"))), Usage("gemini-test"))
            }
        }
        val cutter = SceneAudioCutter { _, chunk, out, _ -> fs.writeDurably(out, chunk.ranges.joinToString { "${it.inMs}-${it.outMs}" }.encodeToByteArray()); null }
        var old: ArtifactId? = null
        init {
            val created = (store.create(dir, "Film", Mode.SUBTITLES) as CoreResult.Ok).value
            if (withDoc) {
                val doc = SubtitleDoc(source = SubtitleDoc.SOURCE_SRT, nextId = 2, cues = listOf(SubtitleCue("c1", 1_000, 2_000, "Old line")))
                old = (ArtifactStore(fs, dir).put(CoreJson.encodeToString(SubtitleDoc.serializer(), doc).encodeToByteArray(), ArtifactKind.SUBTITLES, "json") as CoreResult.Ok).value.id
            }
            val project = created.copy(subtitles = SubtitlesTool(video = SourceVideo("source/movie.mp4", 9, 1_500_000, 1920, 800, 25.0, hasAudio), current = old))
            current.set(OpenProject(dir, (store.save(dir, project) as CoreResult.Ok).value))
        }
        val runScope = scopes.jobs()
        val od = OnDeviceFakes(fs, qwen = qwen)
        val speech = if (onDevice) od.speech(scopes.main()) else null
        val transcriber = VideoTranscriber(session, fs, null, gemini.takeIf { withGemini }, cutter = cutter, pauses = { _, _ -> listOf(MediaChunks.Pause(590_000, 591_000)) },
            speech = speech, pcm = od.pcm)
        val jobs = AiJobStore(fs, "/app/ai-jobs")
        val runner = DesktopAiJobRunner(jobs, runScope, RecapJobProcessor({ null }, { transcriber }), pacer = { RpmPacer(6_000) })
        val model = SubtitlesModel(session, fs, DashboardModel(fs, store, index, settings, FakePicker(), current), null, scopes.main(), probe = { null })
        val editor = SubtitleEditorModel(session, fs, scopes.main())
        val transcribe = SubtitleTranscribeModel(session, transcriber, runner, usage, ToolsConfig(), scopes.main(), speech = speech, budget = { budget })
        fun tool() = (store.open(dir) as CoreResult.Ok).value.subtitles!!
    }

    private val noDecoder: SubtitlePlayer = { _, _, m, report ->
        LaunchedEffect(Unit) { report(MovieSnapshot(phase = MoviePhase.FAILED, problem = "no decoder")) }
        Box(m)
    }

    private fun ComposeUiTest.show(f: Fixture, language: UiLanguage = UiLanguage.ENGLISH, font: Float = 1f) = setContent {
        CompositionLocalProvider(LocalDensity provides Density(1f, font), LocalUiLanguage provides language, LocalUiFontFamily provides BurmeseTestFont.family) {
            CompositionLocalProvider(io.github.alalkipgen.autoflow.ui.jobs.LocalRunBudget provides f.budget) {
                SubtitlesScreen(f.model, f.session, f.editor, player = noDecoder, transcribe = f.transcribe)
            }
        }
    }

    private fun ComposeUiTest.tap(tag: String) = onNodeWithTag(tag).performScrollTo().performMouseInput { click() }
    private fun ComposeUiTest.waitTag(tag: String, ms: Long = 10_000) = waitUntil(timeoutMillis = ms) { onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
    private val selected = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "selected")

    @Test fun confirmFirstThenTheJobMakesTheVersionTheEditorOpens() = runDesktopComposeUiTest(width = 412, height = 900) {
        val f = Fixture()
        runBlocking { repeat(3) { f.usage.record("gemini-test") } }
        show(f)
        tap("subtitles-transcribe")
        waitTag("subtitles-transcribe-confirm")
        onNodeWithTag("subtitles-transcribe-facts").assertTextEquals("25 min of sound · 3 Gemini requests · only the sound is sent")
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("Today: 3 requests.").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("subtitles-transcribe-lang-auto").assert(selected)
        onNodeWithTag("subtitles-transcribe-again").assertDoesNotExist()
        onNodeWithTag("subtitles-transcribe").assertIsNotEnabled()
        tap("subtitles-transcribe-lang-my")
        onNodeWithTag("subtitles-transcribe-lang-my").assert(selected)
        assertTrue(f.sent.isEmpty() && f.jobs.loadAll().isEmpty(), "nothing is sent or queued before Start")
        tap("subtitles-transcribe-back")
        onNodeWithTag("subtitles-transcribe-confirm").assertDoesNotExist()
        assertTrue(f.sent.isEmpty())

        tap("subtitles-transcribe")
        waitTag("subtitles-transcribe-start")
        tap("subtitles-transcribe-start")
        waitTag("subtitles-doc-facts")
        onNodeWithTag("subtitles-doc-facts").assertTextContains("3 lines", substring = true)
        waitTag("subtitles-transcribe-notice")
        onNodeWithTag("subtitles-transcribe-notice").assertTextContains("Done: 3 lines", substring = true)
        assertEquals(3, f.sent.size)
        assertEquals(AiJobState.DONE, f.jobs.loadAll().single().state)
        f.runScope.cancel()
    }

    @Test fun pauseKeepsTheSentChunkAndResumeSendsOnlyTheRest() = runDesktopComposeUiTest(width = 412, height = 900) {
        val f = Fixture()
        f.gate = 1 to CompletableDeferred()
        show(f)
        tap("subtitles-transcribe")
        waitTag("subtitles-transcribe-start")
        tap("subtitles-transcribe-start")
        waitUntil(timeoutMillis = 10_000) { onAllNodesWithText("Transcribing: chunk 1 of 3").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("subtitles-transcribe").assertIsNotEnabled()
        tap("subtitles-transcribe-pause")
        onNodeWithTag("subtitles-transcribe-pause").assertIsNotEnabled()
        f.gate!!.second.complete(Unit)
        waitTag("subtitles-transcribe-resume")
        onNodeWithTag("subtitles-transcribe-progress").assertTextEquals("Paused: 1 of 3 chunks saved.")
        onNodeWithTag("subtitles-transcribe-resume").assertTextEquals("Resume 2 remaining")
        assertEquals(1, f.sent.size)
        assertNull(f.tool().current, "nothing changes before every chunk is in")
        tap("subtitles-transcribe-resume")
        waitTag("subtitles-doc-facts")
        assertEquals(3, f.sent.size, "the saved chunk was not sent again")
        f.runScope.cancel()
    }

    @Test fun cancelKeepsTheSubtitlesAndAgainSaysItMakesANewVersion() = runDesktopComposeUiTest(width = 412, height = 900) {
        val f = Fixture(withDoc = true)
        f.gate = 1 to CompletableDeferred()
        show(f)
        waitTag("subtitles-change-source")
        tap("subtitles-change-source")
        tap("subtitles-transcribe")
        waitTag("subtitles-transcribe-again")
        tap("subtitles-transcribe-start")
        waitTag("subtitles-transcribe-cancel")
        tap("subtitles-transcribe-cancel")
        waitTag("subtitles-transcribe-notice")
        onNodeWithTag("subtitles-transcribe-notice").assertTextEquals("Transcribe cancelled. Your subtitles did not change.")
        f.gate!!.second.complete(Unit)
        waitUntil(timeoutMillis = 5_000) { f.jobs.loadAll().single().state == AiJobState.CANCELLED }
        assertEquals(f.old, f.tool().current)
        f.runScope.cancel()
    }

    /** Settings → AI's run budget: a transcription past it says so on its card, Start stays off, and the model refuses it too. */
    @Test fun aRunPastTheRunBudgetSaysSoAndNothingStarts() = runDesktopComposeUiTest(width = 412, height = 900) {
        val f = Fixture(budget = io.github.alalkipgen.autoflow.core.recap.RunBudget(limitTokens = 50_000))
        show(f)
        waitTag("subtitles-cost-transcribe")
        // The source card's ≈ range (up to 86,970 tokens, see below) already says it passes the cap.
        onNodeWithTag("subtitles-cost-transcribe-over")
            .assertTextEquals("Up to 86,970 tokens is more than your budget of 50,000 a run (Settings → AI). Raise the budget to start this run.")
        tap("subtitles-transcribe")
        waitTag("subtitles-transcribe-start")
        onNodeWithTag("subtitles-transcribe-over").assertExists()
        onNodeWithTag("subtitles-transcribe-start").assertIsNotEnabled()
        assertNull(f.transcribe.start())
        assertEquals(UiText.RUN_BUDGET_OVER, f.transcribe.state.value.notice?.key)
        assertTrue(f.sent.isEmpty() && f.jobs.loadAll().isEmpty(), "nothing is sent or queued past the cap")
        f.runScope.cancel()
    }

    /** Under the cap the transcription job takes it, and each chunk's share of the run's high end, for the per-item check. */
    @Test fun aRunUnderTheRunBudgetTakesItsCapIntoTheJob() {
        val f = Fixture(budget = io.github.alalkipgen.autoflow.core.recap.RunBudget(limitTokens = 100_000))
        val high = runBlocking {
            f.transcribe.ask()?.join()
            // The planned chunks' sound (a little more than the video: each chunk ends at a pause).
            val high = f.transcribe.confirmCost!!.highTokens
            assertTrue(high in 86_970L..90_000L, "$high")
            f.transcribe.start()?.join()
            high
        }
        val job = f.jobs.loadAll().single()
        assertEquals(AiJobState.DONE, job.state)
        assertEquals(100_000L, job.limitTokens)
        assertEquals(io.github.alalkipgen.autoflow.core.recap.BudgetCheck.perItem(high, 3), job.itemHighTokens)
        assertEquals(3, f.sent.size)
        f.runScope.cancel()
    }

    /** The free ways first (a track, an .srt), then Transcribe with its ≈ range; nothing is planned or sent to show it. */
    @Test fun freeFirstThenTheAiWayWithItsRange() = runDesktopComposeUiTest(width = 412, height = 900) {
        val f = Fixture()
        show(f)
        waitTag("subtitles-cost-transcribe")
        onNodeWithTag("subtitles-cost-free").assertTextEquals("Free — nothing is sent to an AI service")
        // 1 500 s × (32 + 12) + 3 × 300 = 66 900 tokens, × 0.8 … 1.3
        onNodeWithTag("subtitles-cost-transcribe").assertTextEquals("About 53,520–86,970 tokens · 3 requests")
        val top = { tag: String -> onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot.top }
        assertTrue(top("subtitles-import-srt") < top("subtitles-cost-free"))
        assertTrue(top("subtitles-cost-free") < top("subtitles-transcribe"))
        assertTrue(top("subtitles-transcribe") < top("subtitles-cost-transcribe"))
        assertEquals(null, f.transcribe.state.value.confirm)
        assertTrue(f.sent.isEmpty())
        f.runScope.cancel()
    }

    @Test fun noSoundSaysWhy() = runDesktopComposeUiTest(width = 360, height = 900) {
        val f = Fixture(hasAudio = false)
        show(f, UiLanguage.BURMESE)
        waitTag("subtitles-transcribe-no-sound")
        onNodeWithTag("subtitles-transcribe").assertIsNotEnabled()
        onNodeWithTag("subtitles-cost-transcribe").assertDoesNotExist()
        val g = Fixture()
        runBlocking { g.transcribe.ask()?.join() }
        assertEquals(SubtitleTranscribeConfirm(1_502_000, 3, 0, "auto", again = false), g.transcribe.state.value.confirm)
        assertTrue(g.sent.isEmpty())
        f.runScope.cancel(); g.runScope.cancel()
    }

    @Test fun confirmAndJobCardsFit() {
        for (width in listOf(360, 1440)) for (font in listOf(1f, 2f)) for (language in UiLanguage.entries) {
            runDesktopComposeUiTest(width = width, height = 900) {
                val f = Fixture(withDoc = true)
                f.gate = 1 to CompletableDeferred()
                show(f, language, font)
                waitTag("subtitles-change-source")
                tap("subtitles-change-source")
                // The source screen's cards and buttons carry icons, not glyphs.
                // PR 5: Video / Source are TileCards (30 dp tile), the confirm a GlassDialog (44 dp tile).
                assertCardIcon("subtitles-video", My.breakSyllables(UiText.SUBTITLES_VIDEO.text(language)), 30f, "card-tile")
                assertCardIcon("subtitles-source", My.breakSyllables(UiText.SUB_START_HOW.text(language)), 30f, "card-tile")
                assertIconButton("subtitles-import-srt", UiText.IMPORT_SUBTITLES, language)
                assertIconButton("subtitles-transcribe", UiText.SUB_TRANSCRIBE, language)
                assertEquals(emptyList(), textFitProblems(width, font, strict = true), "$width × $font × $language source")
                tap("subtitles-transcribe")
                waitTag("subtitles-transcribe-again")
                assertCardIcon("subtitles-transcribe-confirm", My.breakSyllables(UiText.SUB_TRANSCRIBE.text(language)), 44f, "glass-dialog-tile")
                assertIconButton("subtitles-transcribe-start", UiText.START, language)
                assertEquals(emptyList(), textFitProblems(width, font, strict = true), "$width × $font × $language confirm")
                tap("subtitles-transcribe-start")
                waitTag("subtitles-transcribe-pause")
                assertEquals(emptyList(), textFitProblems(width, font, strict = true), "$width × $font × $language running")
                f.gate!!.second.complete(Unit)
                f.runScope.cancel()
            }
        }
    }
    /** No Gemini key — Chinese is still heard, on this device, once its models are downloaded; nothing is sent. */
    @Test fun chineseIsHeardFreeOnThisDeviceOnceItsModelsAreDownloaded() = runDesktopComposeUiTest(width = 412, height = 900) {
        val f = Fixture(onDevice = true, withGemini = false)
        show(f)
        waitTag("subtitles-transcribe-free")
        onNodeWithTag("subtitles-transcribe-free").assertTextEquals("ZH: free on this device, nothing is sent")
        tap("subtitles-transcribe")
        waitTag("subtitles-transcribe-confirm")
        onNodeWithTag("subtitles-transcribe-engine").assertDoesNotExist()
        onNodeWithTag("subtitles-transcribe-no-gemini").assertExists()
        onNodeWithTag("subtitles-transcribe-start").assertIsNotEnabled()
        onNodeWithTag("subtitles-transcribe-auto-hint").assertTextEquals("Pick the video's language to use on-device speech.")
        tap("subtitles-transcribe-lang-zh")
        waitTag("subtitles-transcribe-engine")
        onNodeWithTag("subtitles-transcribe-auto-hint").assertDoesNotExist()
        onNodeWithTag("subtitles-transcribe-engine-on-device").assert(selected)
        onNodeWithTag("subtitles-transcribe-facts").assertTextEquals("25 min of sound · heard on this device · free, nothing is sent")
        onNodeWithTag("subtitles-transcribe-no-gemini").assertDoesNotExist()
        // What is downloaded, with each licence, behind the models card's ⓘ.
        onNodeWithText("SenseVoice Small · FunASR Model License 1.1", substring = true).assertDoesNotExist()
        tap("subtitles-transcribe-models-models-info")
        onNode(hasText("SenseVoice Small · FunASR Model License 1.1", substring = true) and hasAnyAncestor(hasTestTag("info-dialog"))).assertExists()
        onNodeWithTag("subtitles-transcribe-models-models").assertExists()
        tap("info-close")
        onNodeWithTag("subtitles-transcribe-start").assertIsNotEnabled()
        tap("subtitles-transcribe-models-download")
        waitTag("subtitles-transcribe-models-ready")
        onNodeWithTag("subtitles-transcribe-start").assertIsEnabled()
        tap("subtitles-transcribe-start")
        waitTag("subtitles-doc-facts")
        onNodeWithTag("subtitles-doc-facts").assertTextContains("3 lines", substring = true)
        assertTrue(f.sent.isEmpty(), "nothing sent")
        assertEquals(listOf(0L, 590_000L, 1_188_000L), f.od.heard)
        f.runScope.cancel()
    }

    /** Once the models are here, the first 2 minutes can be heard on the device first: the lines shown, nothing saved or sent. */
    @Test fun theFirstTwoMinutesCanBeTriedBeforeTheRun() = runDesktopComposeUiTest(width = 412, height = 900) {
        val f = Fixture(onDevice = true, withGemini = false)
        show(f)
        tap("subtitles-transcribe")
        waitTag("subtitles-transcribe-confirm")
        tap("subtitles-transcribe-lang-zh")
        waitTag("subtitles-transcribe-models-download")
        onNodeWithTag("subtitles-transcribe-try").assertDoesNotExist()
        tap("subtitles-transcribe-models-download")
        waitTag("subtitles-transcribe-try")
        tap("subtitles-transcribe-try")
        waitTag("subtitles-transcribe-try-heard")
        onNodeWithTag("subtitles-transcribe-try-lead").assertTextEquals("What it heard in the first 2 minutes — nothing is saved:")
        onNodeWithTag("subtitles-transcribe-try-line-0").assertTextEquals("0:00  第1段")
        assertEquals(listOf(0L), f.od.heard, "the start of the video, once")
        assertTrue(f.sent.isEmpty(), "nothing sent")
        onNodeWithTag("subtitles-transcribe-start").assertIsEnabled()
        tap("subtitles-transcribe-lang-ko")
        tap("subtitles-transcribe-lang-zh")
        onNodeWithTag("subtitles-transcribe-try-heard").assertDoesNotExist()
        f.runScope.cancel()
    }

    /** With Gemini set up and the models not here, Gemini is chosen; the device is offered first and can be picked. */
    @Test fun withGeminiTheDeviceIsOfferedFirstAndEitherCanBeChosen() = runDesktopComposeUiTest(width = 412, height = 900) {
        val f = Fixture(onDevice = true)
        show(f)
        tap("subtitles-transcribe")
        waitTag("subtitles-transcribe-confirm")
        tap("subtitles-transcribe-lang-zh")
        waitTag("subtitles-transcribe-engine")
        onNodeWithTag("subtitles-transcribe-engine-gemini").assert(selected)
        val left = { tag: String -> onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot.left }
        assertTrue(left("subtitles-transcribe-engine-on-device") < left("subtitles-transcribe-engine-gemini"), "free first")
        onNodeWithTag("subtitles-transcribe-models").assertDoesNotExist()
        tap("subtitles-transcribe-engine-on-device")
        waitTag("subtitles-transcribe-models")
        onNodeWithTag("subtitles-transcribe-start").assertIsNotEnabled()
        tap("subtitles-transcribe-engine-gemini")
        onNodeWithTag("subtitles-transcribe-models").assertDoesNotExist()
        onNodeWithTag("subtitles-transcribe-facts").assertTextEquals("25 min of sound · 3 Gemini requests · only the sound is sent")
        tap("subtitles-transcribe-lang-en")
        onNodeWithTag("subtitles-transcribe-engine").assertDoesNotExist()
        tap("subtitles-transcribe-start")
        waitTag("subtitles-doc-facts")
        assertEquals(3, f.sent.size)
        assertTrue(f.od.heard.isEmpty())
        f.runScope.cancel()
    }

    /** A language below the bar: Gemini stays chosen, the device comes after it, labeled, and says so once picked. */
    @Test fun belowTheBarTheDeviceIsALabeledChoiceAfterGemini() = runDesktopComposeUiTest(width = 412, height = 900) {
        val f = Fixture(onDevice = true)
        show(f)
        tap("subtitles-transcribe")
        waitTag("subtitles-transcribe-confirm")
        tap("subtitles-transcribe-lang-ja")
        waitTag("subtitles-transcribe-engine")
        onNodeWithTag("subtitles-transcribe-engine-gemini").assert(selected)
        val box = { tag: String -> onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot }
        val (g, d) = box("subtitles-transcribe-engine-gemini") to box("subtitles-transcribe-engine-on-device")
        assertTrue(g.top < d.top || g.left < d.left, "Gemini first")
        onNodeWithTag("subtitles-transcribe-engine-on-device").assertTextContains("Less accurate", substring = true)
        onNodeWithTag("subtitles-transcribe-engine-below").assertDoesNotExist()
        onNodeWithTag("subtitles-transcribe-engine-score").assertDoesNotExist()
        tap("subtitles-transcribe-engine-on-device")
        waitTag("subtitles-transcribe-engine-below")
        onNodeWithTag("subtitles-transcribe-engine-score").assertTextEquals("Measured CER: 8.8 % on this device, 6.2 % allowed. Gemini: 3.2 %.")
        f.runScope.cancel()
    }

    /** A passed choice (English with a larger model): after Gemini, "Bigger / slower", with its score and no warning. */
    @Test fun aPassedChoiceIsBiggerOrSlowerNotLessAccurate() = runDesktopComposeUiTest(width = 412, height = 900) {
        val f = Fixture(onDevice = true, qwen = true)
        show(f)
        tap("subtitles-transcribe")
        waitTag("subtitles-transcribe-confirm")
        tap("subtitles-transcribe-lang-en")
        waitTag("subtitles-transcribe-engine")
        onNodeWithTag("subtitles-transcribe-engine-gemini").assert(selected)
        onNodeWithTag("subtitles-transcribe-engine-on-device").assertTextEquals("On this device · Free · Bigger / slower")
        tap("subtitles-transcribe-engine-on-device")
        waitTag("subtitles-transcribe-engine-score")
        onNodeWithTag("subtitles-transcribe-engine-score").assertTextEquals("Measured WER: 4.7 % on this device, 5.3 % allowed. Gemini: 2.3 %.")
        onNodeWithTag("subtitles-transcribe-engine-below").assertDoesNotExist()
        f.runScope.cancel()
    }

    /**
     * Two speech models for Chinese: one chip each with its size — the default before Gemini, the larger choice after it;
     * the picked choice is what the card downloads and what the job hears with.
     */
    @Test fun twoSpeechModelsForALanguageAreTwoChipsAndThePickedOneHears() = runDesktopComposeUiTest(width = 412, height = 900) {
        val f = Fixture(onDevice = true, qwen = true)
        show(f)
        tap("subtitles-transcribe")
        waitTag("subtitles-transcribe-confirm")
        tap("subtitles-transcribe-lang-zh")
        waitTag("subtitles-transcribe-engine")
        onNodeWithTag("subtitles-transcribe-engine-gemini").assert(selected)
        onNodeWithTag("subtitles-transcribe-engine-on-device").assertDoesNotExist()
        onNodeWithTag("subtitles-transcribe-engine-on-device-sense-voice").assertTextEquals("On this device · Light · 0 KB")
        onNodeWithTag("subtitles-transcribe-engine-on-device-qwen3-asr").assertTextEquals("On this device · Best · 0 KB")
        val left = { tag: String -> onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot }
        val (light, gemini, best) = listOf("sense-voice", "gemini", "qwen3-asr").map { left("subtitles-transcribe-engine" + if (it == "gemini") "-gemini" else "-on-device-$it") }
        assertTrue(light.left < gemini.left || light.top < gemini.top, "the default first")
        assertTrue(gemini.left < best.left || gemini.top < best.top, "the choice after Gemini")
        tap("subtitles-transcribe-engine-on-device-qwen3-asr")
        waitTag("subtitles-transcribe-models")
        onNodeWithTag("subtitles-transcribe-engine-on-device-qwen3-asr").assert(selected)
        onNodeWithTag("subtitles-transcribe-engine-score").assertTextEquals("Measured CER: 7.2 % on this device, 39.1 % allowed. Gemini: 36.1 %.")
        onNodeWithTag("subtitles-transcribe-engine-below").assertDoesNotExist()
        tap("subtitles-transcribe-models-download")
        waitTag("subtitles-transcribe-models-ready")
        assertTrue(f.od.store.ready(f.od.catalog.asrPairFor("zh", "qwen3-asr")))
        assertFalse(f.od.store.ready(f.od.catalog.asrPairFor("zh")), "SenseVoice is not fetched for a run that does not use it")
        tap("subtitles-transcribe-start")
        waitTag("subtitles-doc-facts")
        assertTrue(f.sent.isEmpty(), "nothing sent")
        assertEquals(listOf("qwen3-asr", "qwen3-asr", "qwen3-asr"), f.od.heardWith)
        f.runScope.cancel()
    }
}
