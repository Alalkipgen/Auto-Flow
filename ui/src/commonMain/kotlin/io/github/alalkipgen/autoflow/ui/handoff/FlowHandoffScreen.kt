package io.github.alalkipgen.autoflow.ui.handoff

import io.github.alalkipgen.autoflow.ui.components.paneScroll
import io.github.alalkipgen.autoflow.ui.storyboard.text
import io.github.alalkipgen.autoflow.ui.i18n.*
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.i18n.tr
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.alalkipgen.autoflow.core.model.HandoffState
import io.github.alalkipgen.autoflow.core.model.Pass
import io.github.alalkipgen.autoflow.ui.components.AfButton
import io.github.alalkipgen.autoflow.ui.components.AfChip
import io.github.alalkipgen.autoflow.ui.components.AfText
import io.github.alalkipgen.autoflow.ui.components.AfTextField
import io.github.alalkipgen.autoflow.ui.components.ButtonKind
import io.github.alalkipgen.autoflow.ui.components.WrapRow
import io.github.alalkipgen.autoflow.ui.components.decodeImage
import io.github.alalkipgen.autoflow.ui.components.LocalCompact
import io.github.alalkipgen.autoflow.ui.components.screenPadding
import io.github.alalkipgen.autoflow.ui.theme.AutoFlowColors
import io.github.alalkipgen.autoflow.ui.theme.AutoFlowShapes
import kotlinx.coroutines.launch
import io.github.alalkipgen.autoflow.ui.i18n.My
import io.github.alalkipgen.autoflow.ui.icons.AfIcons

/**
 * Flow Handoff screen: shot list → copy prompt → open Flow → import video → accept.
 * File bytes are read by [readBytes] (platform-provided).
 */
@Composable
fun FlowHandoffScreen(
    model: FlowHandoffModel,
    readBytes: suspend (String) -> ByteArray?,
    modifier: Modifier = Modifier,
) {
    val state by model.state.collectAsState(model.current())
    val compact = LocalCompact.current
    val scope = rememberCoroutineScope()

    Column(
        modifier.fillMaxSize().paneScroll(rememberScrollState()).padding(screenPadding).widthIn(max = 860.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            AfText(tr(UiText.FLOW_HANDOFF), size = 18.sp, bold = true)
            // OPEN_FLOW dropped its " ↗": the arrow-square-out icon keeps the "opens outside" cue here.
            AfButton(tr(UiText.OPEN_FLOW), { model.openFlow() }, kind = ButtonKind.Flow, icon = io.github.alalkipgen.autoflow.ui.icons.AfIcons.Regular.ArrowSquareOut)
        }
        AfText(tr(UiText.FLOW_MANUAL_STEPS), muted = true, size = 12.sp)

        when {
            state.projectName == null -> AfText(tr(UiText.OPEN_PROJECT_FIRST), muted = true)
            state.rows.isEmpty() -> AfText(tr(UiText.NO_SHOTS_STORYBOARD), muted = true)
            else -> {
                CreditCounter(state, model)
                BatchPanel(state, model)
                state.message?.let { AfText(state.notice?.text(LocalUiLanguage.current) ?: it, color = AutoFlowColors.Amber) }
                state.rows.forEach { row ->
                    HandoffCard(row, compact, model, importVideo = {
                        scope.launch { model.pickAndImportVideo(row.number) { readBytes(it) } }
                    }, fast = state.creditHintFast, quality = state.creditHintQuality)
                }
            }
        }
    }
}

