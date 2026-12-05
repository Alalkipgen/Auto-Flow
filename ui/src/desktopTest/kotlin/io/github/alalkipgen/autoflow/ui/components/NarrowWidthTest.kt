package io.github.alalkipgen.autoflow.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleCue
import io.github.alalkipgen.autoflow.ui.subtitles.CueStrip
import kotlin.test.Test

/** A panel that opens (or a squeezed row) can give a control almost no width for a moment: it draws, it does not crash. */
@OptIn(ExperimentalTestApi::class)
class NarrowWidthTest {
    @Test
    fun segmentedNarrowerThanItsPaddingDoesNotCrash() = runDesktopComposeUiTest(width = 400, height = 400) {
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                Column {
                    Segmented(listOf("A", "B"), 0, {}, Modifier.width(2.dp).testTag("two"))
                    Segmented(listOf("Original", "Burmese", "Both"), 1, {}, Modifier.width(0.dp).testTag("zero"))
                }
            }
        }
        waitForIdle()
        onNodeWithTag("two").assertWidthIsEqualTo(2.dp)
        onNodeWithTag("zero").assertWidthIsEqualTo(0.dp)
    }

    @Test
    fun segmentedWithNoOptionsDoesNotCrash() = runDesktopComposeUiTest(width = 400, height = 400) {
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                // Intrinsic sizes ask the empty control for its widest and tallest segment.
                Column(Modifier.width(IntrinsicSize.Max).height(IntrinsicSize.Min)) {
                    Segmented(emptyList(), 0, {}, Modifier.testTag("none"))
                }
            }
        }
        waitForIdle()
        onNodeWithTag("none").assertExists()
    }

    @Test
    fun cueStripNarrowerThanItsPlayheadDoesNotCrash() = runDesktopComposeUiTest(width = 400, height = 400) {
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                Column {
                    CueStrip(listOf(SubtitleCue("c1", 0, 1_000, "Hello")), 2_000, 1_000, null, emptyMap(), Modifier.width(1.dp), tag = "one")
                    CueStrip(emptyList(), 0, 0, null, emptyMap(), Modifier.width(0.dp), tag = "zero")
                }
            }
        }
        waitForIdle()
        onNodeWithTag("one-strip-track").assertWidthIsEqualTo(1.dp)
        onNodeWithTag("zero-strip-track").assertWidthIsEqualTo(0.dp)
    }
}
