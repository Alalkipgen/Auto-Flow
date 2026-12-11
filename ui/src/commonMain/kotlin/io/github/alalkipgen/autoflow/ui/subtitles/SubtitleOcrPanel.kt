package io.github.alalkipgen.autoflow.ui.subtitles

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import io.github.alalkipgen.autoflow.core.recap.AiJob
import io.github.alalkipgen.autoflow.core.recap.AiJobState
import io.github.alalkipgen.autoflow.ui.components.*
import io.github.alalkipgen.autoflow.ui.i18n.*
import io.github.alalkipgen.autoflow.ui.icons.AfIcons
import io.github.alalkipgen.autoflow.core.recap.AiJobKind
import io.github.alalkipgen.autoflow.ui.jobs.LastRunFact
import io.github.alalkipgen.autoflow.ui.jobs.SourceCost
import io.github.alalkipgen.autoflow.ui.jobs.ToolAiJobCard
import io.github.alalkipgen.autoflow.core.model.SourceVideo
import io.github.alalkipgen.autoflow.ui.jobs.emptyJobText
import io.github.alalkipgen.autoflow.ui.jobs.jobErrorText
import io.github.alalkipgen.autoflow.ui.theme.AfType
import io.github.alalkipgen.autoflow.ui.theme.AutoFlowColors

/** AppShell: null = no Read burned-in subtitles button, panel or job card (no reader in this build). */
val LocalSubtitleOcr = staticCompositionLocalOf<SubtitleOcrModel?> { null }

/** Read burned-in subtitles on the source card, under Transcribe: full width, secondary with a cyan outline (`eye`). */
@Composable
internal fun OcrButton(model: SubtitleOcrModel, dir: String, video: SourceVideo, idle: Boolean) {
    val s by model.state.collectAsState()
    val jobs by model.jobs.collectAsState()
    val free = model.jobOf(dir, jobs) == null && !(s.dir == dir && s.confirm != null)
    GlassButton(My.breakSyllables(tr(UiText.SUB_OCR)), { model.ask() }, Modifier.fillMaxWidth().testTag("subtitles-ocr"),
        enabled = idle && free, icon = AfIcons.Regular.Eye, accent = AutoFlowColors.Cyan)
    // Free first: Chinese subtitles free on this device, then Gemini's ≈ range.
    if (model.onDeviceOffered) GlassFact(AfIcons.Fill.CheckCircle, My.breakSyllables(tr(UiText.OD_OCR_FREE)), colour = AutoFlowColors.SuccessText,
        iconColour = AutoFlowColors.Green, caption = true, textModifier = Modifier.testTag("subtitles-ocr-free"))
    val estimate = remember(video) { model.estimate(video) }
    estimate?.let { SourceCost(it, "subtitles-cost-ocr") }
}

/** Above the source card and the editor, like [TranscribePanel]: the confirm dialog, the job card, or how it ended. */
@Composable
internal fun OcrPanel(model: SubtitleOcrModel, dir: String) {
    val all by model.state.collectAsState()
    val jobs by model.jobs.collectAsState()
    val s = all.takeIf { it.dir == dir } ?: SubtitleOcrUi()
    val job = model.jobOf(dir, jobs)
    val c = s.confirm
    when {
        c != null -> OcrDialog(model, c)
        job != null -> OcrJobCard(model, job)
        else -> s.notice?.let {
            GlassCallout(if (s.ok) AfIcons.Fill.CheckCircle else AfIcons.Fill.Warn, My.breakSyllables(it.text(LocalUiLanguage.current)),
                if (s.ok) AutoFlowColors.Green else AutoFlowColors.Amber, textModifier = Modifier.testTag("subtitles-ocr-notice"))
        }
    }
}

/**
 * The confirm as a glass dialog (like Transcribe's): Cyan `eye` tile + SUB_OCR, the facts 14 sp bold, today 12 sp muted,
 * the again warning, Back + Start. Dismissing it = Back (nothing is sent). That the film's own text can come in too is said
 * with the result (SUB_OCR_DONE), where the lines can be checked.
 */