/** One shot's handoff card; [showHeader] = false on the Studio v2 shot sheet, which has its own header. */
@Composable
internal fun HandoffCard(
    row: HandoffRow,
    compact: Boolean,
    model: FlowHandoffModel,
    importVideo: () -> Unit,
    fast: Int,
    quality: Int,
    showHeader: Boolean = true,
    noPromptText: String = tr(UiText.FLOW_COMPILE_FIRST),
    /** False on the shot sheet, whose sticky bar owns the one Copy prompt action (same model call and gate). */
    showCopy: Boolean = true,
) {
    var showCredits by remember(row.number) { mutableStateOf(false) }
    var creditInput by remember(row.number) { mutableStateOf("") }

    Column(
        Modifier
            .fillMaxWidth()
            .clip(AutoFlowShapes.Card)
            .border(AutoFlowShapes.Border,
                when {
                    row.accepted -> AutoFlowColors.Green
                    row.state == HandoffState.IMPORTED -> AutoFlowColors.Cyan
                    row.state == HandoffState.SENT_TO_FLOW -> AutoFlowColors.Purple
                    else -> AutoFlowColors.Line
                },
                AutoFlowShapes.Card)
            .background(AutoFlowColors.Card)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Header
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (showHeader) {
                AfText(tr(UiText.SHOT_NUMBER, "n" to row.number), bold = true, size = 14.sp)
                AfText(row.timecode, muted = true, size = 12.sp)
            }
            handoffBadges(row.state, row.accepted).forEach { StatePill(it) }
        }
        if (showHeader) row.lyric.takeIf { it.isNotBlank() }?.let { AfText(My.breakSyllables(it), size = 12.sp) }

        // What is attached: reference image and video thumbnails (phone test v0.1.14, fix 2)
        WrapRow {
            RefThumb(row, model)
            VideoThumb(row, model)
        }

        // Gate warning
        row.gateMsg?.let {
            AfText("⚠ ${row.blocker?.text(LocalUiLanguage.current) ?: it}", color = AutoFlowColors.Amber, size = 12.sp)
        }

        // Prompt preview
        row.promptText?.let { prompt ->
            Box(
                Modifier.fillMaxWidth()
                    .clip(AutoFlowShapes.Card)
                    .background(AutoFlowColors.Background)
                    .border(AutoFlowShapes.Border, AutoFlowColors.Line, AutoFlowShapes.Card)
                    .padding(8.dp),
            ) {
                AfText(prompt.take(200) + if (prompt.length > 200) "…" else "", size = 11.sp)
            }
        } ?: AfText(noPromptText, muted = true, size = 12.sp)

        // Pass toggle
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            AfText(tr(UiText.PASS_LABEL), muted = true, size = 12.sp)
            Pass.entries.forEach { p ->
                val on = row.pass == p
                val label = if (p == Pass.DRAFT) tr(UiText.PASS_DRAFT) else tr(UiText.PASS_FINAL)
                Box(
                    Modifier
                        .clip(AutoFlowShapes.Card)
                        .border(AutoFlowShapes.Border, if (on) AutoFlowColors.Purple else AutoFlowColors.Line, AutoFlowShapes.Card)
                        .background(if (on) AutoFlowColors.Purple.copy(alpha = 0.18f) else AutoFlowColors.Panel)
                        .clickable { model.setPass(row.number, p) }
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                ) {
                    AfText(label, color = if (on) AutoFlowColors.Purple else AutoFlowColors.Muted, size = 11.sp)
                }
            }
        }

        if (row.batchable) {
            AfChip((if (row.inBatch) "☑ " else "☐ ") + tr(UiText.IN_BATCH), row.inBatch, { model.toggleBatch(row.number) })
        }

        // Actions
        WrapRow {
            HandoffActions(row, model, importVideo, showCredits = showCredits, onShowCredits = { showCredits = true }, showCopy = showCopy)
        }
        if (row.askCredits || showCredits) {
            CreditQuestion(row, model, creditInput, onCreditChange = { creditInput = it }, fast, quality, onDone = {
                showCredits = false
                creditInput = ""
            })
        } else if (row.creditsLogged > 0) {
            AfText(tr(UiText.CREDITS_LOGGED, "creditsLogged" to (row.creditsLogged)), muted = true, size = 11.sp)
        }
    }
}

@Composable
internal fun RefThumb(row: HandoffRow, model: FlowHandoffModel) {
    val image by produceState<ImageBitmap?>(null, row.refImage) {
        value = row.refImage?.let { model.refThumbnail(row.number)?.let(::decodeImage) }
    }
    MediaTile(
        label = refThumbLabel(row, LocalUiLanguage.current),
        image = image,
        present = row.refImage != null,
        emptyText = tr(UiText.NO_IMAGE),
        play = false,
        onClick = if (row.refImage != null) ({ model.openRefImage(row.number) }) else null,
        description = tr(UiText.REFERENCE_SHOT_DESCRIPTION, "number" to (row.number)),
    )
}

@Composable
internal fun VideoThumb(row: HandoffRow, model: FlowHandoffModel) {
    val image by produceState<ImageBitmap?>(null, row.shownVideo) {
        value = row.shownVideo?.let { model.videoThumbnail(row.number)?.let(::decodeImage) }
    }
    MediaTile(
        label = videoThumbLabel(row, LocalUiLanguage.current),
        image = image,
        present = row.shownVideo != null,
        emptyText = tr(UiText.NO_VIDEO),
        play = true,
        onClick = if (row.shownVideo != null) ({ model.playVideo(row.number) }) else null,
        description = tr(UiText.VIDEO_SHOT_DESCRIPTION, "number" to (row.number)),
    )
}

