package io.github.alalkipgen.autoflow.ui.recap

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.store.ProjectStore
import io.github.alalkipgen.autoflow.ui.BurmeseTestFont
import io.github.alalkipgen.autoflow.ui.components.LocalCompact
import io.github.alalkipgen.autoflow.ui.home.HomeScreen
import io.github.alalkipgen.autoflow.ui.i18n.*
import io.github.alalkipgen.autoflow.ui.projects.*
import io.github.alalkipgen.autoflow.ui.settings.SettingsStore
import io.github.alalkipgen.autoflow.ui.textFitProblems
import io.github.alalkipgen.autoflow.ui.theme.LocalUiFontFamily
import kotlin.test.Test
import kotlin.test.assertEquals

/** D-129: target length = 1 / 3 / 5 / 10 min or Custom (whole minutes, no practical upper limit). */
@OptIn(ExperimentalTestApi::class)
class TargetLengthPickerTest {
    private fun ComposeUiTest.chosen(tag: String) =
        onNodeWithTag(tag).assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "selected"))
    private fun ComposeUiTest.notChosen(tag: String) =
        onNodeWithTag(tag).assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "not selected"))
    private fun ComposeUiTest.minutes(tag: String) = onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag("$tag-minutes")))

    @Test fun customTakesWholeMinutesAsTheyAreTyped() = runDesktopComposeUiTest(width = 360, height = 400) {
        var target by mutableLongStateOf(300_000L)
        setContent { TargetLengthPicker(target, { target = it }, "t", { l, s, c, m -> RecapChip(l, s, c, m) }) }
        chosen("t-300000"); notChosen("t-custom"); onNodeWithTag("t-minutes").assertDoesNotExist()
        onNodeWithTag("t-custom").performMouseInput { click() }
        chosen("t-custom"); notChosen("t-300000")
        minutes("t").assert(hasText("5"))
        assertEquals(300_000L, target)
        minutes("t").performTextReplacement("25"); waitForIdle()
        assertEquals(1_500_000L, target)
        // Empty or 0 keeps the last target; Myanmar digits count; more than three digits are not typed.
        minutes("t").performTextReplacement(""); waitForIdle()
        assertEquals(1_500_000L, target)
        minutes("t").performTextReplacement("0"); waitForIdle()
        assertEquals(1_500_000L, target)
        minutes("t").performTextReplacement("၉၀"); waitForIdle()
        assertEquals(5_400_000L, target); minutes("t").assert(hasText("90"))
        minutes("t").performTextReplacement("1200"); waitForIdle()
        assertEquals(120 * 60_000L, target)
        // A preset closes Custom.
        onNodeWithTag("t-180000").performMouseInput { click() }
        assertEquals(180_000L, target); chosen("t-180000"); notChosen("t-custom")
        onNodeWithTag("t-minutes").assertDoesNotExist()
    }

    @Test fun aSavedTargetThatIsNotAPresetOpensOnCustom() = runDesktopComposeUiTest(width = 360, height = 400) {
        setContent { TargetLengthPicker(2_700_000L, {}, "t", { l, s, c, m -> RecapChip(l, s, c, m) }) }
        chosen("t-custom")
        listOf(60_000L, 180_000L, 300_000L, 600_000L).forEach { notChosen("t-$it") }
        minutes("t").assert(hasText("45"))
    }

    @Test fun quickRecapStartsWithACustomLength() = runDesktopComposeUiTest(width = 412, height = 760) {
        val fs = InMemoryFileSystem(); val current = CurrentProject(); val store = ProjectStore(fs)
        val model = DashboardModel(fs, store, ProjectIndex(fs, "/app/index.json"), SettingsStore(fs, "/app/settings.json"),
            io.github.alalkipgen.autoflow.ui.settings.FakePicker(), current, projectsHome = "/projects")
        setContent { HomeScreen(jobs = emptyList(), onQuickRecapStart = { t, s -> kotlin.test.assertTrue(model.createQuickRecap(t, s)) }) }
        onNodeWithTag("home-quick-start").performMouseInput { click() }
        onNodeWithTag("quick-length-custom").performScrollTo().performMouseInput { click() }
        minutes("quick-length").performTextReplacement("90"); waitForIdle()
        onNodeWithTag("quick-next-style").performScrollTo().performMouseInput { click() }
        onNodeWithTag("quick-confirm").performScrollTo().performMouseInput { click() }
        onAllNodes(hasText("90 min", substring = true)).assertCountEquals(1)
        onNodeWithTag("quick-create").performScrollTo().performMouseInput { click() }
        val saved = (store.open(current.state.value!!.dir) as CoreResult.Ok).value
        assertEquals(5_400_000L, saved.recap!!.targetMs)
    }

    /** 360 dp, Burmese and English, font 1.0 and 1.3: the chips and the minutes field fit (no clipping). */
    @Test fun theLengthStepFitsAPhone() {
        for (language in listOf(UiLanguage.BURMESE, UiLanguage.ENGLISH)) for (font in listOf(1f, 1.3f)) runDesktopComposeUiTest(width = 360, height = 760) {
            setContent {
                CompositionLocalProvider(LocalCompact provides true, LocalDensity provides Density(1f, font),
                    LocalUiLanguage provides language, LocalUiFontFamily provides BurmeseTestFont.family) {
                    HomeScreen(jobs = emptyList())
                }
            }
            onNodeWithTag("home-quick-start").performMouseInput { click() }
            onNodeWithTag("quick-length-custom").performScrollTo().performMouseInput { click() }
            onNodeWithTag("quick-length-minutes").performScrollTo().assertIsDisplayed()
            assertEquals(emptyList(), textFitProblems(360, font, strict = true), "${language.code} $font")
        }
    }
}
