package io.github.alalkipgen.autoflow.ui.home

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import io.github.alalkipgen.autoflow.core.model.Mode
import io.github.alalkipgen.autoflow.core.model.Ratio
import io.github.alalkipgen.autoflow.ui.components.LocalCompact
import io.github.alalkipgen.autoflow.ui.projects.ProjectEntry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Clock

/** UI clean-up 1: Home shows no greeting, no provider line while AI is ready, and no empty progress bar. */
@OptIn(ExperimentalTestApi::class)
class HomeCleanTest {
    private fun entry(accepted: Int, total: Int) =
        ProjectEntry("/p/ps.autoflow", "PS Test", Mode.MUSIC_VIDEO, Ratio.R16_9, accepted, total, Clock.System.now())

    private fun ComposeUiTest.home(aiWarning: String?, recent: List<ProjectEntry> = emptyList(), onSettings: () -> Unit = {}) = setContent {
        CompositionLocalProvider(LocalCompact provides true, LocalDensity provides Density(1f, 1f)) {
            HomeScreen(aiWarning = aiWarning, recent = recent, jobs = emptyList(), onOpenSettings = onSettings)
        }
    }

    private val progress = SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)

    @Test fun noAiLineWhileAiIsReady() = runDesktopComposeUiTest(width = 360, height = 760) {
        home(aiWarning = null)
        onNodeWithTag("home-header").assertIsDisplayed()
        onNodeWithTag("home-ai-warning").assertDoesNotExist()
        onAllNodes(hasText("●", substring = true)).assertCountEquals(0)
        onAllNodes(hasText("What will you make", substring = true)).assertCountEquals(0)
    }

    /** A newer release is one Home line; it opens the release page, Later hides it. */
    @Test fun aNewerReleaseOpensItsPageOrWaits() = runDesktopComposeUiTest(width = 360, height = 760) {
        var update by mutableStateOf<io.github.alalkipgen.autoflow.ui.settings.UpdateNotice?>(null)
        var opened = 0
        var line by mutableStateOf<String?>(null)
        setContent {
            CompositionLocalProvider(LocalCompact provides true, LocalDensity provides Density(1f, 1f)) {
                HomeScreen(jobs = emptyList(), update = update, updateLine = line, onOpenUpdate = { opened++ }, onDismissUpdate = { update = null })
            }
        }
        onNodeWithTag("home-update").assertDoesNotExist()
        update = io.github.alalkipgen.autoflow.ui.settings.UpdateNotice("1.0.0", "https://alalkipgen.github.io/Auto-Flow/")
        onNodeWithTag("home-update-line").assertDoesNotExist()
        onNodeWithTag("home-update").assertIsDisplayed().assert(hasText("1.0.0", substring = true)).performMouseInput { click() }
        assertEquals(1, opened)
        // One-tap update's progress shows under the notice.
        line = "Downloading the update… 40%"
        onNodeWithTag("home-update-line").assertIsDisplayed().assertTextContains("40%", substring = true)
        onNodeWithTag("home-update-later").assertIsDisplayed().performMouseInput { click() }
        onNodeWithTag("home-update").assertDoesNotExist()
    }

    @Test fun aWarningOpensSettings() = runDesktopComposeUiTest(width = 360, height = 760) {
        var settings = 0
        home(aiWarning = "Gemini API ● No key", onSettings = { settings++ })
        onNodeWithTag("home-ai-warning").assertIsDisplayed().assertTextContains("No key", substring = true).performMouseInput { click() }
        assertEquals(1, settings)
    }

    /** The phone's Continue card and the desktop's Continue cards (≥ HomeWide) alike. */
    @Test fun theContinueBarStartsWithTheFirstAcceptedShot() = listOf(360, 1280).forEach { width ->
        runDesktopComposeUiTest(width = width, height = 760) {
            var accepted by mutableStateOf(0)
            setContent {
                CompositionLocalProvider(LocalCompact provides (width < 600), LocalDensity provides Density(1f, 1f)) {
                    HomeScreen(recent = listOf(entry(accepted, 12)), jobs = emptyList())
                }
            }
            onNodeWithTag("home-continue").assertIsDisplayed()
            onAllNodes(progress).assertCountEquals(0)
            accepted = 3
            waitForIdle()
            onAllNodes(progress).assertCountEquals(1)
            onNode(progress).assert(SemanticsMatcher.expectValue(SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo(.25f, 0f..1f)))
        }
    }
}
