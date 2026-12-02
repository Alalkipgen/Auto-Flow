package io.github.alalkipgen.autoflow.ui.manual

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import io.github.alalkipgen.autoflow.ui.BurmeseTestFont
import io.github.alalkipgen.autoflow.ui.components.LocalCompact
import io.github.alalkipgen.autoflow.ui.i18n.LocalUiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.UiLanguage
import io.github.alalkipgen.autoflow.ui.textFitProblems
import io.github.alalkipgen.autoflow.ui.theme.LocalUiFontFamily
import kotlin.test.Test
import kotlin.test.assertEquals

/** C-5 (D-198): "Manual AI for this run" on a text confirm card — offered only with the dialog, one line when Settings is Manual. */
@OptIn(ExperimentalTestApi::class)
class ManualRunSwitchTest {
    private fun ComposeUiTest.state(tag: String) = onNodeWithTag(tag).fetchSemanticsNode().config[SemanticsProperties.StateDescription]

    @Test fun theSwitchIsOfferedWithTheDialogAndFitsEveryLayout() {
        for (width in listOf(360, 1024)) for (font in listOf(1f, 2f)) for (language in UiLanguage.entries)
            for (offer in listOf(null, ManualAiOffer(always = false), ManualAiOffer(always = true)))
                runDesktopComposeUiTest(width = width, height = 1200) {
                    var picked: Boolean? = null
                    setContent {
                        CompositionLocalProvider(LocalCompact provides (width < 600), LocalDensity provides Density(1f, font),
                            LocalUiLanguage provides language, LocalUiFontFamily provides BurmeseTestFont.family, LocalManualAi provides offer) {
                            var on by remember { mutableStateOf(false) }
                            Column { ManualRunSwitch(on, { on = it; picked = it }, "card-manual") }
                        }
                    }
                    waitForIdle()
                    val where = "${language.code} $width/$font $offer"
                    when (offer?.always) {
                        null -> { onNodeWithTag("card-manual").assertDoesNotExist(); onNodeWithTag("card-manual-settings").assertDoesNotExist() }
                        true -> { onNodeWithTag("card-manual").assertDoesNotExist(); onNodeWithTag("card-manual-settings").assertIsDisplayed() }
                        false -> {
                            assertEquals("off", state("card-manual"), where)
                            onNodeWithTag("card-manual-hint").assertDoesNotExist()
                            onNodeWithTag("card-manual").performSemanticsAction(SemanticsActions.OnClick); waitForIdle()
                            assertEquals(true, picked, where)
                            assertEquals("on", state("card-manual"), where)
                            onNodeWithTag("card-manual-hint").assertIsDisplayed()
                        }
                    }
                    if (offer != null) assertEquals(emptyList(), textFitProblems(width, font, minNodes = 1), where)
                }
    }
}
