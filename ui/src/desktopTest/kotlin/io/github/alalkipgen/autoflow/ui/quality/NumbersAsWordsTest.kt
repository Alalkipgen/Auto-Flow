package io.github.alalkipgen.autoflow.ui.quality

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.TtsProvider
import io.github.alalkipgen.autoflow.ai.VoiceRef
import io.github.alalkipgen.autoflow.ai.fake.FakeTtsProvider
import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.config.ToolsConfig
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.model.ArtifactId
import io.github.alalkipgen.autoflow.core.model.Mode
import io.github.alalkipgen.autoflow.core.model.VoiceTool
import io.github.alalkipgen.autoflow.core.recap.*
import io.github.alalkipgen.autoflow.core.store.ProjectStore
import io.github.alalkipgen.autoflow.core.voice.VoiceTakes
import io.github.alalkipgen.autoflow.ui.BurmeseTestFont
import io.github.alalkipgen.autoflow.ui.components.GlassCard
import io.github.alalkipgen.autoflow.ui.i18n.LocalUiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.UiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.jobs.DesktopAiJobRunner
import io.github.alalkipgen.autoflow.ui.jobs.RecapJobProcessor
import io.github.alalkipgen.autoflow.ui.projects.CurrentProject
import io.github.alalkipgen.autoflow.ui.projects.OpenProject
import io.github.alalkipgen.autoflow.ui.projects.ProjectIndex
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import io.github.alalkipgen.autoflow.ui.textFitProblems
import io.github.alalkipgen.autoflow.ui.theme.LocalUiFontFamily
import io.github.alalkipgen.autoflow.ui.voice.VoiceSpeakJob
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.*

/** P11-5b (next-level §6.2): the project switch, the speech Lexicon it feeds, and a queued / resumed TTS job. */
@OptIn(ExperimentalCoroutinesApi::class, ExperimentalTestApi::class)
class NumbersAsWordsTest {
    private val fs = InMemoryFileSystem()
    private val store = ProjectStore(fs)
    private val current = CurrentProject()
    private val session = ProjectSession(fs, store, ProjectIndex(fs, "/h/projects.json"), current)
    private val dir = "/p/Voice.autoflow"
    private val library = MutableStateFlow(Lexicon(listOf(LexiconEntry("AF", "Auto Flow", inside = false))))
    private val unconfined = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val lock = VoiceLock("gemini", "tts-a", "Kore", "my")

    init {
        val p = (store.create(dir, "Voice", Mode.VOICE_AUDIO) as CoreResult.Ok).value
        val v = VoiceTakes.plan(VoiceTool(task = VoiceTool.TASK_TEXT, text = "AF ၂၀၂၅ ခုနှစ်။", lock = lock), 500, library.value)
        val saved = p.copy(voice = v.copy(parts = v.parts.map { it.copy(take = ArtifactId("au_000000000001")) }))
        store.save(dir, saved)
        current.set(OpenProject(dir, saved))
    }

    private fun speech(enabled: Boolean = true) = SpeechLexicon(library, session, enabled = { enabled }, scope = unconfined)
    private fun voice() = (store.open(dir) as CoreResult.Ok).value.voice!!

    @Test fun theSwitchSavesTheProjectAndAddsNumbersToItsSpeechTextOnly() {
        val s = speech()
        assertEquals("Auto Flow ၂၀၂၅ ခုနှစ်။", s.current().apply("AF ၂၀၂၅ ခုနှစ်။"))
        assertFalse("numbersAsWords" in fs.read("$dir/project.json").decodeToString(), "never written while off")
        assertTrue(s.setNumbers(true))
        assertTrue((store.open(dir) as CoreResult.Ok).value.settings.numbersAsWords)
        assertEquals("Auto Flow နှစ်ထောင့်နှစ်ဆယ့်ငါးခုနှစ်။", s.current().apply("AF ၂၀၂၅ ခုနှစ်။"))
        assertEquals(s.current(), s.lexicon.value, "screens see the same Lexicon")
        assertEquals(1, VoiceTakes.unvoiced(voice(), 500, s.current()), "the take with a number is stale; nothing is re-voiced by itself")
        assertEquals(0, VoiceTakes.unvoiced(voice(), 500, speech(enabled = false).current()), "flag off: the switch does nothing")
        current.set(null)
        assertNull(speech().current().numbers, "no project open")
        assertFalse(speech().setNumbers(true))
    }

