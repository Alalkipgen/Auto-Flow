package io.github.alalkipgen.autoflow.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import io.github.alalkipgen.autoflow.ui.BurmeseTestFont
import io.github.alalkipgen.autoflow.ui.i18n.LocalUiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.My
import io.github.alalkipgen.autoflow.ui.i18n.UiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.textFitProblems
import io.github.alalkipgen.autoflow.ui.theme.LocalUiFontFamily
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * UI clean-up 5 (D-132): a desktop pane's keys sit behind one ⌨ button ("Keyboard shortcuts") instead of a caption
 * line; its dialog lists one shortcut per line and closes again — Burmese at font 1.3 and English at 1.0, 360 dp.
 */
@OptIn(ExperimentalTestApi::class)
class ShortcutsButtonTest {
    @Test fun theKeysAreOneButtonWhoseDialogListsEachShortcut() {
        for ((language, font) in listOf(UiLanguage.BURMESE to 1.3f, UiLanguage.ENGLISH to 1f)) runDesktopComposeUiTest(width = 360, height = 760) {
            val keys = UiText.V3_DUB_SHORTCUTS.text(language)
            setContent {
                CompositionLocalProvider(LocalDensity provides Density(1f, font), LocalUiLanguage provides language,
                    LocalUiFontFamily provides BurmeseTestFont.family) {
                    Box(Modifier.fillMaxSize()) { ShortcutsButton(keys, Modifier.testTag("keys")) }
                }
            }
            onNodeWithTag("keys").assertContentDescriptionEquals(UiText.V3_SHORTCUTS_TITLE.text(language))
            keys.split(" · ").forEach { onAllNodes(hasText(My.breakSyllables(it.trim()))).assertCountEquals(0) }
            onNodeWithTag("keys").performMouseInput { click() }
            waitForIdle()
            onNodeWithTag("info-dialog").assertExists()
            val lines = keys.split(" · ").map { it.trim() }
            assertEquals(3, lines.size)
            lines.forEach { onNodeWithText(My.breakSyllables(it)).assertIsDisplayed() }
            assertEquals(emptyList(), textFitProblems(360, font, minNodes = 4))
            onNodeWithTag("info-close").performScrollTo().performMouseInput { click() }
            waitForIdle()
            onNodeWithTag("info-dialog").assertDoesNotExist()
        }
    }
}
