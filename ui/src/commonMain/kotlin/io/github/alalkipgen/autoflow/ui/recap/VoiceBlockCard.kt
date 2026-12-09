package io.github.alalkipgen.autoflow.ui.recap

import io.github.alalkipgen.autoflow.ui.icons.AfIcons
import io.github.alalkipgen.autoflow.ui.i18n.*
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.i18n.tr
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.alalkipgen.autoflow.core.recap.Recap
import io.github.alalkipgen.autoflow.core.recap.RecapV2
import io.github.alalkipgen.autoflow.core.recap.RecapScript
import io.github.alalkipgen.autoflow.core.recap.VoiceSource
import io.github.alalkipgen.autoflow.core.recap.VoiceTab
import io.github.alalkipgen.autoflow.ui.components.AfButton
import io.github.alalkipgen.autoflow.ui.components.AfCard
import io.github.alalkipgen.autoflow.ui.components.AfChip
import io.github.alalkipgen.autoflow.ui.components.AfText
import io.github.alalkipgen.autoflow.ui.components.AfTextField
import io.github.alalkipgen.autoflow.ui.components.AudioPlayButton
import io.github.alalkipgen.autoflow.ui.components.ButtonKind
import io.github.alalkipgen.autoflow.ui.components.WrapRow
import io.github.alalkipgen.autoflow.ui.recap.RecapModel.Companion.clock
import io.github.alalkipgen.autoflow.ui.recap.RecapModel.Companion.seconds
import io.github.alalkipgen.autoflow.ui.theme.AutoFlowColors
import io.github.alalkipgen.autoflow.ui.theme.AutoFlowShapes
import io.github.alalkipgen.autoflow.ui.theme.GlassColors
import io.github.alalkipgen.autoflow.ui.theme.GlassShapes
import io.github.alalkipgen.autoflow.ui.icons.AfIcon
import io.github.alalkipgen.autoflow.ui.components.*
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset

/**
 * Voice & Audio for a single block (DESIGN.md Voice step).
 * Tabs: Speak · Record (teleprompter) · Clean · Clone (Labs-only placeholder).
 * Shown when the owner taps a block row and opens its detail.
 */
@Composable
fun VoiceBlockCard(
    model: RecapModel,
    state: RecapUiState,
    recap: RecapV2,
    script: RecapScript,
    segmentIndex: Int,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    showBack: Boolean = true,
    showScript: Boolean = true,
    studio: Boolean = false,
) {
    val seg = script.segments.getOrNull(segmentIndex) ?: return
    val take = state.currentTake(segmentIndex)
    val stale = state.isStale(segmentIndex)
    val idle = !state.busy && state.recording == null
    var tab by remember { mutableStateOf(
        if (recap.voiceSource == VoiceSource.TTS) VoiceTab.SPEAK else VoiceTab.RECORD
    ) }
    // Per block: a take playing in one block must not start the next block's take when the detail moves on.
    var playing by remember(segmentIndex) { mutableStateOf(false) }

    val card: @Composable (@Composable ColumnScope.() -> Unit) -> Unit = { body ->
        // Studio: the microphone-stage tile card.
        if (studio) TileCard(tr(UiText.V3_BLOCK_TOOLS), RecapTiles.BlockTools, modifier, content = body)
        else AfCard(tr(UiText.VOICE_BLOCK_TITLE, "segmentIndex1" to (segmentIndex + 1)), modifier = modifier, content = body)
    }
    card {
        // Back link
        if (showBack) AfButton(tr(UiText.BACK), onClose, icon = AfIcons.Regular.Back)
        if (!studio) {
            AfText("${clock(seg.startMs)}–${clock(seg.endMs)} · ${seconds(seg.durationMs)}", muted = true, size = 12.sp)
            TakeVoiceLabel(recap.takeFor(state.story!!.blocks[segmentIndex].id), recap.voiceLock)
        }

        // Tab row — studio: one segmented glass control (waveform / microphone / broom) + Clone as a disabled chip.
        if (studio) {
            val tabs = VoiceTab.entries.filter { it != VoiceTab.CLONE }
            GlassSegmented(tabs.map { GlassSegment(voiceTabLabel(it, LocalUiLanguage.current), null, icon = it.icon()) }, tabs.indexOf(tab),
                { tab = tabs[it] })
            WrapRow { GlassFilterChip("${voiceTabLabel(VoiceTab.CLONE, LocalUiLanguage.current)} · ${tr(UiText.V3_PLANNED)}", false, {}, enabled = false,
                leading = { ink -> AfIcon(AfIcons.Regular.Clock, tint = ink, size = 14.dp) }) }
        } else WrapRow {
            VoiceTab.entries.filter { it != VoiceTab.CLONE }.forEach { t ->
                AfChip(voiceTabLabel(t, LocalUiLanguage.current), tab == t, onClick = { tab = t })
            }
            // Clone: Labs placeholder (always disabled)
            AfChip("${voiceTabLabel(VoiceTab.CLONE, LocalUiLanguage.current)} · ${tr(UiText.V3_PLANNED)}", false, onClick = {}, enabled = false)
        }

        when (tab) {
            VoiceTab.SPEAK -> SpeakTab(model, state, recap, script, segmentIndex, idle, seg.textMy, showScript, !studio)
            VoiceTab.RECORD -> RecordTab(model, state, recap, script, segmentIndex, idle, seg, take, stale, playing, !studio, studio) { playing = !playing }
            VoiceTab.CLEAN -> CleanTab(model, state, segmentIndex, idle, take, studio)
            VoiceTab.CLONE -> AfText(tr(UiText.VOICE_CLONE_LABS), muted = true)
        }
    }
}

