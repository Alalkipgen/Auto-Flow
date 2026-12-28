package io.github.alalkipgen.autoflow.ui.recap

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import io.github.alalkipgen.autoflow.core.model.SourceVideo
import io.github.alalkipgen.autoflow.core.recap.CaptionPlace
import io.github.alalkipgen.autoflow.core.subtitles.TextChoice
import io.github.alalkipgen.autoflow.media.playback.MoviePhase
import io.github.alalkipgen.autoflow.media.playback.MovieSnapshot
import io.github.alalkipgen.autoflow.media.render.Overlay
import io.github.alalkipgen.autoflow.ui.components.LocalCompact
import io.github.alalkipgen.autoflow.ui.components.LocalPreviewPlayer
import io.github.alalkipgen.autoflow.ui.components.PreviewPlayer
import io.github.alalkipgen.autoflow.ui.dubbing.CaptionPlaceControls
import io.github.alalkipgen.autoflow.ui.dubbing.CaptionPlaceEdit
import io.github.alalkipgen.autoflow.ui.export.ExportHarness
import io.github.alalkipgen.autoflow.ui.shell.StudioV2Dest
import io.github.alalkipgen.autoflow.ui.shell.StudioV2Shell
import io.github.alalkipgen.autoflow.ui.subtitles.BurnedCaption
import io.github.alalkipgen.autoflow.ui.subtitles.Playhead
import io.github.alalkipgen.autoflow.ui.subtitles.SubtitlePreview
import kotlinx.coroutines.delay
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Drag edit mode of the Caption Place: its handle on Studio Style, between captions, and its end with the switch. */
@OptIn(ExperimentalTestApi::class)
class CaptionDragTest {
    @AfterTest fun reset() { CaptionPlaceEdit.tool = null }

    private val picture = ImageBitmap(320, 180)
    /** Decoder stand-in: after each seek or Play/Pause it reports the requested time (40 ms on while playing) and a frame. */
    private val player = PreviewPlayer(atOnce = true) { _, request, modifier, onFrame, onSnapshot ->
        val frame by rememberUpdatedState(onFrame)
        val snapshot by rememberUpdatedState(onSnapshot)
        val at = remember { longArrayOf(-1, 0) }
        LaunchedEffect(request.seekRevision, request.playing) {
            if (at[0] != request.seekRevision) { at[0] = request.seekRevision; at[1] = request.sourceMs }
            repeat(2) {
                val ms = if (request.playing) at[1] + 40 else at[1]
                snapshot(MovieSnapshot(ms, 10_000, if (request.playing) MoviePhase.PLAYING else MoviePhase.PAUSED))
                frame?.invoke(picture)
                delay(40)
            }
        }
        Box(modifier)
    }

    @OptIn(ExperimentalTestApi::class)
    private fun ComposeUiTest.style(h: ExportHarness, width: Float) = setContent {
        CompositionLocalProvider(LocalCompact provides (width < 600f), LocalPreviewPlayer provides player) {
            StudioV2Shell(StudioV2Dest.PROJECTS, {}, 0, width) {
                StudioRecapScreen(h.recap, RecapStep.STYLE, width, {}, RecapNavigation({}, {}, {}))
            }
        }
    }

