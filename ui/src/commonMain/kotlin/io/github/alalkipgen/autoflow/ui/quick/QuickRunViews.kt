package io.github.alalkipgen.autoflow.ui.quick

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.alalkipgen.autoflow.core.model.DubOriginal
import io.github.alalkipgen.autoflow.core.model.QuickRun
import io.github.alalkipgen.autoflow.core.model.QuickRuns
import io.github.alalkipgen.autoflow.core.model.QuickStage
import io.github.alalkipgen.autoflow.core.model.QuickTool
import io.github.alalkipgen.autoflow.core.model.SourceVideo
import io.github.alalkipgen.autoflow.core.subtitles.MediaTranscribeRequest
import io.github.alalkipgen.autoflow.ui.components.*
import io.github.alalkipgen.autoflow.ui.i18n.*
import io.github.alalkipgen.autoflow.ui.icons.AfIcon
import io.github.alalkipgen.autoflow.ui.icons.AfIcons
import io.github.alalkipgen.autoflow.ui.jobs.SourceCost
import io.github.alalkipgen.autoflow.ui.projects.OpenProject
import io.github.alalkipgen.autoflow.ui.recap.RecapModel
import io.github.alalkipgen.autoflow.ui.subtitles.SpeechEngineChoice
import io.github.alalkipgen.autoflow.ui.subtitles.VideoTranscriber
import io.github.alalkipgen.autoflow.ui.theme.*
import io.github.alalkipgen.autoflow.ui.voice.EdgeVoiceChips
import io.github.alalkipgen.autoflow.ui.voice.EdgeVoices
import io.github.alalkipgen.autoflow.ui.voice.voiceLabel

/** "Quick Subtitles" / "Quick Dub". */
internal fun quickTitle(tool: QuickTool): UiText = if (tool == QuickTool.DUB) UiText.QUICK_DUB else UiText.QUICK_SUBTITLES

/**
 * The one Quick card, in place of the Source card while [run] waits on it: the video, then each step with
 * what it costs before anything is sent — 1 speech → text (the spoken language, how it is heard: on this device free
 * first, else Gemini's ≈ range), 2 Translate to Burmese (Gemini), Quick Dub's voice (Edge free first, Gemini) and
 * original sound, then the one approval and what follows it. Step by step ends the Quick run; Start is the one confirm.
 */