@Composable
private fun SpeakTab(
    model: RecapModel,
    state: RecapUiState,
    recap: RecapV2,
    script: RecapScript,
    index: Int,
    idle: Boolean,
    text: String,
    showScript: Boolean,
    showAction: Boolean,
) {
    val seg = script.segments[index]
    if (showScript) AfText(seg.textMy, size = 13.sp)
    if (showAction) AfText(tr(UiText.VOICE_DETAILS, "ttsVoice" to (recap.ttsVoice), "name" to (recap.voiceSource.name)), muted = true, size = 11.sp)
    if (showAction) WrapRow {
        AfButton(tr(UiText.SPEAK_BLOCK), { model.speak(index) },
            kind = ButtonKind.Primary, enabled = idle && text.isNotBlank(), icon = AfIcons.Regular.Volume)
    }
    // Per-chunk caption timing edit: the caption window in voice time (0 = the take starts);
    // saved as captions.chunkEdits — the movie clips are not changed.
    val window = state.captionWindow(index) ?: return
    val timing: @Composable () -> Unit = {
        TimingEditRow(window.first, window.second, state.hasCaptionTiming(index), { model.resetCaptionTiming(index) }) { start, end ->
            model.saveSegmentTiming(index, start, end)
        }
    }
    if (showAction) timing() else io.github.alalkipgen.autoflow.ui.components.SectionCard(tr(UiText.V3_MORE_OPTIONS), initiallyExpanded = false,
        tile = RecapTiles.MoreOptions) { TimingEditRow(window.first, window.second, state.hasCaptionTiming(index), { model.resetCaptionTiming(index) },
            glass = true) { start, end -> model.saveSegmentTiming(index, start, end) } }
}

/**
 * Inline caption timing editor: the caption's start / end in the voice take (m:ss.s, 0 = the take
 * starts), two text fields, Save; "Automatic" drops the owner's timing.
 */
