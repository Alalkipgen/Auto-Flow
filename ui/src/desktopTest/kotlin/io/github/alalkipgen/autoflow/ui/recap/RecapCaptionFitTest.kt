package io.github.alalkipgen.autoflow.ui.recap

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Density
import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.model.Ratio
import io.github.alalkipgen.autoflow.core.recap.*
import io.github.alalkipgen.autoflow.media.render.BurnFit
import io.github.alalkipgen.autoflow.media.render.BurnLength
import io.github.alalkipgen.autoflow.media.render.RenderPresets
import io.github.alalkipgen.autoflow.ui.BurmeseTestFont
import io.github.alalkipgen.autoflow.ui.components.LocalCompact
import io.github.alalkipgen.autoflow.ui.export.ExportHarness
import io.github.alalkipgen.autoflow.ui.i18n.LocalUiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.UiLanguage
import io.github.alalkipgen.autoflow.ui.textFitProblems
import io.github.alalkipgen.autoflow.ui.theme.LocalUiFontFamily
import kotlin.test.*

/** Recap caption fit on Movie Recap's Style → Captions: the Subtitles chips, saved beside the caption style. */
@OptIn(ExperimentalTestApi::class)
class RecapCaptionFitTest {
    private fun ExportHarness.saved(): RecapV2 = (store.open(fixture.dir.path) as CoreResult.Ok).value.recap!!

    @Test fun theFitIsSavedBesideTheStyleAndAPresetKeepsIt() = ExportHarness().use { h ->
        // Until chosen: by the output frame (16:9 one Short line, 9:16 and 1:1 two Long lines).
        val frame = RenderPresets.preview(h.recap.outputRatio(h.saved()))
        assertEquals(BurnFit.auto(frame.width, frame.height), h.recap.captionFit())
        h.recap.setCaptionFit(BurnFit(1, BurnLength.SHORT))
        assertEquals(1, h.saved().captionLines); assertEquals("SHORT", h.saved().captionLength)
        h.recap.setCaptionStyle { CaptionLookPreset.BOXED.style }
        assertEquals(CaptionLookPreset.BOXED.style, h.saved().captionStyle)
        assertEquals(BurnFit(1, BurnLength.SHORT), h.recap.captionFit(), "a look preset keeps the fit")
        assertEquals(CaptionLookPreset.BOXED, matchingCaptionPreset(h.saved().captionStyle), "the fit is not part of the style")
    }

    @Test fun otherLinesDropDraggedChunkTimesBackToTheCaptionWindow() = ExportHarness().use { h ->
        val edges = mapOf("b_chunks" to listOf(0L, 600L, 1_400L, 2_000L), "b_window" to listOf(100L, 900L))
        // Two lines chosen first (the harness's frame may start at one line by itself).
        h.recap.setCaptionFit(BurnFit(2, BurnLength.LONG))
        assertTrue(h.recap.update { it.copy(captions = it.captions.copy(chunkEdits = edges)) })
        h.recap.setCaptionFit(BurnFit(2, BurnLength.SHORT))
        assertEquals(edges, h.saved().captions.chunkEdits, "the length alone keeps the dragged times")
        h.recap.setCaptionFit(BurnFit(1, BurnLength.SHORT))
        assertEquals(mapOf("b_chunks" to listOf(0L, 2_000L), "b_window" to listOf(100L, 900L)), h.saved().captions.chunkEdits)
    }

    @Test fun thePreviewCaptionUsesTheFit() {
        val text = "one two three four five six seven eight nine ten eleven twelve thirteen fourteen fifteen"
        val story = RecapStory(source = RecapStory.SOURCE_MANUAL, blocks = listOf(RecapBlock("b_a", listOf(RecapClip(0, 5_000)), text)))
        val output = RenderPresets.preview(Ratio.R9_16)
        val two = previewCaption(RecapV2(), story, output)!!
        assertEquals(2, two.lines().size)
        val one = previewCaption(RecapV2(captionLines = 1), story, output)!!
        assertEquals(listOf(two.lines().first()), one.lines())
        val short = previewCaption(RecapV2(captionLength = "SHORT"), story, output)!!
        assertTrue(short.lines().first().length < two.lines().first().length, "$short / $two")
    }

    @Test fun theChipsSaveTheFitAndFitInEnglishAndBurmese() {
        for (language in listOf(UiLanguage.ENGLISH, UiLanguage.BURMESE)) runDesktopComposeUiTest(width = 412, height = 760) {
            ExportHarness().use { h ->
                setContent { CompositionLocalProvider(LocalCompact provides true, LocalDensity provides Density(1f, 1.3f),
                    LocalUiLanguage provides language, LocalUiFontFamily provides if (language == UiLanguage.BURMESE) BurmeseTestFont.family else FontFamily.Default) {
                    StudioRecapScreen(h.recap, RecapStep.STYLE, 412f, {}, RecapNavigation({}, {}, {}))
                } }
                onNodeWithTag("style-section-CAPTIONS").performScrollTo().performClick()
                waitForIdle()
                onNodeWithTag("recap-caption-fit-lines-2").performScrollTo().assertIsDisplayed()
                onNodeWithTag("recap-caption-fit-lines-1").performScrollTo().performClick(); waitForIdle()
                assertEquals(1, h.saved().captionLines)
                onNodeWithTag("recap-caption-fit-length-SHORT").performScrollTo().performClick(); waitForIdle()
                assertEquals("SHORT", h.saved().captionLength)
                assertEquals(emptyList(), textFitProblems(412, 1.3f), language.name)
                val before = h.saved()
                onNodeWithTag("caption-preset-OUTLINE").performScrollTo().performClick(); waitForIdle()
                assertEquals(before.copy(captionStyle = CaptionLookPreset.OUTLINE.style), h.saved(), "a preset changes only the style")
            }
        }
    }
}
