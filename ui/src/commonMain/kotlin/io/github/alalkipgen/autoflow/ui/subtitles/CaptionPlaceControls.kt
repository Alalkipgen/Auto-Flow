package io.github.alalkipgen.autoflow.ui.subtitles

import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.alalkipgen.autoflow.core.model.LyricPosition
import io.github.alalkipgen.autoflow.core.recap.CaptionPlace
import io.github.alalkipgen.autoflow.media.render.Overlay
import io.github.alalkipgen.autoflow.ui.components.*
import io.github.alalkipgen.autoflow.ui.dubbing.DubOptionChip
import io.github.alalkipgen.autoflow.ui.dubbing.DubOptionLabel
import io.github.alalkipgen.autoflow.ui.i18n.*
import io.github.alalkipgen.autoflow.ui.icons.AfIcons
import io.github.alalkipgen.autoflow.ui.theme.AutoFlowColors
import kotlin.math.abs
import kotlin.math.roundToInt

/** What the caption position controls edit: one tool's [CaptionPlace], saved in its project at once. */
interface CaptionPlaceEditor {
    fun currentPlace(): CaptionPlace
    fun setCaptionPlace(place: CaptionPlace)
}

/**
 * "Move on the preview": the [editor] whose captions follow a drag on the preview, and the drag not saved yet
 * ([dragX] / [dragY], shares of the frame). The previews draw their captions moved by it ([moved]); the end of the
 * drag saves it in the project ([commit]). One at a time; [saves] counts the saved moves so the controls show them.
 */
object CaptionMove {
    var editor: CaptionPlaceEditor? by mutableStateOf(null)
        private set
    var tag: String? by mutableStateOf(null)
        private set
    var dragX: Float by mutableStateOf(0f)
    var dragY: Float by mutableStateOf(0f)
    var saves: Int by mutableStateOf(0)
        private set

    fun start(editor: CaptionPlaceEditor, tag: String) { this.editor = editor; this.tag = tag; dragX = 0f; dragY = 0f }

    fun stop() { commit(); editor = null; tag = null }

    /** Saves the drag (if any) as a nudge of the editor's place, snapped to the place when it ends close to it. */
    fun commit() {
        val e = editor
        if (e != null && (dragX != 0f || dragY != 0f)) save(e, e.currentPlace().nudged(dragX, dragY).snapped())
        dragX = 0f; dragY = 0f
    }

    /** Saves [place] for [editor] and tells the controls. */
    fun save(editor: CaptionPlaceEditor, place: CaptionPlace) { editor.setCaptionPlace(place); saves++ }

    /** [o] with the drag not saved yet, as it will be once saved (snapped as [commit] snaps it). */
    fun moved(o: Overlay): Overlay = if (editor == null || (dragX == 0f && dragY == 0f)) o
        else CaptionPlace(dx = o.nudgeX, dy = o.nudgeY).nudged(dragX, dragY).snapped().let { o.copy(nudgeX = it.dx, nudgeY = it.dy) }

    /** [place] with the drag not saved yet (a preview that draws from the place, not from overlays). */
    fun moved(place: CaptionPlace?): CaptionPlace? = if (editor == null || (dragX == 0f && dragY == 0f)) place
        else (place ?: CaptionPlace()).nudged(dragX, dragY).snapped()
}

/**
 * Where the captions sit: Auto (the tool's own place: the safe area's bottom, or on the caption box / band) — shown when
 * [auto] — Bottom / Middle / Top; ← ↑ ↓ → move them 1 % of the frame at a time, Reset puts them back; "Move on the
 * preview" lets a drag on the preview move them ([CaptionDragLayer]). Every change is saved in the project and drawn on
 * the preview at once; the export burns the same place, always with the whole caption inside the frame.
 */