@Composable
internal fun TimingEditRow(startMs: Long, endMs: Long, custom: Boolean, onReset: () -> Unit, glass: Boolean = false, onSave: (Long, Long) -> Boolean) {
    var editing by remember(startMs, endMs) { mutableStateOf(false) }
    var startText by remember(startMs) { mutableStateOf(CaptionTimingText.format(startMs)) }
    var endText by remember(endMs) { mutableStateOf(CaptionTimingText.format(endMs)) }

    if (glass) {
        // Clock row; Edit (pencil) / Automatic (arrow-counter-clockwise); editing = mono fields with an
        // arrow-right icon between them, Cancel / Save (check) side by side.
        val save = {
            val s = CaptionTimingText.resolve(startText, startMs)
            val e = CaptionTimingText.resolve(endText, endMs)
            if (s != null && e != null && onSave(s, e)) editing = false
        }
        if (!editing) {
            GlassFact(AfIcons.Regular.Clock, tr(UiText.CAPTION_WINDOW, "msToFieldstartMs" to (CaptionTimingText.format(startMs)), "msToFieldendMs" to (CaptionTimingText.format(endMs)),
                "ifcustomelse" to (if (custom) "" else tr(UiText.AUTOMATIC_SUFFIX))), colour = AutoFlowColors.Muted, caption = true)
            WrapRow {
                GlassButton(tr(UiText.EDIT_CAPTION_TIMING), { editing = true }, icon = AfIcons.Regular.Edit, small = true)
                if (custom) GlassButton(tr(UiText.AUTOMATIC), onReset, icon = AfIcons.Regular.ArrowCounterClockwise, small = true)
            }
        } else {
            AfText(tr(UiText.CAPTION_TIMING_VOICE), bold = true)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                AfTextField(startText, { startText = it }, tr(UiText.TIME_START), Modifier.weight(1f))
                AfIcon(AfIcons.Regular.ArrowRight, tint = AutoFlowColors.Muted, size = 16.dp)
                AfTextField(endText, { endText = it }, tr(UiText.TIME_END), Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GlassButton(tr(UiText.CANCEL), { editing = false }, Modifier.weight(1f))
                GlassButton(tr(UiText.SAVE), save, Modifier.weight(1f), kind = ButtonKind.Primary, icon = AfIcons.Regular.Check)
            }
        }
        return
    }
    if (!editing) {
        AfText(tr(UiText.CAPTION_WINDOW, "msToFieldstartMs" to (CaptionTimingText.format(startMs)), "msToFieldendMs" to (CaptionTimingText.format(endMs)), "ifcustomelse" to (if (custom) "" else tr(UiText.AUTOMATIC_SUFFIX))), muted = true, size = 11.sp)
        WrapRow {
            AfButton(tr(UiText.EDIT_CAPTION_TIMING), { editing = true }, enabled = true)
            if (custom) AfButton(tr(UiText.AUTOMATIC), onReset)
        }
    } else {
        AfText(tr(UiText.CAPTION_TIMING_VOICE), bold = true, size = 12.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            io.github.alalkipgen.autoflow.ui.components.AfTextField(
                startText, { startText = it }, tr(UiText.TIME_START),
                modifier = androidx.compose.ui.Modifier.weight(1f)
            )
            AfIcon(AfIcons.Regular.ArrowRight, tint = AutoFlowColors.Muted, size = 16.dp)
            io.github.alalkipgen.autoflow.ui.components.AfTextField(
                endText, { endText = it }, tr(UiText.TIME_END),
                modifier = androidx.compose.ui.Modifier.weight(1f)
            )
        }
        WrapRow {
            AfButton(tr(UiText.SAVE), {
                val s = CaptionTimingText.resolve(startText, startMs)
                val e = CaptionTimingText.resolve(endText, endMs)
                if (s != null && e != null && onSave(s, e)) editing = false
            }, kind = ButtonKind.Primary)
            AfButton(tr(UiText.CANCEL), { editing = false })
        }
    }
}

/**
 * The caption timing field text (`m:ss.t`), worked out with whole numbers so it reads the same in every phone
 * language and never shows `0:60.0`; a field left as it was keeps its exact milliseconds.
 */
internal object CaptionTimingText {
    private val minutesForm = Regex("([0-9]+):([0-9]+)(?:[.,]([0-9]{1,3}))?")
    private val secondsForm = Regex("([0-9]+)(?:[.,]([0-9]{1,3}))?")

    /** [ms] rounded to the nearest tenth of a second; below 0 reads as 0. */
    fun format(ms: Long): String {
        val tenths = (ms.coerceAtLeast(0) + 50) / 100
        val seconds = tenths % 600
        return "${tenths / 600}:${(seconds / 10).toString().padStart(2, '0')}.${seconds % 10}"
    }

