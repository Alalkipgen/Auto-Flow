package io.github.alalkipgen.autoflow.ui.voice

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.config.ToolsConfig
import io.github.alalkipgen.autoflow.core.hash.Sha256
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.model.CleanChoice
import io.github.alalkipgen.autoflow.core.model.Mode
import io.github.alalkipgen.autoflow.core.model.SourceVideo
import io.github.alalkipgen.autoflow.core.model.VoiceTool
import io.github.alalkipgen.autoflow.core.store.ProjectStore
import io.github.alalkipgen.autoflow.media.audio.CleanAudio
import io.github.alalkipgen.autoflow.media.audio.Denoise
import io.github.alalkipgen.autoflow.ui.BurmeseTestFont
import io.github.alalkipgen.autoflow.ui.components.LocalCompact
import io.github.alalkipgen.autoflow.ui.i18n.LocalUiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.My
import io.github.alalkipgen.autoflow.ui.i18n.UiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.media.MediaTasks
import io.github.alalkipgen.autoflow.ui.projects.CurrentProject
import io.github.alalkipgen.autoflow.ui.projects.DashboardModel
import io.github.alalkipgen.autoflow.ui.projects.OpenProject
import io.github.alalkipgen.autoflow.ui.projects.ProjectIndex
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import io.github.alalkipgen.autoflow.ui.settings.BundledConfig
import io.github.alalkipgen.autoflow.ui.settings.FakePicker
import io.github.alalkipgen.autoflow.ui.settings.SettingsStore
import io.github.alalkipgen.autoflow.ui.textFitProblems
import io.github.alalkipgen.autoflow.ui.theme.LocalUiFontFamily
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlin.test.*

/**
 * N-11b (`labs.denoise`, D-187): Speech (RNNoise) under Reduce noise — offered only with the flag, the model and an
 * ffmpeg that has `arnndn` (asked once); chosen, Before / After and Save use the model's chain and their own file
 * name; the flag off again cleans with today's filter. The model is copied once and checked. The switch fits at
 * 360 / 1024 dp × font 1.0 / 2.0 × EN / MY.
 */
@OptIn(ExperimentalTestApi::class)
class VoiceCleanSpeechTest {
    private val modelFile = File("../config/denoise/${Denoise.MODEL}")
    private val modelPath = "/app/denoise/${Denoise.MODEL}"
    private val filtersOut = " ... afftdn            A->A       Denoise audio samples using FFT.\n" +
        " ... arnndn            A->A       Reduce noise from speech using Recurrent Neural Networks model.\n"

    private class Harness(scope: CoroutineScope, filters: String, var model: String?, choice: CleanChoice = CleanChoice()) {
        val fs = InMemoryFileSystem()
        val store = ProjectStore(fs)
        val current = CurrentProject()
        val session = ProjectSession(fs, store, ProjectIndex(fs, "/app/projects.json"), current)
        val calls = mutableListOf<List<String>>()
        val dir = "/p/Talk.autoflow"
        val clean: VoiceCleanModel

        init {
            val created = (store.create(dir, "Talk", Mode.VOICE_AUDIO) as CoreResult.Ok).value
            current.set(OpenProject(dir, (store.save(dir, created.copy(voice = VoiceTool(task = VoiceTool.TASK_CLEAN,
                source = SourceVideo("source/song.wav", 10, 8_000), clean = choice))) as CoreResult.Ok).value))
            val dashboard = DashboardModel(fs, store, ProjectIndex(fs, "/app/projects.json"), SettingsStore(fs, "/app/s.json"), FakePicker(), current)
            val tasks = MediaTasks(null, scope)
            clean = VoiceCleanModel(session, fs, dashboard, FakePicker(), tasks, VoiceExportModel(session, fs, tasks, ToolsConfig(), null, scope),
                ToolsConfig(), scope, { null }, { args, _, _ -> calls += args; 0 to (if (args.contains("-filters")) filters else "") },
                denoise = { model })
        }
    }

    @Test fun speechIsOfferedOnlyWithTheModelAndArnndnAndCleansWithIt() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            // No model (the flag off): not offered, ffmpeg not asked.
            val off = Harness(scope, filtersOut, null)
            off.clean.checkSpeech()!!.join()
            assertFalse(off.clean.speechOffered.value); assertEquals(emptyList(), off.calls)
            // This ffmpeg has no arnndn: not offered.
            val old = Harness(scope, filtersOut.lines().first(), modelPath)
            old.clean.checkSpeech()!!.join()
            assertFalse(old.clean.speechOffered.value)

            val h = Harness(scope, filtersOut, modelPath)
            h.clean.checkSpeech()!!.join(); h.clean.checkSpeech()!!.join()
            assertTrue(h.clean.speechOffered.value)
            assertEquals(1, h.calls.count { "-filters" in it }, "ffmpeg is asked once")
            h.clean.setChoice(CleanChoice(speech = true))
            assertEquals(CleanChoice(speech = true), h.session.open?.project?.voice?.clean)
            h.clean.preview()!!.join()
            assertNull(h.clean.state.value.notice, h.clean.state.value.toString())
            val polish = CleanAudio.speechPolish(modelPath)
            val analysis = h.calls.first { it.takeLast(3) == listOf("-f", "null", "-") && "-filters" !in it }
            assertTrue(polish in analysis[analysis.indexOf("-af") + 1], analysis.toString())
            val after = h.calls.last()
            assertTrue(polish in after[after.indexOf("-filter_complex") + 1], after.toString())
            assertTrue(h.clean.state.value.after!!.endsWith(CleanAudio.fileName("source/song.wav", CleanChoice(speech = true), 10, "wav")))
            assertTrue("-clean-pnsl" in h.clean.state.value.after!!)

