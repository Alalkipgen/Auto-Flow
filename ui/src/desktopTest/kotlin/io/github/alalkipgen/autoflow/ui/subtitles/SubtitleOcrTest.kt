package io.github.alalkipgen.autoflow.ui.subtitles

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.Usage
import io.github.alalkipgen.autoflow.ai.ocr.OcrProvider
import io.github.alalkipgen.autoflow.ai.usage.UsageCounter
import io.github.alalkipgen.autoflow.core.CoreResult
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
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleCue
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleDoc
import io.github.alalkipgen.autoflow.media.playback.MoviePhase
import io.github.alalkipgen.autoflow.media.playback.MovieSnapshot
import io.github.alalkipgen.autoflow.ui.BurmeseTestFont
import io.github.alalkipgen.autoflow.ui.i18n.LocalUiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.My
import io.github.alalkipgen.autoflow.ui.i18n.UiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.jobs.DesktopAiJobRunner
import io.github.alalkipgen.autoflow.ui.jobs.RecapJobProcessor
import io.github.alalkipgen.autoflow.ui.projects.CurrentProject
import io.github.alalkipgen.autoflow.ui.projects.DashboardModel
import io.github.alalkipgen.autoflow.ui.projects.OpenProject
import io.github.alalkipgen.autoflow.ui.projects.ProjectIndex
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import io.github.alalkipgen.autoflow.ui.settings.FakePicker
import io.github.alalkipgen.autoflow.ui.settings.SettingsStore
import io.github.alalkipgen.autoflow.ui.textFitProblems
import io.github.alalkipgen.autoflow.ui.theme.LocalUiFontFamily
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlin.test.*

/**
 * Read burned-in subtitles on the source card — the confirm card (nothing sent),
 * the job with progress, Pause / Resume / Cancel, Done = a new `ocr` version; flag off = no button.
 */
@OptIn(ExperimentalTestApi::class, ExperimentalCoroutinesApi::class)
class SubtitleOcrTest {
    private companion object {
        val WORDS = listOf("Morning", "Coffee", "Rain", "Window", "Garden", "Pencil", "Rocket", "Silver", "Tunnel", "Violet", "Harbor", "Meadow")
    }

    @BeforeTest fun setupDispatcher() { Dispatchers.setMain(Dispatchers.Unconfined) }
    @AfterTest fun resetDispatcher() { Dispatchers.resetMain() }

