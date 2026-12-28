package io.github.alalkipgen.autoflow.ui.shell

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import io.github.alalkipgen.autoflow.ui.i18n.LocalUiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.My
import io.github.alalkipgen.autoflow.ui.i18n.UiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Closing the computer app: nothing rendering closes at once; a render asks "Stop the render and close?" (English or
 * Burmese) first, and only Stop and close closes.
 */
@OptIn(ExperimentalTestApi::class)
class CloseGuardTest {
    private var rendering = false
    private var exits = 0
    private val guard = CloseGuard(rendering = { rendering }, exit = { exits++ })

    @Test fun nothingRenderingClosesAtOnce() {
        guard.request()
        assertEquals(1, exits)
        assertFalse(guard.asking)
    }

    @Test fun aRenderAsksBeforeClosing() = runComposeUiTest {
        rendering = true
        setContent { CloseGuardDialog(guard) }
        onNodeWithTag("glass-dialog").assertDoesNotExist()

        runOnIdle { guard.request() }
        onNodeWithText(My.breakSyllables(UiText.CLOSE_RENDER_TITLE.en)).assertExists()
        assertEquals(0, exits)
        onNodeWithTag("close-render-keep").performClick()
        waitForIdle()
        onNodeWithTag("glass-dialog").assertDoesNotExist()
        assertEquals(0, exits, "keeping the render keeps the window")

        runOnIdle { guard.request() }
        onNodeWithTag("close-render-stop").performClick()
        waitForIdle()
        assertEquals(1, exits)
        assertFalse(guard.asking)
    }

    @Test fun theQuestionIsInBurmeseWhenTheAppIs() = runComposeUiTest {
        rendering = true
        guard.request()
        assertTrue(guard.asking)
        setContent { CompositionLocalProvider(LocalUiLanguage provides UiLanguage.BURMESE) { CloseGuardDialog(guard) } }
        onNodeWithText(My.breakSyllables(UiText.CLOSE_RENDER_TITLE.text(UiLanguage.BURMESE))).assertExists()
        onNodeWithText(My.breakSyllables(UiText.CLOSE_RENDER_STOP.text(UiLanguage.BURMESE))).assertExists()
    }
}