            // The flag off again: the saved Speech choice cleans with today's filter, under today's name.
            h.model = null; h.calls.clear()
            h.clean.preview()!!.join()
            assertTrue(h.calls.none { args -> args.any { Denoise.FILTER in it } }, h.calls.toString())
            assertTrue("-clean-pnl" in h.clean.state.value.after!!)
        } finally { scope.cancel() }
    }

    @Test fun theModelIsCopiedOnceAndChecked() {
        val bytes = modelFile.readBytes()
        assertEquals(Denoise.MODEL_SHA256, Sha256.hex(bytes))
        val fs = InMemoryFileSystem()
        var asked = 0
        val shipped = object : BundledConfig {
            override fun modelsJson() = "{}"
            override fun configBytes(name: String): ByteArray? = bytes.takeIf { name == "denoise/${Denoise.MODEL}" }.also { asked++ }
        }
        assertEquals(modelPath, DenoiseModel(fs, "/app/denoise", shipped).path)
        assertContentEquals(bytes, fs.read(modelPath))
        assertEquals(modelPath, DenoiseModel(fs, "/app/denoise", shipped).path)
        assertEquals(1, asked, "a good copy is used as it is")
        fs.writeDurably(modelPath, "broken".encodeToByteArray())
        assertEquals(modelPath, DenoiseModel(fs, "/app/denoise", shipped).path)
        assertContentEquals(bytes, fs.read(modelPath), "a changed copy is written again")
        // Not shipped, not the pinned model, or no app folder: no model.
        assertNull(DenoiseModel(InMemoryFileSystem(), "/app/denoise", BundledConfig { "{}" }).path)
        assertNull(DenoiseModel(InMemoryFileSystem(), "/app/denoise", object : BundledConfig {
            override fun modelsJson() = "{}"
            override fun configBytes(name: String) = bytes.copyOf().also { it[100] = (it[100] + 1).toByte() }
        }).path)
        assertNull(DenoiseModel(InMemoryFileSystem(), null, shipped).path)
    }

    private fun ComposeUiTest.text(tag: String) = onNodeWithTag(tag).fetchSemanticsNode().config[SemanticsProperties.Text].joinToString { it.text }

    @Test fun theSwitchShowsWithTheFlagUnderReduceNoiseAndFitsEveryLayout() {
        for (width in listOf(360, 1024)) for (font in listOf(1f, 2f)) for (language in UiLanguage.entries)
            runDesktopComposeUiTest(width = width, height = 1600) {
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
                try {
                    val h = Harness(scope, filtersOut, modelPath)
                    var flag by mutableStateOf(false)
                    setContent {
                        val open by h.session.state.collectAsState()
                        CompositionLocalProvider(LocalCompact provides (width < 600), LocalDensity provides Density(1f, font),
                            LocalUiLanguage provides language, LocalUiFontFamily provides BurmeseTestFont.family, LocalDenoise provides flag) {
                            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(12.dp)) {
                                CleanStep(h.clean, open?.project?.voice, open?.dir, null, "Talk")
                            }
                        }
                    }
                    val where = "${language.code} $width/$font"
                    waitForIdle()
                    onNodeWithTag("voice-clean-choice-1").assertExists()
                    onNodeWithTag("voice-clean-speech").assertDoesNotExist()
                    assertTrue(h.calls.isEmpty(), "the flag off asks nothing")
                    flag = true
                    waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("voice-clean-speech").fetchSemanticsNodes().isNotEmpty() }
                    val label = text("voice-clean-speech")
                    assertTrue(My.breakSyllables(UiText.VA_SPEECH_DENOISE.text(language)) in label, "$where: $label")
                    assertTrue(My.breakSyllables(UiText.VA_SPEECH_DENOISE_NOTE.text(language)) in label, "$where: $label")
                    onNodeWithTag("voice-clean-speech").assertIsOff()
                        .performSemanticsAction(SemanticsActions.OnClick); waitForIdle()
                    assertEquals(CleanChoice(speech = true), h.session.open?.project?.voice?.clean, where)
                    onNodeWithTag("voice-clean-speech").assertIsOn()
                    assertEquals(emptyList(), textFitProblems(width, font, minNodes = 4), where)
                    // Reduce noise off: no Speech switch.
                    onNodeWithTag("voice-clean-choice-1").performSemanticsAction(SemanticsActions.OnClick); waitForIdle()
                    onNodeWithTag("voice-clean-speech").assertDoesNotExist()
                    flag = false; waitForIdle()
                    onNodeWithTag("voice-clean-choice-1").performSemanticsAction(SemanticsActions.OnClick); waitForIdle()
                    onNodeWithTag("voice-clean-speech").assertDoesNotExist()
                } finally { scope.cancel() }
            }
    }
}
