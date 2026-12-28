package io.github.alalkipgen.autoflow.ui.dubbing

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import io.github.alalkipgen.autoflow.core.model.LyricPosition
import io.github.alalkipgen.autoflow.core.recap.CaptionPlace
import io.github.alalkipgen.autoflow.ui.components.*
import io.github.alalkipgen.autoflow.ui.i18n.*
import io.github.alalkipgen.autoflow.ui.icons.AfIcons
import io.github.alalkipgen.autoflow.ui.theme.AfType

/** Which tool's preview is in drag edit mode for its captions (its tag), null = none. One at a time. */
internal object CaptionPlaceEdit {
    var tool: String? by mutableStateOf(null)
}

/** A caption style editor's Caption Place: set it (Bottom and not moved = none) or nudge it by whole percent. */
internal fun CaptionStyleEditor.setPlace(place: CaptionPlace) = setCaptionStyle { it.copy(place = place.takeIf { p -> p != CaptionPlace.DEFAULT }) }

internal fun CaptionStyleEditor.nudge(dx: Int, dy: Int) = setPlace((currentStyle().place ?: CaptionPlace.DEFAULT).nudged(dx, dy))

/**
 * Caption Place: Bottom / Middle / Top ([anchors]; Music Video keeps its own lyric position chips), the nudges
 * ↑ ↓ ← → by 1 % of the frame, Reset, and ([drag]) the switch for drag edit mode on the preview ([tag] names the preview).
 * Every change is saved in the project and shown on the preview at once; the export draws the same block.
 */
@Composable
internal fun CaptionPlaceControls(place: CaptionPlace, onPlace: (CaptionPlace) -> Unit, idle: Boolean, tag: String, anchors: Boolean = true,
    drag: Boolean = true) {
    // Drag edit mode ends with its switch: leaving the screen or the section turns this preview's handle off.
    DisposableEffect(tag) { onDispose { if (CaptionPlaceEdit.tool == tag) CaptionPlaceEdit.tool = null } }
    InsetOptions(Modifier.testTag("$tag-caption-place")) {
        if (anchors) {
            DubOptionLabel(tr(UiText.POSITION))
            WrapRow {
                listOf(LyricPosition.BOTTOM to UiText.MV_LYRIC_BOTTOM, LyricPosition.MIDDLE to UiText.MV_LYRIC_MIDDLE, LyricPosition.TOP to UiText.MV_LYRIC_TOP)
                    .forEach { (a, label) -> DubOptionChip(tr(label), place.anchor == a, { onPlace(place.copy(anchor = a)) }, "$tag-place-${a.name}", idle) }
            }
        }
        DubOptionLabel(tr(UiText.CAPTION_NUDGE))
        WrapRow {
            GlassIconButton(AfIcons.Regular.CaretUp, tr(UiText.CAPTION_NUDGE_UP), { onPlace(place.nudged(0, -1)) }, Modifier.testTag("$tag-nudge-up"), enabled = idle)
            GlassIconButton(AfIcons.Regular.CaretDown, tr(UiText.CAPTION_NUDGE_DOWN), { onPlace(place.nudged(0, 1)) }, Modifier.testTag("$tag-nudge-down"), enabled = idle)
            GlassIconButton(AfIcons.Regular.CaretLeft, tr(UiText.CAPTION_NUDGE_LEFT), { onPlace(place.nudged(-1, 0)) }, Modifier.testTag("$tag-nudge-left"), enabled = idle)
            GlassIconButton(AfIcons.Regular.CaretRight, tr(UiText.CAPTION_NUDGE_RIGHT), { onPlace(place.nudged(1, 0)) }, Modifier.testTag("$tag-nudge-right"), enabled = idle)
            GlassButton(My.breakSyllables(tr(UiText.CAPTION_PLACE_RESET)), { onPlace(CaptionPlace(if (anchors) LyricPosition.BOTTOM else place.anchor)) },
                Modifier.testTag("$tag-place-reset"), enabled = idle && (place.dx != 0 || place.dy != 0 || (anchors && place.anchor != LyricPosition.BOTTOM)),
                small = true, icon = AfIcons.Regular.ArrowCounterClockwise)
        }
        AfText(My.breakSyllables(tr(UiText.CAPTION_NUDGE_NOW, "x" to place.dx, "y" to place.dy)), Modifier.testTag("$tag-place-now"), type = AfType.Caption)
        if (drag) GlassSwitchRow(My.breakSyllables(tr(UiText.CAPTION_PLACE_DRAG)), CaptionPlaceEdit.tool == tag,
            { on -> CaptionPlaceEdit.tool = if (on) tag else null }, Modifier.testTag("$tag-place-drag"), enabled = idle)
    }
}