    @Test fun aQueuedJobPausedByABusyServiceSpeaksTheWordsWhenResumed() = runTest {
        val jobs = AiJobStore(fs, "/files/ai-jobs")
        val s = speech().also { check(it.setNumbers(true)) }
        val calls = mutableListOf<String>()
        val fake = FakeTtsProvider()
        val tts = object : TtsProvider by fake {
            override suspend fun speak(text: String, voice: VoiceRef, lang: String, style: String?, lockedModel: String?): AiResult<ByteArray> {
                calls += text
                return if (calls.size == 1) AiResult.Failed("http_503", "overloaded") else fake.speak(text, voice, lang, style, lockedModel)
            }
        }
        val job = VoiceSpeakJob(session, fs, tts, ToolsConfig(), { s.current() })
        val request = job.plan(dir)!!
        assertEquals(listOf("Auto Flow နှစ်ထောင့်နှစ်ဆယ့်ငါးခုနှစ်။"), request.parts.map { it.spoken })
        val scope = CoroutineScope(coroutineContext + Job(coroutineContext[Job]))
        val runner = DesktopAiJobRunner(jobs, scope, RecapJobProcessor({ null }, { null }, { null }, { job }), pacer = { RpmPacer(1_000) })
        val id = job.enqueue(runner, dir, request)
        advanceUntilIdle()
        assertEquals(AiJobState.PAUSED, jobs.load(id)!!.state)
        runner.enqueue(jobs.load(id)!!)
        advanceUntilIdle()
        assertEquals(AiJobState.DONE, jobs.load(id)!!.state, jobs.load(id)!!.error)
        assertEquals(List(2) { "Auto Flow နှစ်ထောင့်နှစ်ဆယ့်ငါးခုနှစ်။" }, calls)
        assertEquals(0, VoiceTakes.unvoiced(voice(), 500, s.current()))
        scope.cancel()
    }

    private fun ComposeUiTest.row(s: SpeechLexicon?, language: UiLanguage = UiLanguage.ENGLISH, font: Float = 1f) = setContent {
        CompositionLocalProvider(LocalSpeechLexicon provides s, LocalUiLanguage provides language, LocalDensity provides Density(1f, font),
            LocalUiFontFamily provides BurmeseTestFont.family) {
            Column(Modifier.padding(16.dp)) { GlassCard { NumbersAsWordsRow("va-numbers") } }
        }
    }

    @Test fun theRowTogglesInBothLanguagesAndIsGoneWithTheFlagOff() {
        runDesktopComposeUiTest(width = 412, height = 600) {
            row(speech())
            onNodeWithTag("va-numbers").assertIsOff().assert(hasText(UiText.NUMBERS_WORDS.text(UiLanguage.ENGLISH), substring = true))
            onNodeWithTag("va-numbers").performClick()
            waitUntil(timeoutMillis = 5_000) { (store.open(dir) as CoreResult.Ok).value.settings.numbersAsWords }
            onNodeWithTag("va-numbers").assertIsOn()
        }
        runDesktopComposeUiTest(width = 412, height = 600) {
            row(speech(), UiLanguage.BURMESE)
            onNodeWithTag("va-numbers-info").assert(hasText(io.github.alalkipgen.autoflow.ui.i18n.My.breakSyllables(UiText.NUMBERS_WORDS_INFO.text(UiLanguage.BURMESE)), substring = true))
            onNodeWithTag("va-numbers").assertIsOn().performClick()
            waitUntil(timeoutMillis = 5_000) { !(store.open(dir) as CoreResult.Ok).value.settings.numbersAsWords }
        }
        runDesktopComposeUiTest(width = 412, height = 600) {
            row(null)
            onNodeWithTag("va-numbers").assertDoesNotExist()
        }
    }

    /** Layout matrix (next-level R2): 360 / 412 / 840 / 1024 dp × font 1.0 / 1.3 / 2.0 × EN / MY. */
    @Test fun theRowFitsEveryWidthFontAndLanguage() {
        for (width in listOf(360, 412, 840, 1024)) for (font in listOf(1f, 1.3f, 2f)) for (language in UiLanguage.entries) {
            runDesktopComposeUiTest(width = width, height = 900) {
                row(speech(), language, font)
                onNodeWithTag("va-numbers").assertExists()
                assertEquals(emptyList(), textFitProblems(width, font, strict = true, minNodes = 2), "$width dp × $font × ${language.code}")
            }
        }
    }
}
