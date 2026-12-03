package io.github.alalkipgen.autoflow.ui.home

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import io.github.alalkipgen.autoflow.ui.BurmeseTestFont
import io.github.alalkipgen.autoflow.ui.i18n.*
import io.github.alalkipgen.autoflow.ui.shell.*
import io.github.alalkipgen.autoflow.ui.theme.LocalUiFontFamily
import kotlin.test.*

/**
 * F5 U-7 (D-224): Home shows working tools only. A tool that cannot run here (its callback is null) has no tile at all —
 * no muted Planned placeholder — on the phone column and the computer row alike; every tile shown is enabled and opens
 * its tool; the phone's Quick tools heading goes away with its last tile.
 */
@OptIn(ExperimentalTestApi::class)
class HomeWorkingToolsTest {
    private fun ComposeUiTest.home(width: Int, subtitles: (() -> Unit)?, voice: (() -> Unit)?, dubbing: (() -> Unit)?) = setContent {
        CompositionLocalProvider(LocalUiLanguage provides UiLanguage.BURMESE, LocalUiFontFamily provides BurmeseTestFont.family) {
            StudioV2Shell(StudioV2Dest.HOME, {}, 0, width.toFloat()) {
                HomeScreen(jobs = emptyList(), onNewSubtitles = subtitles, onNewVoice = voice, onNewDubbing = dubbing)
            }
        }
    }

    @Test fun onThePhoneOnlyTheToolsThatRunHaveTiles() = runDesktopComposeUiTest(width = 360, height = 1600) {
        var subs = 0
        home(360, subtitles = { subs++ }, voice = null, dubbing = null)
        listOf("home-new-recap", "home-new-mv", "home-subtitles-tool").forEach { onNodeWithTag(it).performScrollTo().assertIsDisplayed().assertIsEnabled() }
        onNodeWithTag("home-quick-tools-tiles").performScrollTo().assertIsDisplayed()
        listOf("home-dubbing", "home-voice-tool").forEach { onNodeWithTag(it).assertDoesNotExist() }
        val planned = io.github.alalkipgen.autoflow.ui.components.StudioStatus.PLANNED.label(UiLanguage.BURMESE)
        onAllNodesWithText(planned, substring = true).assertCountEquals(0)
        onNodeWithTag("home-subtitles-tool").performMouseInput { click() }
        assertEquals(1, subs)
    }

    @Test fun withNoQuickToolTheHeadingGoesAndTheComputerRowKeepsTheRest() = runDesktopComposeUiTest(width = 1440, height = 900) {
        var dub = 0
        home(1440, subtitles = null, voice = null, dubbing = { dub++ })
        listOf("home-new-recap", "home-new-mv", "home-dubbing").forEach { onNodeWithTag(it).performScrollTo().assertIsDisplayed().assertIsEnabled() }
        listOf("home-voice-tool", "home-subtitles-tool", "home-quick-tools-tiles").forEach { onNodeWithTag(it).assertDoesNotExist() }
        onNodeWithTag("home-dubbing").performMouseInput { click() }
        assertEquals(1, dub)
    }
}
