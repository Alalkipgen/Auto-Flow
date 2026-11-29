package io.github.alalkipgen.autoflow.ui.recap

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import io.github.alalkipgen.autoflow.core.store.ProjectStore
import io.github.alalkipgen.autoflow.platform.JvmFs
import io.github.alalkipgen.autoflow.ui.BurmeseTestFont
import io.github.alalkipgen.autoflow.ui.components.LocalCompact
import io.github.alalkipgen.autoflow.ui.i18n.*
import io.github.alalkipgen.autoflow.ui.projects.*
import io.github.alalkipgen.autoflow.ui.shell.*
import io.github.alalkipgen.autoflow.ui.textFitProblems
import io.github.alalkipgen.autoflow.ui.theme.LocalUiFontFamily
import kotlinx.coroutines.*
import java.io.File
import java.nio.file.Files
import kotlin.test.*

/**
 * UI clean-up 3 (D-130): Movie Recap's rules sit behind ⓘ buttons (Split card, clips) instead of captions
 * on the screen; each ⓘ opens its rule and closes again, at 360 dp in Burmese (font 1.3) and English, and nothing is written.
 */
@OptIn(ExperimentalTestApi::class)
class RecapCleanTest {
    private fun ComposeUiTest.absent(text: String) =
        onAllNodes(hasText(text, substring = true) or hasText(My.breakSyllables(text), substring = true)).assertCountEquals(0)

    private fun ComposeUiTest.info(tag: String, text: String, width: Int, font: Float) {
        onNodeWithTag(tag).performScrollTo().assertIsDisplayed().performMouseInput { click() }
        waitForIdle()
        onNodeWithTag("info-dialog").assertExists()
        onNodeWithText(My.breakSyllables(text)).assertIsDisplayed()
        assertEquals(emptyList(), textFitProblems(width, font), tag)
        onNodeWithTag("info-close").performMouseInput { click() }
        waitForIdle()
        onNodeWithTag("info-dialog").assertDoesNotExist()
    }

    private fun screen(step: RecapStep, body: ComposeUiTest.(UiLanguage, Float) -> Unit) {
        for ((language, font) in listOf(UiLanguage.BURMESE to 1.3f, UiLanguage.ENGLISH to 1f)) runDesktopComposeUiTest(width = 360, height = 760) {
            val fixture = QaRecapFixture.create(Files.createTempDirectory("ui-clean-recap").toFile())
            val before = File(fixture.dir, "project.json").readBytes()
            val fs = JvmFs(); val current = CurrentProject().apply { set(OpenProject(fixture.dir.path, fixture.project)) }
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            val model = RecapModel(ProjectSession(fs, ProjectStore(fs), ProjectIndex(fs, File(fixture.dir.parentFile, "index.json").path), current), fs, null, null, scope)
            try {
                setContent { CompositionLocalProvider(LocalCompact provides true, LocalDensity provides Density(1f, font),
                    LocalUiLanguage provides language, LocalUiFontFamily provides BurmeseTestFont.family) {
                    StudioV2Shell(StudioV2Dest.PROJECTS, {}, 0, 360f) { StudioRecapScreen(model, step, 360f, {}, RecapNavigation({}, {}, {})) }
                } }
                waitForIdle()
                body(language, font)
                assertContentEquals(before, File(fixture.dir, "project.json").readBytes())
            } finally { scope.cancel() }
        }
    }

    @Test fun sourceScanRuleIsBehindTheSplitCardsInfo() = screen(RecapStep.SOURCE) { language, font ->
        absent(UiText.V3_SCAN_HINT.text(language))
        onNodeWithTag("source-scan").performScrollTo().assertIsDisplayed()
        info("source-split-info", UiText.V3_SCAN_HINT.text(language), 360, font)
    }

    @Test fun clipRulesAreBehindOneInfo() = screen(RecapStep.VOICE) { language, font ->
        onNodeWithTag("voice-open-0").performScrollTo().performMouseInput { click() }
        waitForIdle()
        onNodeWithTag("block-clips-edit").performScrollTo().performMouseInput { click() }
        waitForIdle()
        absent(UiText.V3_CLIP_MERGE_HINT.text(language))
        info("clip-info", UiText.V3_CLIP_MERGE_HINT.text(language), 360, font)
        onNodeWithTag("glass-dialog").assertExists()
        onNodeWithTag("block-clips-discard").performMouseInput { click() }
        waitForIdle()
    }
}