@Composable
fun QuickConfirmCard(model: QuickRunModel, open: OpenProject, run: QuickRun, video: SourceVideo, modifier: Modifier = Modifier) {
    val t = model.transcribe
    val lang = model.language(run)
    val onDevice = model.engine(run) == MediaTranscribeRequest.ON_DEVICE
    val blocker = model.blocker(open, run)
    val estimate = remember(t, video) { t?.estimate(video) }
    GlassCard(modifier.fillMaxWidth().testTag("quick-card"), tint = AutoFlowColors.Purple, tintAlpha = .14f, gap = 12.dp) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            FilledTile(AfIcons.Fill.Spark, AutoFlowColors.PrimaryFill, size = 36.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                AfText(My.breakSyllables(tr(quickTitle(run.tool))), Modifier.testTag("quick-card-title"), type = AfType.RowTitle, weight = FontWeight.Bold)
                AfText(RecapModel.clock(video.durationMs), muted = true, size = 12.sp)
            }
        }
        AfText(My.breakSyllables(tr(UiText.QUICK_CONFIRM_LEAD)), muted = true, size = 13.sp)
        // 1 · speech → text: the language, how, and its cost (free first).
        Step(1, AfIcons.Regular.Wave, tr(UiText.QUICK_STEP_TRANSCRIBE))
        if (t != null) {
            if (t.languages.size > 1) WrapRow {
                t.languages.forEach { l ->
                    val label = if (l == VideoTranscriber.AUTO) My.breakSyllables(tr(UiText.SUB_TRANSCRIBE_AUTO)) else l.uppercase()
                    GlassFilterChip(label, lang == l, { model.setLanguage(l) }, Modifier.testTag("quick-lang-$l"))
                }
            }
            val picked = model.model(run)
            androidx.compose.runtime.LaunchedEffect(t, lang, picked) { t.speech?.use(lang, picked.ifEmpty { null }) }
            if (t.onDeviceIfNamed(lang)) AfText(My.breakSyllables(tr(UiText.SUB_TRANSCRIBE_AUTO_ON_DEVICE)), Modifier.testTag("quick-auto-hint"),
                muted = true, type = AfType.Caption)
            if (t.onDeviceOffers(lang)) SpeechEngineChoice(onDevice, picked, t.aiAvailable, "quick-engine",
                lang, t.onDeviceOptions(lang), t.speech) { e, m -> model.setEngine(e, m) }
            if (onDevice) {
                SourceCost(null, "quick-cost-transcribe")
                t.speech?.let { io.github.alalkipgen.autoflow.ui.ondevice.OnDeviceModelsCard(it, tr(UiText.OD_SPEECH_TITLE), tag = "quick-models") }
            } else estimate?.let { SourceCost(it, "quick-cost-transcribe") }
        }
        // 2 · Translate to Burmese (the text service; its requests are counted on the job card).
        Step(2, AfIcons.Regular.Translate, tr(UiText.QUICK_STEP_TRANSLATE, "ai" to LocalAiNames.current.text))
        var n = 3
        if (run.tool == QuickTool.DUB) model.voice?.let { v ->
            val d = open.project.dubbing
            val lock = d?.lock ?: model.quickLock()
            val edge = EdgeVoices.offered(v.edgeVoices())
            Step(n++, AfIcons.Regular.Dub, lock?.let { "${tr(UiText.QUICK_STEP_VOICE)}: ${voiceLabel(it, edge, LocalUiLanguage.current)}" } ?: tr(UiText.QUICK_STEP_VOICE),
                Modifier.testTag("quick-voice"))
            edge?.let { EdgeVoiceChips(it, lock, true, "quick", glass = true) { l -> v.setLock(l) } }
            io.github.alalkipgen.autoflow.ui.voice.OnDeviceVoiceChips(lock, true, "quick") { l -> v.setLock(l) }
            v.defaultLock()?.let { g ->
                GlassFilterChip(My.breakSyllables("${g.voice} · Gemini"), !io.github.alalkipgen.autoflow.ui.voice.freeVoice(lock) && lock?.voice == g.voice,
                    { v.setLock(g) }, Modifier.testTag("quick-voice-gemini"))
            }
            val mode = d?.original?.mode ?: DubOriginal.LOWER
            val original = when (mode) {
                DubOriginal.REMOVE -> tr(UiText.V3_DUB_REMOVE)
                DubOriginal.MUTE -> tr(UiText.V3_DUB_MUTE)
                else -> tr(UiText.V3_DUB_LOWER, "percent" to kotlin.math.round((d?.original?.volume ?: v.lowerVolume) * 100).toInt())
            }
            GlassFact(AfIcons.Regular.SpeakerLow, My.breakSyllables("${tr(UiText.DUB_ORIGINAL)}: $original"), Modifier.testTag("quick-original"),
                colour = AutoFlowColors.Muted, caption = true)
        }
        // The one approval, then what runs after it.
        if (run.tool == QuickTool.DUB) {
            Step(n++, AfIcons.Fill.CheckCircle, tr(UiText.QUICK_STEP_REVIEW_DUB))
            Step(n, AfIcons.Regular.Export, tr(UiText.QUICK_STEP_MAKE_DUB))
        } else Step(n, AfIcons.Fill.CheckCircle, tr(UiText.QUICK_STEP_REVIEW_SUB))
        blocker?.let { GlassCallout(AfIcons.Fill.Warn, My.breakSyllables(tr(it)), AutoFlowColors.Amber, textModifier = Modifier.testTag("quick-blocked")) }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            GlassButton(My.breakSyllables(tr(UiText.V3_STEP_BY_STEP)), { model.stepByStep() }, Modifier.testTag("quick-step-by-step"))
            GlassButton(My.breakSyllables(tr(UiText.START)), { model.start() }, Modifier.weight(1f).testTag("quick-run-start"), kind = ButtonKind.Primary,
                enabled = blocker == null && !(t != null && !onDevice && io.github.alalkipgen.autoflow.ui.jobs.overBudget(estimate)), icon = AfIcons.Fill.Spark)
        }
    }
}

/** A numbered step row of the Quick card. */
@Composable
private fun Step(n: Int, icon: androidx.compose.ui.graphics.vector.ImageVector, text: String, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.size(22.dp).clip(RoundedCornerShape(11.dp)).background(AutoFlowColors.Purple.copy(alpha = .35f)), contentAlignment = Alignment.Center) {
            AfText("$n", size = 12.sp, bold = true, color = Color.White)
        }
        AfIcon(icon, tint = AutoFlowColors.PrimaryText, size = 17.dp)
        AfText(My.breakSyllables(text), Modifier.weight(1f), type = AfType.Button, weight = FontWeight.Bold)
    }
}

/** What the run is doing at [stage] (the banner's line). */
internal fun stageText(tool: QuickTool, stage: QuickStage): UiText = when (stage) {
    QuickStage.CONFIRM -> quickTitle(tool)
    QuickStage.TRANSCRIBE -> UiText.QUICK_STAGE_TRANSCRIBE
    QuickStage.TRANSLATE -> UiText.QUICK_STAGE_TRANSLATE
    QuickStage.REVIEW -> if (tool == QuickTool.DUB) UiText.QUICK_STAGE_REVIEW_DUB else UiText.QUICK_STAGE_REVIEW_SUB
    QuickStage.SPEAK -> UiText.QUICK_STAGE_SPEAK
    QuickStage.EXPORT -> UiText.QUICK_STAGE_EXPORT
}