    /** `m:ss.t`, `m:ss`, `ss.t` or `ss` (a dot or a comma, Burmese digits too) in milliseconds; null when it is not a time. */
    fun parse(text: String): Long? {
        val t = text.trim().map { if (it in '\u1040'..'\u1049') '0' + (it - '\u1040') else it }.joinToString("")
        minutesForm.matchEntire(t)?.let { m ->
            val minutes = m.groupValues[1].toLongOrNull()?.takeIf { it <= MAX_MINUTES } ?: return null
            val seconds = m.groupValues[2].toLongOrNull()?.takeIf { it <= MAX_MINUTES * 60 } ?: return null
            return (minutes * 60 + seconds) * 1000 + fraction(m.groupValues[3])
        }
        secondsForm.matchEntire(t)?.let { m ->
            val seconds = m.groupValues[1].toLongOrNull()?.takeIf { it <= MAX_MINUTES * 60 } ?: return null
            return seconds * 1000 + fraction(m.groupValues[2])
        }
        return null
    }

    /** What Save keeps for a field: [original] when [text] still reads as it was shown, else the time typed. */
    fun resolve(text: String, original: Long): Long? = if (text.trim() == format(original)) original else parse(text)

    private fun fraction(digits: String): Long = if (digits.isEmpty()) 0 else digits.padEnd(3, '0').toLong()

    /** Far beyond any voice take; keeps the arithmetic far from overflow. */
    private const val MAX_MINUTES = 100_000L
}

@Composable
private fun RecordTab(
    model: RecapModel,
    state: RecapUiState,
    recap: RecapV2,
    script: RecapScript,
    index: Int,
    idle: Boolean,
    seg: io.github.alalkipgen.autoflow.core.recap.RecapSegment,
    take: io.github.alalkipgen.autoflow.core.recap.BlockTake?,
    stale: Boolean,
    playing: Boolean,
    showPlay: Boolean,
    glass: Boolean = false,
    onPlay: () -> Unit,
) {
    // Teleprompter: current line big, next muted
    val next = script.segments.getOrNull(index + 1)
    TeleprompterDisplay(seg.textMy, next?.textMy, recording = glass && state.recording == index, glass = glass)
    if (glass) {
        // Glass Record (microphone-stage) / Import file (upload-simple) / play; recording = Stop (danger, stop) + Cancel.
        WrapRow {
            if (state.recording == index) {
                GlassButton(tr(UiText.STOP), { model.stopRecording() }, kind = ButtonKind.Danger, icon = AfIcons.Fill.Stop)
                GlassButton(tr(UiText.CANCEL), { model.cancelRecording() })
            } else {
                if (model.canRecord) GlassButton(tr(UiText.RECORD), { model.startRecording(index) }, kind = ButtonKind.Primary,
                    enabled = idle && seg.textMy.isNotBlank(), icon = AfIcons.Regular.Dub)
                GlassButton(tr(UiText.IMPORT_FILE), { model.importTake(index) }, enabled = idle && seg.textMy.isNotBlank(), icon = AfIcons.Regular.Upload)
            }
            val file = state.takeFiles[index]
            if (showPlay && take != null && file != null) AudioPlayButton(file, playing, onPlay, glass = true, glassIcon = AfIcons.Fill.Play)
        }
        if (stale) GlassFact(AfIcons.Fill.Warn, tr(UiText.TAKE_TEXT_CHANGED, "STALE" to (tr(UiText.STALE))), colour = AutoFlowColors.WarningText,
            iconColour = AutoFlowColors.Amber)
        return
    }

    WrapRow {
        if (state.recording == index) {
            AfButton(tr(UiText.STOP), { model.stopRecording() }, kind = ButtonKind.Danger, icon = AfIcons.Fill.Square)
            AfButton(tr(UiText.CANCEL), { model.cancelRecording() })
        } else {
            if (model.canRecord) {
                AfButton(tr(UiText.RECORD), { model.startRecording(index) }, kind = ButtonKind.Primary,
                    enabled = idle && seg.textMy.isNotBlank(), icon = AfIcons.Regular.Dub)
            }
            AfButton(tr(UiText.IMPORT_FILE), { model.importTake(index) }, enabled = idle && seg.textMy.isNotBlank())
        }
        val file = state.takeFiles[index]
        if (showPlay && take != null && file != null) AudioPlayButton(file, playing, onPlay)
    }
    if (stale) AfText(tr(UiText.TAKE_TEXT_CHANGED, "STALE" to (tr(UiText.STALE))), color = AutoFlowColors.Amber, size = 12.sp)
}