/** One labelled thumbnail: the picture (or a dashed "No …" box), and a ▶ mark on videos; tap opens the file. */
@Composable
private fun MediaTile(
    label: String,
    image: ImageBitmap?,
    present: Boolean,
    emptyText: String,
    play: Boolean,
    onClick: (() -> Unit)?,
    description: String,
) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        AfText(label, muted = !present, size = 11.sp)
        Box(
            Modifier.size(width = THUMB_W.dp, height = THUMB_H.dp)
                .clip(AutoFlowShapes.Card)
                .background(AutoFlowColors.Background)
                .border(AutoFlowShapes.Border, if (present) AutoFlowColors.Line else AutoFlowColors.Line.copy(alpha = 0.5f), AutoFlowShapes.Card)
                .let { m -> onClick?.let { m.clickable(onClick = it) } ?: m },
            contentAlignment = Alignment.Center,
        ) {
            when {
                image != null -> Image(image, contentDescription = description, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                present -> AfText(if (play) tr(UiText.VIDEO) else tr(UiText.IMAGE), muted = true, size = 11.sp)
                else -> AfText(emptyText, muted = true, size = 11.sp)
            }
            if (play && present) {
                Box(
                    Modifier.clip(AutoFlowShapes.Card).background(AutoFlowColors.Background.copy(alpha = 0.7f))
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                ) { AfText("▶", size = 16.sp) }
            }
        }
    }
}

internal const val THUMB_W = 128
internal const val THUMB_H = 72

/** "Reference image" / "Reference image (not approved)" / "No reference image". */
internal fun refThumbLabel(row: HandoffRow, language: UiLanguage = UiLanguage.ENGLISH): String = when {
    row.refImage == null -> UiText.REF_NONE
    !row.refApproved -> UiText.REF_UNAPPROVED
    else -> UiText.REF_IMAGE
}.text(language)

/** "Accepted video" / "Latest video (2 of 2)" / "Imported video" / "No video yet". */
internal fun videoThumbLabel(row: HandoffRow, language: UiLanguage = UiLanguage.ENGLISH): String = when {
    row.shownVideo == null -> UiText.VIDEO_NONE_YET.text(language)
    row.accepted -> UiText.VIDEO_ACCEPTED.text(language)
    row.videoCount > 1 -> UiText.VIDEO_LATEST.text(language, "n" to row.videoCount)
    else -> UiText.VIDEO_IMPORTED.text(language)
}

@Composable
private fun HandoffActions(
    row: HandoffRow,
    model: FlowHandoffModel,
    importVideo: () -> Unit,
    showCredits: Boolean,
    onShowCredits: () -> Unit,
    showCopy: Boolean = true,
) {
    val hasPrompt = row.promptText != null
    if (showCopy) AfButton("📋 ${tr(UiText.COPY_PROMPT)}", { model.copyPrompt(row.number) },
        kind = ButtonKind.Primary,
        enabled = hasPrompt && row.gateMsg == null,
    )
    AfButton(tr(UiText.IMPORT_VIDEO), importVideo, kind = ButtonKind.Secondary, enabled = !row.accepted, icon = AfIcons.Regular.Upload)
    if (row.videoCount > 0 && !row.accepted) {
        AfButton("✓ ${tr(UiText.ACCEPT_VIDEO)}", { model.acceptVideo(row.number) }, kind = ButtonKind.Secondary)
    }
    if (row.videoCount > 0 && !row.askCredits && !showCredits) {
        AfButton(tr(UiText.LOG_CREDITS), onShowCredits, kind = ButtonKind.Secondary)
    }
}

/** "Credits used? [20] (Fast) / [100] (Quality) / custom / skip" (docs/specs/music-video.md). */
@Composable
private fun CreditQuestion(
    row: HandoffRow,
    model: FlowHandoffModel,
    creditInput: String,
    onCreditChange: (String) -> Unit,
    fast: Int,
    quality: Int,
    onDone: () -> Unit,
) {
    AfText(tr(UiText.CREDITS_QUESTION), size = 12.sp)
    WrapRow {
        AfButton(tr(UiText.CREDITS_FAST, "n" to fast), { model.logCredits(row.number, fast); onDone() },
            kind = if (row.creditDefault == fast) ButtonKind.Primary else ButtonKind.Secondary)
        AfButton(tr(UiText.CREDITS_QUALITY, "n" to quality), { model.logCredits(row.number, quality); onDone() },
            kind = if (row.creditDefault == quality && fast != quality) ButtonKind.Primary else ButtonKind.Secondary)
        AfTextField(
            value = creditInput,
            onChange = { v -> onCreditChange(v.filter { it.isDigit() }.take(5)) },
            placeholder = tr(UiText.CUSTOM_CREDITS),
            modifier = Modifier.widthIn(max = 100.dp),
        )
        AfButton(tr(UiText.SAVE), { creditInput.toIntOrNull()?.let { model.logCredits(row.number, it) }; onDone() },
            kind = ButtonKind.Secondary, enabled = creditInput.toIntOrNull() != null)
        AfButton(tr(UiText.SKIP_CREDITS), { model.skipCredits(row.number); onDone() }, kind = ButtonKind.Secondary)
    }
}