/**
 * The Quick run's banner above the project's step while it runs (`quick-banner`): "Quick Dub · step 2 of 5", the step
 * dots, what it is doing; while it goes by itself, that it can be left; stopped, why and Continue; at Quick Subtitles'
 * approval, Looks good — Export ([onExport] opens Export); Step by step ends the run. After a Quick Dub ends well, a green
 * line says the video is ready ([QuickRunUi.finished]).
 */
@Composable
fun QuickRunBanner(model: QuickRunModel, open: OpenProject?, modifier: Modifier = Modifier, onExport: (() -> Unit)? = null) {
    val all by model.state.collectAsState()
    val s = all.takeIf { it.dir == open?.dir } ?: QuickRunUi()
    val run = model.runOf(open)
    // A run cut off mid-step (the app was killed) goes on from that step as its project opens; see QuickRunModel.attach.
    LaunchedEffect(open?.dir, run?.stage) { if (run != null) model.attach() }
    if (run == null || run.stage == QuickStage.CONFIRM) {
        if (s.finished == QuickTool.DUB) GlassCallout(AfIcons.Fill.CheckCircle, My.breakSyllables(tr(UiText.QUICK_DONE_DUB)), AutoFlowColors.Green,
            modifier, textModifier = Modifier.testTag("quick-done"))
        return
    }
    val (k, total) = QuickRuns.place(run.tool, run.stage)
    val automatic = QuickRuns.automatic(run.stage)
    GlassCard(modifier.fillMaxWidth().testTag("quick-banner"), tint = AutoFlowColors.Purple, tintAlpha = .12f, gap = 8.dp) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AfIcon(AfIcons.Fill.Spark, tint = AutoFlowColors.PrimaryText, size = 18.dp)
            AfText(My.breakSyllables(tr(UiText.QUICK_STEP_OF, "tool" to tr(quickTitle(run.tool)), "k" to k, "n" to total)), Modifier.weight(1f).testTag("quick-banner-step"),
                size = 13.sp, bold = true)
            Dots(k - 1, total)
        }
        AfText(My.breakSyllables(tr(stageText(run.tool, run.stage))), Modifier.testTag("quick-banner-stage"), type = AfType.Button, weight = FontWeight.Bold)
        when {
            automatic && s.running -> AfText(My.breakSyllables(tr(UiText.QUICK_RUNS_ALONE)), Modifier.testTag("quick-banner-alone"), muted = true, size = 12.sp)
            automatic -> {
                AfText(My.breakSyllables((s.notice?.text(LocalUiLanguage.current)?.let { "$it " } ?: "") + tr(UiText.QUICK_STOPPED)),
                    Modifier.testTag("quick-banner-stopped"), color = AutoFlowColors.WarningText, size = 12.sp)
            }
            else -> Unit
        }
        WrapRow {
            if (automatic && !s.running) GlassButton(My.breakSyllables(tr(UiText.QUICK_CONTINUE)), { model.proceed() }, Modifier.testTag("quick-continue"),
                kind = ButtonKind.Primary, small = true, icon = AfIcons.Fill.Play)
            if (run.stage == QuickStage.REVIEW && run.tool == QuickTool.SUBTITLES && onExport != null)
                GlassButton(My.breakSyllables(tr(UiText.QUICK_LOOKS_GOOD)), { if (model.approveLines()) onExport() }, Modifier.testTag("quick-review-export"),
                    kind = ButtonKind.Primary, small = true, trailingIcon = AfIcons.Regular.ArrowRight)
            GlassButton(My.breakSyllables(tr(UiText.V3_STEP_BY_STEP)), { model.stepByStep() }, Modifier.testTag("quick-banner-step-by-step"),
                kind = ButtonKind.Text, small = true)
        }
    }
}

/** The run's step dots (Quick Recap's look): the current one a wide gradient pill, the done ones purple, the next ones grey. */
@Composable
private fun Dots(current: Int, total: Int) {
    Row(Modifier.clearAndSetSemantics { contentDescription = "${current + 1} / $total" }, verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        repeat(total) { k ->
            Box(Modifier.size(if (k == current) 16.dp else 7.dp, 7.dp).clip(RoundedCornerShape(4.dp)).background(when {
                k == current -> AutoFlowColors.Cyan
                k < current -> AutoFlowColors.PrimaryText
                else -> Color.White.copy(alpha = .22f)
            }))
        }
    }
}