@Composable
private fun CleanTab(
    model: RecapModel,
    state: RecapUiState,
    index: Int,
    idle: Boolean,
    take: io.github.alalkipgen.autoflow.core.recap.BlockTake?,
    glass: Boolean = false,
) {
    if (take == null) {
        AfText(tr(UiText.TAKE_FIRST), muted = true)
        return
    }
    if (glass) {
        // Info row + primary Clean (scissors).
        GlassFact(AfIcons.Regular.Info, tr(UiText.CLEAN_HINT), colour = AutoFlowColors.Muted, caption = true)
        WrapRow { GlassButton(tr(UiText.CLEAN_TAKE), { model.cleanTake(index) }, enabled = idle, kind = ButtonKind.Primary, icon = AfIcons.Regular.Scissors) }
        return
    }
    AfText(tr(UiText.CLEAN_HINT), muted = true, size = 12.sp)
    // Polish / trim silence via ffmpeg silenceremove (available after render).
    AfButton(tr(UiText.CLEAN_TAKE), { model.cleanTake(index) }, enabled = idle, kind = ButtonKind.Primary, icon = AfIcons.Regular.Scissors)
}

/**
 * Teleprompter display: current segment text large, next segment text muted below.
 */
@Composable
private fun TeleprompterDisplay(current: String, next: String?, recording: Boolean = false, glass: Boolean = false) {
    // Glass: inner glass box; recording = a red 1.5 dp outline and a red dot.
    val shape = if (glass) GlassShapes.MenuRow else AutoFlowShapes.Card
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (glass) GlassColors.MonoFill else AutoFlowColors.Well)
            .border(if (recording) 1.5.dp else AutoFlowShapes.Border, if (recording) AutoFlowColors.Failed else AutoFlowColors.Line, shape)
            .drawBehind { if (recording) drawCircle(AutoFlowColors.Failed, 5.dp.toPx(), Offset(size.width - 14.dp.toPx(), 14.dp.toPx())) }
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Current segment — big
        AfText(current.ifBlank { tr(UiText.EMPTY_SCRIPT_FIRST) }, size = 20.sp,
            color = if (current.isBlank()) AutoFlowColors.Muted else Color.White, bold = true)
        // Next segment — muted preview
        next?.let {
            Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)).background(AutoFlowColors.Background).padding(8.dp)) {
                AfText(tr(UiText.TELEPROMPTER_NEXT, "it" to (it)), size = 13.sp, muted = true)
            }
        }
    }
}

/** Burmese Voice & Audio tab name (DESIGN.md "Voice"). */
internal fun voiceTabLabel(tab: VoiceTab, language: UiLanguage = UiLanguage.ENGLISH): String = when (tab) {
    VoiceTab.SPEAK -> UiText.VOICE_TAB_SPEAK.text(language)
    VoiceTab.RECORD -> UiText.VOICE_TAB_RECORD.text(language)
    VoiceTab.CLEAN -> UiText.VOICE_TAB_CLEAN.text(language)
    VoiceTab.CLONE -> UiText.VOICE_TAB_CLONE.text(language)
}

/** The studio tab's icon: Speak waveform · Record microphone · Clean broom. */
private fun VoiceTab.icon() = when (this) {
    VoiceTab.SPEAK -> AfIcons.Regular.Wave
    VoiceTab.RECORD -> AfIcons.Regular.Microphone
    VoiceTab.CLEAN -> AfIcons.Regular.Broom
    VoiceTab.CLONE -> AfIcons.Regular.Clock
}
