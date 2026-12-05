package io.github.alalkipgen.autoflow.ui.home

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import io.github.alalkipgen.autoflow.ui.BurmeseTestFont
import io.github.alalkipgen.autoflow.ui.components.LocalCompact
import io.github.alalkipgen.autoflow.ui.i18n.*
import io.github.alalkipgen.autoflow.ui.shell.*
import io.github.alalkipgen.autoflow.ui.textFitProblems
import io.github.alalkipgen.autoflow.ui.theme.LocalUiFontFamily
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import kotlin.test.*

/**
 * The owner's clean-up rule (show state, do not explain rules): Home's Quick tools hold only their two titles — the
 * explanation is on the Quick card itself (QUICK_CONFIRM_LEAD). They are the Subtitles and Dubbing tiles, each with the
 * one Lightning badge, which no Create tile wears. Phone column and computer row, English and Burmese, font 1.0 / 2.0:
 * both tiles open their tool and every text fits (strict).
 */
@RunWith(Parameterized::class)
@OptIn(ExperimentalTestApi::class)
class HomeQuickToolsTest(val width: Int, val font: Float, val language: UiLanguage) {
    companion object {
        @JvmStatic @Parameterized.Parameters(name = "{0}px/{1}/{2}")
        fun cases() = listOf(360, 412, 1440).flatMap { w -> listOf(1f, 2f).flatMap { f -> UiLanguage.entries.map { l -> arrayOf<Any>(w, f, l) } } }
    }

    @Test fun theQuickToolsAreTheModeTilesWithTheLightningBadge() = runDesktopComposeUiTest(width = width, height = if (width == 1440) 900 else 1600) {
        var subtitles = 0; var dub = 0
        setContent {
            CompositionLocalProvider(LocalCompact provides (width < 600), LocalDensity provides Density(1f, font),
                LocalUiLanguage provides language, LocalUiFontFamily provides BurmeseTestFont.family) {
                StudioV2Shell(StudioV2Dest.HOME, {}, 0, width.toFloat()) {
                    HomeScreen(jobs = emptyList(), onQuickSubtitles = { subtitles++ }, onQuickDub = { dub++ })
                }
            }
        }
        onNodeWithTag("home-quick-tools").performScrollTo().assertIsDisplayed()
        val texts = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult) and hasAnyAncestor(hasTestTag("home-quick-tools")),
            useUnmergedTree = true).fetchSemanticsNodes().map { node ->
            val layouts = mutableListOf<TextLayoutResult>()
            node.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(layouts)
            layouts.first().layoutInput.text.text.replace("\u200B", "")
        }
        assertEquals(listOf(UiText.QUICK_SUBTITLES, UiText.QUICK_DUB).map { it.text(language) }.sorted(), texts.sorted())
        onNodeWithTag("home-quick-subtitles").performScrollTo().assertIsDisplayed().performMouseInput { click() }
        onNodeWithTag("home-quick-dub").performScrollTo().assertIsDisplayed().performMouseInput { click() }
        assertEquals(1, subtitles); assertEquals(1, dub)
        listOf("home-quick-subtitles", "home-quick-dub").forEach { tile ->
            onAllNodes(hasTestTag("quick-badge") and hasAnyAncestor(hasTestTag(tile)), useUnmergedTree = true).assertCountEquals(1)
        }
        onAllNodesWithTag("quick-badge", useUnmergedTree = true).assertCountEquals(2)
        assertEquals(emptyList(), textFitProblems(width, font, strict = true))
    }
}
