package io.github.alalkipgen.autoflow.ui.dubbing

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.alalkipgen.autoflow.core.dubbing.DubRules
import io.github.alalkipgen.autoflow.core.subtitles.TimeText
import io.github.alalkipgen.autoflow.ui.components.AfText
import io.github.alalkipgen.autoflow.ui.components.ButtonKind
import io.github.alalkipgen.autoflow.ui.components.GlassButton
import io.github.alalkipgen.autoflow.ui.components.WrapRow
import io.github.alalkipgen.autoflow.ui.i18n.My
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.i18n.tr
import io.github.alalkipgen.autoflow.ui.icons.AfIcons
import io.github.alalkipgen.autoflow.ui.subtitles.FieldLabel
import io.github.alalkipgen.autoflow.ui.subtitles.LineTimeRow
import io.github.alalkipgen.autoflow.ui.subtitles.Playhead
import io.github.alalkipgen.autoflow.ui.subtitles.ShiftTimesCard
import io.github.alalkipgen.autoflow.ui.subtitles.TimeStepper
import io.github.alalkipgen.autoflow.ui.theme.AfType

/**
 * Dub line timing, the Dub script line's ⋯ menu: its Start and End (± [nudgeMs], a typed `m:ss.t`, or the playhead),
 * Move line (start and end together ± [nudgeMs]), the line's voice offset, Shift times (all lines, or from this line) and Undo / Redo of these
 * edits. Each change is a new `st` version at once; the approval and the takes stay, and the line's fit is checked again.
 */
@Composable
internal fun DubLineTiming(model: DubScriptModel, r: DubScriptRow, nudgeMs: Long, playhead: Playhead?) {
    val ui by model.state.collectAsState()
    var start by remember(r.id, r.startMs) { mutableStateOf(TimeText.show(r.startMs)) }
    var end by remember(r.id, r.endMs) { mutableStateOf(TimeText.show(r.endMs)) }
    // − / + and Use playhead start from what is typed when it is a time.
    fun typedStart() = TimeText.parse(start) ?: r.startMs
    fun typedEnd() = TimeText.parse(end) ?: r.endMs
    val tag = "dub-${r.id}"
    val s = nudgeMs / 1000.0
    Column(Modifier.fillMaxWidth().testTag("dub-timing-${r.id}"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        LineTimeRow(UiText.SUB_START, start, { start = it }, "start", nudgeMs, Modifier,
            playhead?.let { p -> { model.setTimes(r.id, p.positionMs, typedEnd()) } }, tag) { d -> model.setTimes(r.id, typedStart() + d, typedEnd()) }
        LineTimeRow(UiText.SUB_END, end, { end = it }, "end", nudgeMs, Modifier,
            playhead?.let { p -> { model.setTimes(r.id, typedStart(), p.positionMs) } }, tag) { d -> model.setTimes(r.id, typedStart(), typedEnd() + d) }
        WrapRow(spacing = 8.dp) {
            GlassButton(My.breakSyllables(tr(UiText.DUB_MOVE_LINE, "s" to "−$s")), { model.nudge(r.id, -nudgeMs) }, Modifier.testTag("dub-nudge-m-${r.id}"),
                icon = AfIcons.Regular.CaretLeft, small = true)
            GlassButton(My.breakSyllables(tr(UiText.DUB_MOVE_LINE, "s" to "+$s")), { model.nudge(r.id, nudgeMs) }, Modifier.testTag("dub-nudge-p-${r.id}"),
                trailingIcon = AfIcons.Regular.CaretRight, small = true)
            if (start != TimeText.show(r.startMs) || end != TimeText.show(r.endMs))
                GlassButton(tr(UiText.SAVE), { model.setTimes(r.id, start, end) }, Modifier.testTag("dub-times-save-${r.id}"), kind = ButtonKind.Primary,
                    icon = AfIcons.Regular.Check, small = true)
        }
        VoiceOffsetRow(model, r)
        ShiftTimesCard({ d, from -> model.shift(d, if (from) r.id else null) }, r.n - 1, tag = "dub")
        WrapRow(spacing = 8.dp) {
            GlassButton(tr(UiText.SUB_UNDO), { model.undoTiming() }, Modifier.testTag("dub-timing-undo"), enabled = ui.undo.isNotEmpty(),
                icon = AfIcons.Regular.ArrowCounterClockwise, small = true)
            GlassButton(tr(UiText.SUB_REDO), { model.redoTiming() }, Modifier.testTag("dub-timing-redo"), enabled = ui.redo.isNotEmpty(),
                icon = AfIcons.Regular.Redo, small = true)
        }
    }
}

/** Voice offset: [ − | ms | + ] in 50 ms steps or a typed value (Save), and Reset; only the voice moves, never the line. */
@Composable
private fun VoiceOffsetRow(model: DubScriptModel, r: DubScriptRow) {
    var typed by remember(r.id, r.voiceOffsetMs) { mutableStateOf(offsetText(r.voiceOffsetMs)) }
    val value = parseOffset(typed)
    val step = DubRules.VOICE_OFFSET_STEP_MS
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        FieldLabel(UiText.DUB_VOICE_OFFSET)
        WrapRow(spacing = 8.dp) {
            TimeStepper(typed, { typed = it }, tr(UiText.DUB_VOICE_OFFSET), "dub-${r.id}-offset", "−$step ms", "+$step ms",
                { model.setVoiceOffset(r.id, (value ?: r.voiceOffsetMs) - step) }, { model.setVoiceOffset(r.id, (value ?: r.voiceOffsetMs) + step) })
            if (value != null && value != r.voiceOffsetMs)
                GlassButton(tr(UiText.SAVE), { model.setVoiceOffset(r.id, value) }, Modifier.testTag("dub-offset-save-${r.id}"), kind = ButtonKind.Primary,
                    icon = AfIcons.Regular.Check, small = true)
            if (r.voiceOffsetMs != 0L)
                GlassButton(tr(UiText.VOICE_OFFSET_RESET), { model.setVoiceOffset(r.id, 0) }, Modifier.testTag("dub-offset-reset-${r.id}"),
                    icon = AfIcons.Regular.ArrowCounterClockwise, small = true)
        }
        AfText(tr(UiText.DUB_VOICE_OFFSET_NOTE), muted = true, type = AfType.Caption)
    }
}

/** An offset as the field shows it: `+250`, `0`, `−300`. */
internal fun offsetText(ms: Long): String = if (ms > 0) "+$ms" else if (ms < 0) "−${-ms}" else "0"

/** A typed offset in ms (`250`, `+250`, `-300`, `−300 ms`); null when it is not a whole number. */
internal fun parseOffset(text: String): Long? = text.trim().removeSuffix("ms").trim().replace('−', '-').removePrefix("+").toLongOrNull()