/** Manual Flow credit counter (DESIGN.md): today / this month, and the month's log with ✕ to fix a wrong line. */
@Composable
internal fun CreditCounter(state: FlowHandoffUiState, model: FlowHandoffModel) {
    var open by remember { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth()
            .clip(AutoFlowShapes.Card)
            .border(AutoFlowShapes.Border, AutoFlowColors.Line, AutoFlowShapes.Card)
            .background(AutoFlowColors.Panel)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        WrapRow {
            AfText(creditSummary(state.creditsToday, state.creditsMonth, LocalUiLanguage.current), size = 13.sp, bold = true)
            if (state.creditLog.isNotEmpty()) {
                AfButton(if (open) tr(UiText.CLOSE_LOG) else tr(UiText.CREDIT_LOG_COUNT, "size" to (state.creditLog.size)), { open = !open }, kind = ButtonKind.Secondary)
            }
        }
        if (open) {
            state.creditLog.forEach { e ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AfText("${e.date} · ${e.shot?.let { tr(UiText.SHOT_NUMBER, "n" to it) } ?: "—"} · ${e.credits}", size = 12.sp)
                    AfButton("✕", { model.removeCredit(e.index) }, kind = ButtonKind.Danger)
                }
            }
        }
    }
}

/** Batch handoff sheet (DESIGN.md): ticked pending shots → one offline HTML page with prompts, refs, Copy buttons. */
@Composable
internal fun BatchPanel(state: FlowHandoffUiState, model: FlowHandoffModel) {
    val pending = state.rows.count { it.batchable }
    Column(
        Modifier.fillMaxWidth()
            .clip(AutoFlowShapes.Card)
            .border(AutoFlowShapes.Border, AutoFlowColors.Line, AutoFlowShapes.Card)
            .background(AutoFlowColors.Panel)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        AfText(batchSummary(state.batchCount, pending, LocalUiLanguage.current), size = 13.sp, bold = true)
        WrapRow {
            AfButton(tr(UiText.EXPORT_BATCH), { model.exportBatch() }, kind = ButtonKind.Primary, enabled = state.batchCount > 0)
            if (state.lastBatch != null) {
                AfButton(tr(UiText.OPEN_BATCH), { model.openBatch() }, kind = ButtonKind.Flow)
                AfButton(tr(UiText.SHARE_BATCH), { model.shareBatch() }, kind = ButtonKind.Secondary)
            }
        }
    }
}

internal fun batchSummary(ticked: Int, pending: Int, language: UiLanguage = UiLanguage.ENGLISH): String =
    if (pending == 0) UiText.BATCH_EMPTY.text(language)
    else UiText.BATCH_COUNT.text(language, "pending" to pending, "ticked" to ticked)

internal const val EXPORT_BATCH_BUTTON = "Batch စာရွက် ထုတ်မယ် (HTML)"
internal const val OPEN_BATCH_BUTTON = "စာရွက် ဖွင့်မယ်"
internal const val SHARE_BATCH_BUTTON = "စာရွက် မျှဝေမယ်"
internal const val IN_BATCH_CHIP = "Batch စာရွက်ထဲ"

internal fun creditSummary(today: Int, month: Int, language: UiLanguage = UiLanguage.ENGLISH): String = UiText.FLOW_CREDIT_SUMMARY.text(language, "today" to today, "month" to month)

internal const val LOG_CREDITS_BUTTON = "Credits မှတ်မယ်…"
internal const val SKIP_CREDITS_BUTTON = "ကျော်မယ်"
internal const val CREDITS_QUESTION = "ဒီဗွီဒီယိုအတွက် Flow မှာ credits ဘယ်လောက် သုံးခဲ့လဲ?"

/** Badges for a shot row: its handoff state, plus "✓ Accepted" once — never twice. */
internal fun handoffBadges(state: HandoffState, accepted: Boolean): List<HandoffState> = buildList {
    if (state != HandoffState.NONE) add(state)
    if (accepted && state != HandoffState.ACCEPTED) add(HandoffState.ACCEPTED)
}

@Composable
private fun StatePill(state: HandoffState) {
    val (label, color) = when (state) {
        HandoffState.NONE -> return
        HandoffState.SENT_TO_FLOW -> "→ ${tr(UiText.NEEDS_FLOW)}" to AutoFlowColors.Purple
        HandoffState.IMPORTED -> tr(UiText.IMPORTED) to AutoFlowColors.Cyan
        HandoffState.ACCEPTED -> "✓ ${tr(UiText.ACCEPTED)}" to AutoFlowColors.Green
    }
    Box(
        Modifier
            .clip(AutoFlowShapes.Card)
            .background(color.copy(alpha = 0.18f))
            .border(AutoFlowShapes.Border, color.copy(alpha = 0.5f), AutoFlowShapes.Card)
            .padding(horizontal = 7.dp, vertical = 3.dp),
    ) {
        AfText(label, color = color, size = 11.sp)
    }
}