    private fun ComposeUiTest.press(tag: String) { onNodeWithTag(tag).performScrollTo().performSemanticsAction(SemanticsActions.OnClick); waitForIdle() }
    private fun ComposeUiTest.await(tag: String) = waitUntil(timeoutMillis = 15_000) { onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
    private fun ComposeUiTest.text(tag: String) = onNodeWithTag(tag).fetchSemanticsNode().config[SemanticsProperties.Text].joinToString { it.text }

    @Test fun theHandleIsOnStudioStyleBetweenCaptionsWithoutMovingThePlayheadAndEndsWithItsSwitch() =
        runDesktopComposeUiTest(width = 1440, height = 900) {
            ExportHarness().use { h ->
                style(h, 1440f)
                val timeline = h.recap.previewSource.resolve(h.recap.state.value)!!.timeline
                // A paused time with no caption on screen, where the QA image layer is shown.
                val gap = (1_000L until 2_000L step 100).first { timeline.captionsAt(it).isEmpty() }
                onNodeWithTag("timeline-scrubber").performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) {
                    it(gap.toFloat() / (timeline.durationMs - 1))
                }
                waitForIdle()
                val time = text("timeline-time")
                onNodeWithTag("recap-caption-move").assertDoesNotExist()

                press("style-section-CAPTIONS")
                press("recap-place-drag")
                await("recap-caption-move")
                assertEquals(time, text("timeline-time"), "Drag shows the paused frame at the same time")
                // A tap on the picture's image layer does not pick it while the handle owns the picture.
                fun tapImageLayer() {
                    onNodeWithTag("output-layer-overlay").performScrollTo().performMouseInput { click(Offset(width * .675f, height * .25f)) }
                    waitForIdle()
                }
                tapImageLayer()
                assertNull(h.recap.layerEditor.state.value.draft)

                // Playing hides the handle; paused again it is back, and the playhead was never reset.
                press("timeline-play")
                onNodeWithTag("recap-caption-move").assertDoesNotExist()
                press("timeline-play")
                await("recap-caption-move")
                assertEquals(time, text("timeline-time"))

                // Leaving the captions section turns drag mode off and layers can be picked again.
                press("style-section-LAYERS")
                assertNull(CaptionPlaceEdit.tool)
                onNodeWithTag("recap-caption-move").assertDoesNotExist()
                tapImageLayer()
                waitUntil(timeoutMillis = 5_000) { h.recap.layerEditor.state.value.draft?.layer?.id == "qa-image" }
                h.recap.layerEditor.cancel()
            }
        }

    @Test fun thePhoneBigPlayGivesWayToTheHandle() = runDesktopComposeUiTest(width = 360, height = 780) {
        ExportHarness().use { h ->
            style(h, 360f)
            await("timeline-big-play")
            press("style-section-CAPTIONS")
            press("recap-place-drag")
            await("recap-caption-move")
            onNodeWithTag("timeline-big-play").assertDoesNotExist()
            press("recap-place-drag")
            onNodeWithTag("recap-caption-move").assertDoesNotExist()
            await("timeline-big-play")
        }
    }

    @Test fun leavingTheControlsEndsTheirOwnDragModeOnly() = runDesktopComposeUiTest {
        var shown by mutableStateOf(true)
        setContent { if (shown) CaptionPlaceControls(CaptionPlace.DEFAULT, {}, true, "recap") }
        onNodeWithTag("recap-place-drag").performClick()
        waitForIdle()
        assertEquals("recap", CaptionPlaceEdit.tool)
        shown = false
        waitForIdle()
        assertNull(CaptionPlaceEdit.tool)

        shown = true
        waitForIdle()
        CaptionPlaceEdit.tool = "dub"
        shown = false
        waitForIdle()
        assertEquals("dub", CaptionPlaceEdit.tool)
    }

    @Test fun aGapShowsTheGhostHandleForAllShownOverlaysToo() = runDesktopComposeUiTest {
        var drag by mutableStateOf(false)
        val overlays = listOf(Overlay("Later line", 1_000, 2_000, font = "Noto Sans", sizePx = 40))
        setContent {
            Box(Modifier.size(320.dp, 180.dp)) { BurnedCaption(overlays, 0, 320, 180, "gap", all = true, onNudge = if (drag) { _, _ -> } else null) }
        }
        onNodeWithTag("gap-move").assertDoesNotExist()
        drag = true
        waitForIdle()
        onNodeWithTag("gap-ghost").assertExists()
        onNodeWithTag("gap-move").assertExists()
    }

    @Test fun theBurnPreviewsBigPlayGivesWayToTheHandle() = runDesktopComposeUiTest(width = 412, height = 760) {
        var drag by mutableStateOf(false)
        val burned = listOf(Overlay("Later line", 1_000, 2_000, font = "Noto Sans", sizePx = 54))
        setContent {
            SubtitlePreview("/m.mp4", SourceVideo("source/m.mp4", 9, 8_000, 1920, 1080, 25.0), emptyList(), TextChoice.BURMESE, Playhead(),
                { _, _, m, _ -> Box(m) }, tag = "burn", burned = burned, onNudge = if (drag) { _, _ -> } else null)
        }
        onNodeWithTag("burn-preview-big-play").assertExists()
        drag = true
        waitForIdle()
        onNodeWithTag("burn-preview-big-play").assertDoesNotExist()
        onNodeWithTag("burn-burned-line-move").assertExists()
    }
}