    private inner class Fixture(withDoc: Boolean = false, gemini: Boolean = true, val burned: Boolean = true, val everySecond: Boolean = false,
        onDevice: Boolean = false, budget: io.github.alalkipgen.autoflow.core.recap.RunBudget = io.github.alalkipgen.autoflow.core.recap.RunBudget()) {
        val fs = InMemoryFileSystem(); val store = ProjectStore(fs); val current = CurrentProject()
        val index = ProjectIndex(fs, "/app/projects.json")
        val dir = "/p/Film.autoflow"
        val session = ProjectSession(fs, store, index, current)
        val settings = SettingsStore(fs, "/app/s.json")
        val usage = UsageCounter(fs, "/app/usage.json")
        val sent = mutableListOf<Long>()
        var gate: Pair<Int, CompletableDeferred<Unit>>? = null
        /** Burned in: "Hello there." 1.0–3.0 s, "Second line" 6.0–7.5 s ([everySecond]: a new word every second — two sheets). */
        fun truth(at: Long) = if (!burned) "" else if (everySecond) WORDS.getOrNull((at / 1_000).toInt()).orEmpty() else when (at) { in 1_000 until 3_000 -> "Hello there."; in 6_000 until 7_500 -> "Second line"; else -> "" }
        val reader = object : OcrProvider {
            override suspend fun readStrips(sheet: ByteArray, mime: String, rows: Int, ask: List<Int>, note: String?): AiResult<JsonElement> {
                sent += OcrFakes.start(sheet)
                val n = sent.size
                gate?.takeIf { it.first == n }?.second?.await()
                val strips = ask.joinToString(",") { k -> """{"n":$k,"text":${Json.encodeToString(String.serializer(), OcrFakes.time(sheet, k)?.let(::truth) ?: "")}}""" }
                return AiResult.Ok(Json.parseToJsonElement("""{"strips":[$strips]}"""), Usage("gemini-test"))
            }
        }
        var old: ArtifactId? = null
        init {
            val created = (store.create(dir, "Film", Mode.SUBTITLES) as CoreResult.Ok).value
            if (withDoc) {
                val doc = SubtitleDoc(source = SubtitleDoc.SOURCE_SRT, nextId = 2, cues = listOf(SubtitleCue("c1", 1_000, 2_000, "Old line")))
                old = (ArtifactStore(fs, dir).put(CoreJson.encodeToString(SubtitleDoc.serializer(), doc).encodeToByteArray(), ArtifactKind.SUBTITLES, "json") as CoreResult.Ok).value.id
            }
            val project = created.copy(subtitles = SubtitlesTool(video = SourceVideo("source/movie.mp4", 9, 12_300, 1280, 720, 24.0), current = old))
            current.set(OpenProject(dir, (store.save(dir, project) as CoreResult.Ok).value))
        }
        val runScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        /** The models' scope: not [Dispatchers.Main], and cancelled with [runScope], so a model coroutine still waiting when the
         *  test ends never touches Main after [resetDispatcher] (it would fail whichever test runs next). */
        val uiScope = CoroutineScope(SupervisorJob(runScope.coroutineContext[Job]) + Dispatchers.Unconfined)
        val od = OnDeviceFakes(fs, ::truth)
        val device = if (onDevice) od.ocr(uiScope) else null
        val videoOcr = VideoOcr(session, fs, null, reader.takeIf { gemini }, cutter = OcrFakes.cutter(fs), scanner = OcrFakes.scanner(fs, ::truth),
            onDevice = device, stripCutter = od.stripCutter)
        val jobs = AiJobStore(fs, "/app/ai-jobs")
        val runner = DesktopAiJobRunner(jobs, runScope, RecapJobProcessor({ null }, { null }, ocr = { videoOcr }), pacer = { RpmPacer(6_000) })
        val model = SubtitlesModel(session, fs, DashboardModel(fs, store, index, settings, FakePicker(), current), null, uiScope, probe = { null })
        val editor = SubtitleEditorModel(session, fs, uiScope)
        val ocr = SubtitleOcrModel(session, videoOcr, runner, usage, uiScope, onDevice = device, budget = { budget })
        fun tool() = (store.open(dir) as CoreResult.Ok).value.subtitles!!
        fun doc(id: ArtifactId): SubtitleDoc =
            CoreJson.decodeFromString(SubtitleDoc.serializer(), (ArtifactStore(fs, dir).readBytes(id) as CoreResult.Ok).value.decodeToString())
    }

    private val noDecoder: SubtitlePlayer = { _, _, m, report ->
        LaunchedEffect(Unit) { report(MovieSnapshot(phase = MoviePhase.FAILED, problem = "no decoder")) }
        Box(m)
    }

    private fun ComposeUiTest.show(f: Fixture, language: UiLanguage = UiLanguage.ENGLISH, font: Float = 1f, flag: Boolean = true) = setContent {
        CompositionLocalProvider(LocalDensity provides Density(1f, font), LocalUiLanguage provides language, LocalUiFontFamily provides BurmeseTestFont.family,
            LocalSubtitleOcr provides f.ocr.takeIf { flag }) {
            SubtitlesScreen(f.model, f.session, f.editor, player = noDecoder)
        }
    }

    private fun ComposeUiTest.tap(tag: String) = onNodeWithTag(tag).performScrollTo().performMouseInput { click() }
    private fun ComposeUiTest.waitTag(tag: String, ms: Long = 10_000) = waitUntil(timeoutMillis = ms) { onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }

