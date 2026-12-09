package io.github.alalkipgen.autoflow.ui.dubbing

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import io.github.alalkipgen.autoflow.core.recap.RunBudget
import io.github.alalkipgen.autoflow.ui.BurmeseTestFont
import io.github.alalkipgen.autoflow.ui.i18n.LocalUiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.My
import io.github.alalkipgen.autoflow.ui.i18n.UiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.recap.RecapModel
import io.github.alalkipgen.autoflow.ui.textFitProblems
import io.github.alalkipgen.autoflow.ui.theme.LocalUiFontFamily
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The length card before a dub past 10 minutes: every fact in English and Burmese at two font sizes on a phone width;
 * Continue and Cancel answer once; too little disk or a run over the budget turn Continue off with the reason shown;
 * a run past the confirm line says Start anyway.
 */
@OptIn(ExperimentalTestApi::class)
class DubLengthCardTest {
    private val twoHours = 7_200_000L
    private val plenty = RunBudget(confirmTokens = Long.MAX_VALUE)

    private fun ComposeUiTest.show(ask: DubLengthAsk, language: UiLanguage, font: Float, answers: MutableList<String>, note: String? = null) {
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, font), LocalUiLanguage provides language,
                LocalUiFontFamily provides BurmeseTestFont.family) {
                DubLengthDialog(ask, onContinue = { answers += "continue" }, onCancel = { answers += "cancel" }, note = note)
            }
        }
        waitForIdle()
    }

    private fun ComposeUiTest.text(tag: String) = onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().let { n ->
        n.config.getOrElse(SemanticsProperties.Text) { emptyList() }.joinToString { it.text }
    }

    @Test fun theCardShowsTheWholeDubAndContinueAnswersOnce() {
        for (language in UiLanguage.entries) for (font in listOf(1f, 2f)) runDesktopComposeUiTest(width = 360, height = 1600) {
            val ask = DubLengthAsk.of(twoHours, 4_000_000_000, 200_000_000_000, phone = true, quick = true, budget = plenty)
            val answers = mutableListOf<String>()
            show(ask, language, font, answers)
            onNodeWithTag("dub-length").assertExists()
            listOf("dub-length-lines", "dub-length-cost", "dub-length-usd", "dub-length-time", "dub-length-gemini", "dub-length-disk",
                "dub-length-phone", "dub-length-quick").forEach { onNodeWithTag(it, useUnmergedTree = true).assertExists() }
            onNodeWithTag("dub-length-disk-low", useUnmergedTree = true).assertDoesNotExist()
            onNodeWithTag("dub-length-budget", useUnmergedTree = true).assertDoesNotExist()
            onNode(hasText(My.breakSyllables(UiText.DUB_LENGTH_TITLE.text(language, "length" to RecapModel.clock(twoHours))))).assertExists()
            assertEquals(My.breakSyllables(UiText.DUB_LENGTH_LINES.text(language, "lo" to ask.edge.lines.low, "hi" to ask.edge.lines.high)),
                text("dub-length-lines"))
            assertEquals(My.breakSyllables(UiText.DUB_LENGTH_DISK.text(language, "need" to DubLengthAsk.gb(ask.needBytes), "free" to "200.0")),
                text("dub-length-disk"))
            assertEquals(emptyList<String>(), textFitProblems(360, font), "${language.code} $font")
            onNodeWithTag("dub-length-continue").assertIsEnabled().assert(hasText(My.breakSyllables(UiText.DUB_LENGTH_CONTINUE.text(language))))
                .performSemanticsAction(SemanticsActions.OnClick)
            waitForIdle()
            assertEquals(listOf("continue"), answers)
        }
    }

    @Test fun cancelAnswersCancel() = runDesktopComposeUiTest(width = 360, height = 1600) {
        val answers = mutableListOf<String>()
        show(DubLengthAsk.of(twoHours, 0, null, phone = false, quick = false, budget = plenty), UiLanguage.ENGLISH, 1f, answers)
        onNodeWithTag("dub-length-phone", useUnmergedTree = true).assertDoesNotExist()
        onNodeWithTag("dub-length-quick", useUnmergedTree = true).assertDoesNotExist()
        onNodeWithTag("dub-length-cancel").performSemanticsAction(SemanticsActions.OnClick)
        waitForIdle()
        assertEquals(listOf("cancel"), answers)
    }

    @Test fun tooLittleDiskTurnsContinueOffAndSaysHowMuch() {
        for (language in UiLanguage.entries) runDesktopComposeUiTest(width = 360, height = 1600) {
            val ask = DubLengthAsk.of(twoHours, 4_000_000_000, 1_000_000_000, phone = false, quick = false, budget = plenty)
            assertTrue(!ask.enoughDisk)
            show(ask, language, 1f, mutableListOf())
            onNodeWithTag("dub-length-continue").assertIsNotEnabled()
            assertEquals(My.breakSyllables(ask.diskNotice().text(language)), text("dub-length-disk-low"))
            assertTrue("1.0" in text("dub-length-disk-low"))
        }
    }

    @Test fun overTheBudgetTurnsContinueOffAndPastTheConfirmLineSaysStartAnyway() {
        runDesktopComposeUiTest(width = 360, height = 1600) {
            show(DubLengthAsk.of(twoHours, 0, null, phone = false, quick = false, budget = RunBudget(limitTokens = 1)), UiLanguage.ENGLISH, 1f, mutableListOf())
            onNodeWithTag("dub-length-budget", useUnmergedTree = true).assertExists()
            onNodeWithTag("dub-length-continue").assertIsNotEnabled()
        }
        runDesktopComposeUiTest(width = 360, height = 1600) {
            show(DubLengthAsk.of(twoHours, 0, null, phone = false, quick = false, budget = RunBudget(confirmTokens = 1)), UiLanguage.ENGLISH, 1f, mutableListOf())
            onNodeWithTag("dub-length-budget", useUnmergedTree = true).assertExists()
            onNodeWithTag("dub-length-continue").assertIsEnabled().assert(hasText(UiText.START_ANYWAY.text(UiLanguage.ENGLISH)))
        }
    }

    @Test fun afterTranscribeTheCardSaysWhyItAsksAgain() {
        for (language in UiLanguage.entries) for (font in listOf(1f, 2f)) runDesktopComposeUiTest(width = 360, height = 1600) {
            val ask = DubLengthAsk.of(twoHours, 4_000_000_000, null, phone = true, quick = false, budget = plenty, copied = true, lines = 1_600)
            val note = UiText.DUB_LENGTH_AGAIN.text(language, "lines" to 1_600)
            show(ask, language, font, mutableListOf(), note)
            assertEquals(My.breakSyllables(note), text("dub-length-again"))
            assertEquals(My.breakSyllables(UiText.DUB_LENGTH_LINES.text(language, "lo" to 1_600L, "hi" to 1_600L)), text("dub-length-lines"))
            assertEquals(emptyList<String>(), textFitProblems(360, font), "${language.code} $font")
        }
    }
}