@Composable
private fun OcrDialog(model: SubtitleOcrModel, c: SubtitleOcrConfirm) {
    GlassDialog({ model.dismiss() }, AfIcons.Fill.Eye, AutoFlowColors.Cyan, My.breakSyllables(tr(UiText.SUB_OCR)),
        Modifier.testTag("subtitles-ocr-confirm")) {
        val minutes = maxOf(1L, (c.videoMs + 30_000) / 60_000)
        if (c.onDevice) {
            AfText(My.breakSyllables(tr(UiText.SUB_OCR_ON_DEVICE, "minutes" to minutes)),
                Modifier.testTag("subtitles-ocr-facts"), type = AfType.Button, weight = FontWeight.Bold)
        } else {
            AfText(My.breakSyllables(tr(UiText.SUB_OCR_CONFIRM, "minutes" to minutes, "requests" to c.requests)),
                Modifier.testTag("subtitles-ocr-facts"), type = AfType.Button, weight = FontWeight.Bold)
            AfText(My.breakSyllables(tr(UiText.TRANSCRIBE_USED_TODAY, "toString" to (c.usedToday?.toString() ?: "…"))),
                Modifier.testTag("subtitles-ocr-today"), muted = true, size = 12.sp)
            LastRunFact(model.jobs.collectAsState().value, AiJobKind.OCR_SUBTITLES, "subtitles-ocr-last")
        }
        // The device first (Chinese subtitles, free), then Gemini.
        val device = model.onDevice
        if (model.onDeviceOffered && device != null) {
            EngineChoice(c.onDevice, model.aiAvailable, "subtitles-ocr-engine") { model.setEngine(it) }
            if (c.onDevice) {
                val below = model.onDeviceBelow
                if (below.isEmpty()) GlassFact(AfIcons.Regular.Info, My.breakSyllables(tr(UiText.SUB_OCR_CHINESE_ONLY)), colour = AutoFlowColors.Muted,
                    textModifier = Modifier.testTag("subtitles-ocr-chinese-only"))
                else GlassFact(AfIcons.Fill.Warn, My.breakSyllables(tr(UiText.SUB_OCR_BELOW, "langs" to below.joinToString(", ") { it.uppercase() })),
                    colour = AutoFlowColors.Muted, iconColour = AutoFlowColors.Amber, textModifier = Modifier.testTag("subtitles-ocr-below"))
                io.github.alalkipgen.autoflow.ui.ondevice.OnDeviceModelsCard(device, tr(UiText.OD_OCR_TITLE), tag = "subtitles-ocr-models")
            }
        }
        val status = device?.status?.collectAsState()?.value
        val ready = if (c.onDevice) status == io.github.alalkipgen.autoflow.ui.ondevice.ModelSetStatus.Ready else model.aiAvailable
        if (!c.onDevice && !model.aiAvailable) GlassCallout(AfIcons.Fill.Warn, My.breakSyllables(tr(UiText.V3_SUB_NO_GEMINI)), AutoFlowColors.Amber,
            textModifier = Modifier.testTag("subtitles-ocr-no-gemini"))
        if (c.again) GlassCallout(AfIcons.Fill.Warn, My.breakSyllables(tr(UiText.SUB_TRANSCRIBE_AGAIN)), AutoFlowColors.Amber,
            textModifier = Modifier.testTag("subtitles-ocr-again"))
        // Past the run budget's cap: say so and do not start (as a dub).
        val cost = remember(c) { model.confirmCost }
        val over = io.github.alalkipgen.autoflow.ui.jobs.overBudget(cost)
        if (over) io.github.alalkipgen.autoflow.ui.jobs.RunBudgetOver(cost!!, "subtitles-ocr-over")
        GlassDialogButtons(GlassDialogAction(My.breakSyllables(tr(UiText.BACK)), { model.dismiss() }, icon = AfIcons.Regular.Back, tag = "subtitles-ocr-back"),
            GlassDialogAction(My.breakSyllables(tr(UiText.START)), { model.start() }, ButtonKind.Primary, AfIcons.Fill.Play, enabled = ready && !over,
                tag = "subtitles-ocr-start"))
    }
}

/** The job (the Transcribe job card's look): running = the sheet line; paused = amber; stopped = red with the reason. */
@Composable
private fun OcrJobCard(model: SubtitleOcrModel, job: AiJob) {
    val n = maxOf(job.initialItemCount ?: 0, job.items.size)
    val done = n - job.items.size
    val language = LocalUiLanguage.current
    var pausing by remember(job.id, job.state) { mutableStateOf(false) }
    ToolAiJobCard(job, Modifier.testTag("subtitles-ocr-job"), tile = CardTile(AfIcons.Fill.Eye, AutoFlowColors.Cyan)) {
        val error = jobErrorText(job.error, language)
        val text = if (n == 0) emptyJobText(job.state, error, language) else when (job.state) {
            AiJobState.PAUSED -> tr(UiText.SUB_OCR_PAUSED, "done" to done, "n" to n) + (error?.let { " $it" } ?: "")
            AiJobState.FAILED -> tr(UiText.SUB_OCR_STOPPED, "detail" to (error ?: tr(UiText.SUB_OCR_FAILED)), "done" to done, "n" to n)
            else -> tr(UiText.SUB_OCR_PROGRESS, "k" to minOf(done + 1, n), "n" to n)
        }
        when (job.state) {
            AiJobState.PAUSED -> GlassCallout(AfIcons.Fill.Pause, My.breakSyllables(text), AutoFlowColors.Amber,
                textModifier = Modifier.testTag("subtitles-ocr-progress"))
            AiJobState.FAILED -> GlassCallout(AfIcons.Fill.XCircle, My.breakSyllables(text), AutoFlowColors.Failed,
                textModifier = Modifier.testTag("subtitles-ocr-progress"))
            else -> AfText(My.breakSyllables(text), Modifier.testTag("subtitles-ocr-progress"))
        }
        WrapRow {
            if (job.state == AiJobState.PAUSED || job.state == AiJobState.FAILED) {
                GlassButton(My.breakSyllables(tr(UiText.V3_RESUME_REMAINING, "n" to job.items.size)), { model.resume(job) },
                    Modifier.testTag("subtitles-ocr-resume"), kind = ButtonKind.Primary, icon = AfIcons.Fill.Play)
            } else {
                GlassButton(My.breakSyllables(tr(UiText.SUB_PAUSE)), { pausing = true; model.pause(job) }, Modifier.testTag("subtitles-ocr-pause"),
                    enabled = !pausing, icon = AfIcons.Fill.Pause)
            }
            GlassButton(My.breakSyllables(tr(UiText.CANCEL_JOB)), { model.cancel(job) }, Modifier.testTag("subtitles-ocr-cancel"),
                kind = ButtonKind.Danger, icon = AfIcons.Regular.Close)
        }
    }
}