    @Test fun confirmFirstThenTheJobMakesAnOcrVersionTheEditorOpens() = runDesktopComposeUiTest(width = 412, height = 900) {
        val f = Fixture()
        runBlocking { repeat(2) { f.usage.record("gemini-test") } }
        show(f)
        // Its ≈ range under the button, before anything is planned — 12.3 s × 107, × 0.8 … 1.3; 37 % of 3 sheets
        waitTag("subtitles-cost-ocr")
        onNodeWithTag("subtitles-cost-ocr").assertTextEquals("About 1,053–1,711 tokens · 2 requests")
        assertTrue(onNodeWithTag("subtitles-ocr").fetchSemanticsNode().boundsInRoot.top < onNodeWithTag("subtitles-cost-ocr").fetchSemanticsNode().boundsInRoot.top)
        assertTrue(onNodeWithTag("subtitles-cost-free").fetchSemanticsNode().boundsInRoot.top < onNodeWithTag("subtitles-ocr").fetchSemanticsNode().boundsInRoot.top)
        tap("subtitles-ocr")
        waitTag("subtitles-ocr-confirm")
        onNodeWithTag("subtitles-ocr-facts").assertTextEquals("1 min of video · at most 3 Gemini requests (fewer when a subtitle stays) · only the bottom of the picture is sent")
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("Today: 2 requests.").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("subtitles-ocr-hint").assertDoesNotExist() // said with the result instead
        onNodeWithTag("subtitles-ocr-again").assertDoesNotExist()
        onNodeWithTag("subtitles-ocr").assertIsNotEnabled()
        assertTrue(f.sent.isEmpty() && f.jobs.loadAll().isEmpty(), "nothing is sent or queued before Start")
        tap("subtitles-ocr-back")
        onNodeWithTag("subtitles-ocr-confirm").assertDoesNotExist()

        tap("subtitles-ocr")
        waitTag("subtitles-ocr-start")
        tap("subtitles-ocr-start")
        waitTag("subtitles-doc-facts")
        onNodeWithTag("subtitles-doc-facts").assertTextContains("2 lines", substring = true)
        onNodeWithTag("subtitles-doc-facts").assertTextContains("read from the picture", substring = true)
        waitTag("subtitles-ocr-notice")
        onNodeWithTag("subtitles-ocr-notice").assertTextContains("Done: 2 lines read from the picture", substring = true)
        onNodeWithTag("subtitles-ocr-notice").assertTextContains("Signs and titles in the film can come in as lines too: check them.", substring = true)
        assertEquals(listOf(0L), f.sent, "one sheet holds every change")
        assertEquals(AiJobState.DONE, f.jobs.loadAll().single().state)
        val doc = f.doc(f.tool().current!!)
        assertEquals(SubtitleDoc.SOURCE_OCR, doc.source)
        assertEquals(listOf("Hello there.", "Second line"), doc.cues.map { it.text })
        f.runScope.cancel()
    }