@Composable
internal fun CaptionPlaceControls(editor: CaptionPlaceEditor, tag: String, projectKey: String?, enabled: Boolean = true, auto: Boolean = true,
    drag: Boolean = true) {
    var shown by remember(editor, projectKey, CaptionMove.saves) { mutableStateOf(editor.currentPlace()) }
    fun set(p: CaptionPlace) { if (!enabled) return; CaptionMove.save(editor, p); shown = editor.currentPlace() }
    DubOptionLabel(tr(UiText.POSITION))
    WrapRow(Modifier.testTag("$tag-place")) {
        if (auto) DubOptionChip(tr(UiText.AUTO), shown.position == null, { set(shown.at(null)) }, "$tag-place-AUTO", enabled)
        listOf(LyricPosition.BOTTOM to UiText.MV_LYRIC_BOTTOM, LyricPosition.MIDDLE to UiText.MV_LYRIC_MIDDLE, LyricPosition.TOP to UiText.MV_LYRIC_TOP)
            .forEach { (p, label) ->
                val on = shown.position == p || (!auto && shown.position == null && p == LyricPosition.BOTTOM)
                DubOptionChip(tr(label), on, { set(shown.at(p)) }, "$tag-place-${p.name}", enabled)
            }
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val step = CaptionPlace.STEP
        GlassIconButton(AfIcons.Regular.CaretLeft, tr(UiText.CAPTION_MOVE_LEFT), { set(shown.nudged(-step, 0f)) }, Modifier.testTag("$tag-place-left"), enabled = enabled)
        GlassIconButton(AfIcons.Regular.CaretUp, tr(UiText.CAPTION_MOVE_UP), { set(shown.nudged(0f, -step)) }, Modifier.testTag("$tag-place-up"), enabled = enabled)
        GlassIconButton(AfIcons.Regular.CaretDown, tr(UiText.CAPTION_MOVE_DOWN), { set(shown.nudged(0f, step)) }, Modifier.testTag("$tag-place-down"), enabled = enabled)
        GlassIconButton(AfIcons.Regular.CaretRight, tr(UiText.CAPTION_MOVE_RIGHT), { set(shown.nudged(step, 0f)) }, Modifier.testTag("$tag-place-right"), enabled = enabled)
        if (!shown.isDefault) GlassButton(My.breakSyllables(tr(UiText.CAPTION_PLACE_RESET)), { set(CaptionPlace()) }, Modifier.testTag("$tag-place-reset"),
            enabled = enabled, small = true, icon = AfIcons.Regular.ArrowCounterClockwise)
    }
    if (shown.dx != 0f || shown.dy != 0f) AfText(My.breakSyllables(tr(UiText.CAPTION_PLACE_NUDGE, "x" to percent(shown.dx), "y" to percent(shown.dy))),
        Modifier.testTag("$tag-place-nudge"), muted = true, size = 12.sp)
    if (drag) {
        val on = CaptionMove.editor === editor && CaptionMove.tag == tag
        GlassSwitchRow(My.breakSyllables(tr(UiText.CAPTION_PLACE_DRAG)), on, { if (it) CaptionMove.start(editor, tag) else CaptionMove.stop() },
            Modifier.testTag("$tag-place-drag"), enabled = enabled)
        if (on) AfText(My.breakSyllables(tr(UiText.CAPTION_PLACE_DRAG_HINT)), Modifier.testTag("$tag-place-drag-hint"), muted = true, size = 12.sp)
        // Leaving the controls (another step, another project) ends the move and keeps what was dragged.
        DisposableEffect(editor, tag) { onDispose { if (CaptionMove.tag == tag) CaptionMove.stop() } }
    }
}

/** `+2 %` / `−3 %` of a nudge. */
private fun percent(v: Float): String {
    val p = (v * 1000).roundToInt() / 10.0
    val text = if (p == p.toLong().toDouble()) abs(p).toLong().toString() else abs(p).toString()
    return (if (p < 0) "−" else "+") + text + " %"
}

/**
 * While "Move on the preview" is on: the preview takes drags (its whole picture; the cyan frame shows it) and moves
 * the captions with them — drawn at once through [CaptionMove.moved], saved when the drag ends. Nothing otherwise.
 */
@Composable
internal fun BoxScope.CaptionDragLayer(tag: String) {
    if (CaptionMove.editor == null) return
    Box(Modifier.matchParentSize().border(2.dp, AutoFlowColors.Cyan).testTag("$tag-caption-drag").pointerInput(Unit) {
        detectDragGestures(onDragEnd = { CaptionMove.commit() }, onDragCancel = { CaptionMove.commit() }) { change, amount ->
            change.consume()
            if (size.width > 0 && size.height > 0) {
                CaptionMove.dragX += amount.x / size.width
                CaptionMove.dragY += amount.y / size.height
            }
        }
    })
}
