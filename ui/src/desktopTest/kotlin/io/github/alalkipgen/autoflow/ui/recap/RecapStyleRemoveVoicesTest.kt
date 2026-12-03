package io.github.alalkipgen.autoflow.ui.recap

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.ondevice.ModelFetch
import io.github.alalkipgen.autoflow.core.ondevice.ModelFile
import io.github.alalkipgen.autoflow.core.ondevice.ModelFiles
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceCatalog
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModel
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModelStore
import io.github.alalkipgen.autoflow.ui.BurmeseTestFont
import io.github.alalkipgen.autoflow.ui.components.LocalCompact
import io.github.alalkipgen.autoflow.ui.export.ExportHarness
import io.github.alalkipgen.autoflow.ui.i18n.*
import io.github.alalkipgen.autoflow.ui.ondevice.VoiceRemovals
import io.github.alalkipgen.autoflow.ui.projects.OpenProject
import io.github.alalkipgen.autoflow.ui.shell.*
import io.github.alalkipgen.autoflow.ui.textFitProblems
import io.github.alalkipgen.autoflow.ui.theme.LocalUiFontFamily
import kotlin.test.*

/**
 * F5 U-6d (D-217): Style → Audio → Remove the movie's voices — offered where on-device voice removal is (not without it),
 * off by default; on, the recap saves `audio.removeVoices`, the hint says when the voices are removed and the
 * voice-removal models card is under it. Every text fits on a 360 dp phone.
 */
@OptIn(ExperimentalTestApi::class)
class RecapStyleRemoveVoicesTest {
    @Test fun removeTheMovieVoicesIsOfferedWithOnDeviceVoiceRemovalAndShowsItsModels() {
        val sha = "b".repeat(64)
        val catalog = OnDeviceCatalog(models = listOf(
            OnDeviceModel("spleeter", OnDeviceModel.SEPARATION, files = listOf(ModelFile("vocals.int8.onnx", "https://x/v", 4, sha),
                ModelFile("accompaniment.int8.onnx", "https://x/a", 4, sha))),
            OnDeviceModel("uvr", OnDeviceModel.SEPARATION, files = listOf(ModelFile("UVR_MDXNET_9482.onnx", "https://x/u", 6, sha))),
            OnDeviceModel("vad", OnDeviceModel.VAD, files = listOf(ModelFile("silero_vad.onnx", "https://x/s", 2, sha)))))
        val files = object : ModelFiles {
            override suspend fun download(url: String, to: String, bytes: Long, sha256: String, progress: (Long) -> Unit) = ModelFetch.Failed("offline")
            override fun deleteDir(dir: String) = true
        }
        for ((language, font) in listOf(UiLanguage.ENGLISH to 1f, UiLanguage.BURMESE to 2f)) runDesktopComposeUiTest(width = 360, height = 1400) {
            ExportHarness().use { h ->
                // The movie has a sound (the QA fixture's has none, where the switch is not shown).
                val open = h.session.open!!
                val saved = (h.store.save(open.dir, open.project.copy(recap = open.project.recap!!.copy(
                    movie = open.project.recap!!.movie!!.copy(hasAudio = true)))) as CoreResult.Ok).value
                h.current.set(OpenProject(open.dir, saved))
                assertFalse(h.recap.removeOffered, "no voice removal in this build: not offered")
                val removals = VoiceRemovals(OnDeviceModelStore(InMemoryFileSystem(), "/app/models", files), { catalog }, { 8L shl 30 }, h.scope)
                val model = RecapModel(h.session, h.fs, h.media, null, h.scope, frames = h.frames, removals = removals)
                assertTrue(model.removeOffered)
                setContent { CompositionLocalProvider(LocalCompact provides true, LocalDensity provides Density(1f, font),
                    LocalUiLanguage provides language, LocalUiFontFamily provides BurmeseTestFont.family) {
                    StudioV2Shell(StudioV2Dest.PROJECTS, {}, 0, 360f) {
                        StudioRecapScreen(model, RecapStep.STYLE, 360f, {}, RecapNavigation({}, {}, {}))
                    }
                } }
                fun text(tag: String) = onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().config[SemanticsProperties.Text]
                    .joinToString { it.text }
                onNodeWithTag("style-section-AUDIO").performScrollTo().performMouseInput { click() }; waitForIdle()

                onNodeWithTag("style-remove-voices").performScrollTo().assertIsDisplayed().assertIsOff()
                assertEquals(My.breakSyllables(UiText.RECAP_REMOVE_VOICES_HINT.text(language)), text("style-remove-voices-hint"))
                onNodeWithTag("style-remove-models").assertDoesNotExist()
                assertEquals(emptyList(), textFitProblems(360, font), "off ${language.code}")

                onNodeWithTag("style-remove-voices").performSemanticsAction(SemanticsActions.OnClick)
                waitUntil(timeoutMillis = 5_000) { h.session.open!!.project.recap!!.audio.removeVoices }
                waitForIdle()
                onNodeWithTag("style-remove-voices").assertIsOn()
                assertEquals(My.breakSyllables(UiText.RECAP_REMOVE_VOICES_ON.text(language)), text("style-remove-voices-hint"))
                waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("style-remove-models-download").fetchSemanticsNodes().isNotEmpty() }
                onNodeWithTag("style-remove-models").assertExists()
                assertEquals(emptyList(), textFitProblems(360, font), "on ${language.code}")
            }
        }
    }
}