    @Test fun pauseKeepsTheReadSheetAndResumeSendsOnlyTheRest() = runDesktopComposeUiTest(width = 412, height = 900) {
        val f = Fixture(everySecond = true)
        f.gate = 1 to CompletableDeferred()
        show(f)
        tap("subtitles-ocr")
        waitTag("subtitles-ocr-start")
        tap("subtitles-ocr-start")
        waitUntil(timeoutMillis = 10_000) { onAllNodesWithText("Reading the picture: part 1 of 3").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("subtitles-ocr").assertIsNotEnabled()
        tap("subtitles-ocr-pause")
        onNodeWithTag("subtitles-ocr-pause").assertIsNotEnabled()
        f.gate!!.second.complete(Unit)
        waitTag("subtitles-ocr-resume")
        onNodeWithTag("subtitles-ocr-progress").assertTextEquals("Paused: 1 of 3 parts saved.")
        onNodeWithTag("subtitles-ocr-resume").assertTextEquals("Resume 2 remaining")
        assertEquals(1, f.sent.size)
        assertNull(f.tool().current, "nothing changes before every sheet is read")
        tap("subtitles-ocr-resume")
        waitTag("subtitles-doc-facts")
        assertEquals(listOf(0L, 10_000L), f.sent, "the saved sheet was not sent again")
        f.runScope.cancel()
    }

    @Test fun cancelKeepsTheSubtitlesAndAgainSaysItMakesANewVersion() = runDesktopComposeUiTest(width = 412, height = 900) {
        val f = Fixture(withDoc = true, everySecond = true)
        f.gate = 1 to CompletableDeferred()
        show(f)
        waitTag("subtitles-change-source")
        tap("subtitles-change-source")
        tap("subtitles-ocr")
        waitTag("subtitles-ocr-again")
        tap("subtitles-ocr-start")
        waitTag("subtitles-ocr-cancel")
        tap("subtitles-ocr-cancel")
        waitTag("subtitles-ocr-notice")
        onNodeWithTag("subtitles-ocr-notice").assertTextEquals("Reading cancelled. Your subtitles did not change.")
        f.gate!!.second.complete(Unit)
        waitUntil(timeoutMillis = 5_000) { f.jobs.loadAll().single().state == AiJobState.CANCELLED }
        assertEquals(f.old, f.tool().current)
        f.runScope.cancel()
    }

    @Test fun aReadPastTheRunBudgetIsRefusedAtStartAndOneUnderItTakesTheCapIntoItsJob() {
        // The confirm card's run is ≈ 1,053–1,711 tokens (see above): a 1,000-token cap refuses it before anything is queued.
        val f = Fixture(budget = io.github.alalkipgen.autoflow.core.recap.RunBudget(limitTokens = 1_000))
        f.ocr.ask()
        assertEquals(1_711L, f.ocr.confirmCost?.highTokens)
        assertNull(f.ocr.start())
        val notice = f.ocr.state.value.notice
        assertEquals(UiText.RUN_BUDGET_OVER, notice?.key)
        assertEquals("Up to 1,711 tokens is more than your budget of 1,000 a run (Settings → AI). Raise the budget to start this run.",
            notice?.text(UiLanguage.ENGLISH))
        assertTrue(f.sent.isEmpty() && f.jobs.loadAll().isEmpty(), "nothing is sent or queued past the cap")
        f.runScope.cancel()
        // Under the cap the job carries it, and each sheet's share of the high end, for the per-item check.
        val g = Fixture(budget = io.github.alalkipgen.autoflow.core.recap.RunBudget(limitTokens = 5_000))
        g.ocr.ask()
        runBlocking { g.ocr.start()?.join() }
        val job = g.jobs.loadAll().single()
        assertEquals(AiJobState.DONE, job.state)
        assertEquals(5_000L, job.limitTokens)
        assertEquals(io.github.alalkipgen.autoflow.core.recap.BudgetCheck.perItem(1_711, g.videoOcr.plan(g.tool().video!!).starts.size), job.itemHighTokens)
        assertNull(job.budgetStop)
        g.runScope.cancel()
    }

    @Test fun flagOffHasNoButtonAndNothingFoundOrNoGeminiSaysSo() {
        runDesktopComposeUiTest(width = 360, height = 900) {
            val f = Fixture()
            show(f, flag = false)
            waitTag("subtitles-source")
            onNodeWithTag("subtitles-ocr").assertDoesNotExist()
            f.runScope.cancel()
        }
        runDesktopComposeUiTest(width = 360, height = 900) {
            val f = Fixture(burned = false)
            show(f)
            tap("subtitles-ocr")
            waitTag("subtitles-ocr-start")
            tap("subtitles-ocr-start")
            waitTag("subtitles-ocr-notice")
            onNodeWithTag("subtitles-ocr-notice").assertTextEquals("No subtitles were found in the picture. Your subtitles did not change.")
            assertEquals(1, f.sent.size)
            assertNull(f.tool().current)
            f.runScope.cancel()
        }
        val g = Fixture(gemini = false)
        g.ocr.ask()
        assertEquals(UiText.V3_SUB_NO_GEMINI, g.ocr.state.value.notice?.key)
        assertTrue(g.jobs.loadAll().isEmpty())
        g.runScope.cancel()
    }

    @Test fun sourceConfirmAndJobCardsFit() {
        for (width in listOf(360, 1024)) for (font in listOf(1f, 2f)) for (language in UiLanguage.entries) {
            runDesktopComposeUiTest(width = width, height = 900) {
                val f = Fixture(withDoc = true)
                f.gate = 1 to CompletableDeferred()
                show(f, language, font)
                waitTag("subtitles-change-source")
                tap("subtitles-change-source")
                assertIconButton("subtitles-ocr", UiText.SUB_OCR, language)
                assertEquals(emptyList(), textFitProblems(width, font, strict = true), "$width × $font × $language source")
                tap("subtitles-ocr")
                waitTag("subtitles-ocr-again")
                assertCardIcon("subtitles-ocr-confirm", My.breakSyllables(UiText.SUB_OCR.text(language)), 44f, "glass-dialog-tile")
                assertIconButton("subtitles-ocr-start", UiText.START, language)
                assertEquals(emptyList(), textFitProblems(width, font, strict = true), "$width × $font × $language confirm")
                tap("subtitles-ocr-start")
                waitTag("subtitles-ocr-pause")
                assertEquals(emptyList(), textFitProblems(width, font, strict = true), "$width × $font × $language running")
                f.gate!!.second.complete(Unit)
                // The result says the film's own text can come in too (no longer on the confirm).
                waitTag("subtitles-ocr-notice", 20_000)
                assertEquals(emptyList(), textFitProblems(width, font, strict = true), "$width × $font × $language done")
                f.runScope.cancel()
            }
        }
    }
    /** No Gemini key — Chinese subtitles are read on this device once its model is downloaded; nothing is sent. */
    @Test fun chineseSubtitlesAreReadFreeOnThisDeviceOnceTheModelIsDownloaded() = runDesktopComposeUiTest(width = 412, height = 900) {
        val f = Fixture(gemini = false, onDevice = true)
        show(f)
        waitTag("subtitles-ocr-free")
        onNodeWithTag("subtitles-ocr-free").assertTextEquals("Chinese subtitles: free on this device, nothing is sent")
        tap("subtitles-ocr")
        waitTag("subtitles-ocr-confirm")
        onNodeWithTag("subtitles-ocr-engine-on-device").assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "selected"))
        onNodeWithTag("subtitles-ocr-facts").assertTextEquals("1 min of video · read on this device · free, nothing is sent")
        onNodeWithTag("subtitles-ocr-chinese-only").assertDoesNotExist()
        onNodeWithTag("subtitles-ocr-below").assertTextEquals("On this device reads Chinese subtitles; EN too, less accurate than AI (check the text after). For other languages choose AI.")
        onNodeWithTag("subtitles-ocr-start").assertIsNotEnabled()
        tap("subtitles-ocr-models-download")
        waitTag("subtitles-ocr-models-ready")
        tap("subtitles-ocr-start")
        waitTag("subtitles-ocr-notice")
        val st = f.doc(f.tool().current!!)
        assertEquals(listOf("Hello there.", "Second line"), st.cues.map { it.text })
        assertTrue(f.sent.isEmpty(), "nothing sent")
        assertEquals(listOf(0L, 1_000L, 3_000L, 6_000L, 7_500L), f.od.read)
        f.runScope.cancel()
    }

    /** With Gemini and the model not here, Gemini is chosen and the device is offered first; Gemini sends as before. */
    @Test fun withGeminiTheDeviceIsOfferedFirstAndGeminiStillReads() = runDesktopComposeUiTest(width = 412, height = 900) {
        val f = Fixture(onDevice = true)
        show(f)
        tap("subtitles-ocr")
        waitTag("subtitles-ocr-engine")
        onNodeWithTag("subtitles-ocr-engine-gemini").assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "selected"))
        onNodeWithTag("subtitles-ocr-models").assertDoesNotExist()
        tap("subtitles-ocr-engine-on-device")
        waitTag("subtitles-ocr-models")
        onNodeWithTag("subtitles-ocr-start").assertIsNotEnabled()
        tap("subtitles-ocr-engine-gemini")
        tap("subtitles-ocr-start")
        waitTag("subtitles-ocr-notice")
        assertEquals(1, f.sent.size)
        assertTrue(f.od.read.isEmpty())
        f.runScope.cancel()
    }
}
