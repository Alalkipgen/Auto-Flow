package io.github.alalkipgen.autoflow.ui.recap

import io.github.alalkipgen.autoflow.ui.components.AfIconButton
import io.github.alalkipgen.autoflow.ui.icons.AfIcons
import io.github.alalkipgen.autoflow.ui.i18n.*
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.i18n.tr
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.alalkipgen.autoflow.core.recap.AiJobState
import io.github.alalkipgen.autoflow.core.recap.Recap
import io.github.alalkipgen.autoflow.core.recap.RecapV2
import io.github.alalkipgen.autoflow.core.recap.RecapRegister
import io.github.alalkipgen.autoflow.core.recap.RecapRulesV2
import io.github.alalkipgen.autoflow.core.recap.RecapSegment
import io.github.alalkipgen.autoflow.core.recap.RecapStyle
import io.github.alalkipgen.autoflow.core.recap.ScriptCategory
import io.github.alalkipgen.autoflow.core.recap.ScriptPreset
import io.github.alalkipgen.autoflow.core.recap.ScriptTelling
import io.github.alalkipgen.autoflow.core.recap.ScriptTone
import androidx.compose.ui.graphics.vector.ImageVector
import io.github.alalkipgen.autoflow.ui.components.AfButton
import io.github.alalkipgen.autoflow.ui.jobs.SourceCost
import io.github.alalkipgen.autoflow.ui.components.GlassButton
import io.github.alalkipgen.autoflow.ui.components.GlassFact
import io.github.alalkipgen.autoflow.ui.components.GlassCallout
import io.github.alalkipgen.autoflow.ui.components.GlassFilterChip
import io.github.alalkipgen.autoflow.ui.icons.AfIcon
import io.github.alalkipgen.autoflow.ui.components.AfCard
import io.github.alalkipgen.autoflow.ui.components.AfChip
import io.github.alalkipgen.autoflow.ui.components.AfText
import io.github.alalkipgen.autoflow.ui.components.AfTextField
import io.github.alalkipgen.autoflow.ui.components.ButtonKind
import io.github.alalkipgen.autoflow.ui.components.WrapRow
import io.github.alalkipgen.autoflow.ui.recap.RecapModel.Companion.clock
import io.github.alalkipgen.autoflow.ui.storyboard.text
import io.github.alalkipgen.autoflow.ui.theme.AutoFlowColors
import io.github.alalkipgen.autoflow.ui.jobs.jobErrorText

const val WRITE_SCRIPT = "✨ Write script (Gemini)"
const val WRITE_MYSELF = "✎ Write it myself"
/** Write script with Manual AI — copy each request into any chatbot, paste the answer. */
private const val WRITE_MANUAL_AI = "Manual AI"
const val APPROVE_SCRIPT = "✓ Approve script"

/**
 * Card 3 · Script: summary, subtitles, style, Gemini or manual script, edit, approve.
 * [studioOptions] = Studio Story's Writing options in the glass look: glass filter chips, glass credit
 * field (prose font) + small Save credit (check), confirms as amber callouts with Write (sparkle) / Start (pencil) and Back (arrow-left),
 * blockers as Muted info rows, Write script (sparkle, primary) / Write it myself (pencil). Classic keeps its look.
 */
@Composable
internal fun ScriptCard(model: RecapModel, state: RecapUiState, recap: RecapV2, blockIndex: Int? = null,
    studioOptions: Boolean = false, pinnedRun: Boolean = false) {
    val glass = studioOptions
    @Composable fun Chip(text: String, selected: Boolean, onClick: () -> Unit) =
        if (glass) RecapChip(text, selected, onClick) else AfChip(text, selected, onClick = onClick)
    val content: @Composable ColumnScope.() -> Unit = content@{
        RecapRulesV2.canWriteManually(recap).blockers.firstOrNull()?.let {
            SourceHint(glass, it.text(LocalUiLanguage.current))
            return@content
        }
        var style by remember(state.projectDir, state.story?.style) { mutableStateOf(state.story?.style ?: RecapModel.startStyle(recap)) }
        var register by remember(state.projectDir, state.story?.register) { mutableStateOf(state.story?.register ?: recap.register) }
        LaunchedEffect(state.projectDir, state.story?.style, state.story?.register) {
            if (studioOptions) { model.setStyle(style); model.setRegister(register) }
        }
        if (!studioOptions) {
            SourceSummary(model, state)
            SourceSubtitles(model, state, recap)
            TranscribeSection(model, state, recap, pinnedRun = pinnedRun)
        }
        AfText(tr(UiText.STYLE), muted = true, size = 12.sp)
        WrapRow {
            Chip(tr(UiText.STYLE_PLAIN), (if (studioOptions) style else recap.style) == RecapStyle.PLAIN) { style = RecapStyle.PLAIN; model.setStyle(style) }
            Chip(tr(UiText.STYLE_COMMENTARY), (if (studioOptions) style else recap.style) == RecapStyle.COMMENTARY) { style = RecapStyle.COMMENTARY; model.setStyle(style) }
        }
        AfText(tr(UiText.BURMESE_REGISTER), muted = true, size = 12.sp)
        WrapRow {
            Chip(tr(UiText.REGISTER_SPOKEN), (if (studioOptions) register else recap.register) == RecapRegister.SPOKEN) { register = RecapRegister.SPOKEN; model.setRegister(register) }
            Chip(tr(UiText.REGISTER_WRITTEN), (if (studioOptions) register else recap.register) == RecapRegister.WRITTEN) { register = RecapRegister.WRITTEN; model.setRegister(register) }
        }
        // Hook style: opening tone for segment 1
        AfText(tr(UiText.OPENING_HOOK), muted = true, size = 12.sp)
        WrapRow {
            io.github.alalkipgen.autoflow.core.recap.RecapHookStyle.entries.forEach { hook ->
                val label = when (hook) {
                    io.github.alalkipgen.autoflow.core.recap.RecapHookStyle.DEFAULT -> tr(UiText.HOOK_DEFAULT)
                    io.github.alalkipgen.autoflow.core.recap.RecapHookStyle.QUESTION -> tr(UiText.HOOK_QUESTION)
                    io.github.alalkipgen.autoflow.core.recap.RecapHookStyle.QUOTE -> tr(UiText.HOOK_QUOTE)
                    io.github.alalkipgen.autoflow.core.recap.RecapHookStyle.ACTION -> tr(UiText.HOOK_ACTION)
                }
                Chip(label, recap.hookStyle == hook) { model.setHookStyle(hook) }
            }
        }
        // Script presets: Content · Tone · Telling; "AI decides" = no instruction.
        val preset = recap.preset ?: ScriptPreset()
        AfText(tr(UiText.SCRIPT_CONTENT), muted = true, size = 12.sp)
        WrapRow(Modifier.testTag("preset-category")) {
            Chip(tr(UiText.HOOK_DEFAULT), preset.category == null) { model.setPreset(preset.copy(category = null)) }
            ScriptCategory.entries.forEach { c -> Chip(tr(c.label()), preset.category == c) { model.setPreset(preset.copy(category = c)) } }
        }
        AfText(tr(UiText.SCRIPT_TONE), muted = true, size = 12.sp)
        WrapRow(Modifier.testTag("preset-tone")) {
            Chip(tr(UiText.HOOK_DEFAULT), preset.tone == null) { model.setPreset(preset.copy(tone = null)) }
            ScriptTone.entries.forEach { t -> Chip(tr(t.label()), preset.tone == t) { model.setPreset(preset.copy(tone = t)) } }
        }
        AfText(tr(UiText.SCRIPT_TELLING), muted = true, size = 12.sp)
        WrapRow(Modifier.testTag("preset-telling")) {
            Chip(tr(UiText.HOOK_DEFAULT), preset.telling == null) { model.setPreset(preset.copy(telling = null)) }
            ScriptTelling.entries.forEach { t -> Chip(tr(t.label()), preset.telling == t) { model.setPreset(preset.copy(telling = t)) } }
        }
        // The Characters card — the story memory every script part reads.
        io.github.alalkipgen.autoflow.ui.memory.LocalStoryMemory.current?.let {
            io.github.alalkipgen.autoflow.ui.memory.StoryMemoryCard(it, enabled = !state.busy)
        }
        // Credit line
        AfText(tr(UiText.SOURCE_CREDIT_LINE), muted = true, size = 12.sp)
        var creditDraft by remember(state.projectDir, recap.creditLine) { mutableStateOf(recap.creditLine) }
        io.github.alalkipgen.autoflow.ui.components.AfTextField(
            creditDraft, { creditDraft = it }, tr(UiText.CREDIT_EXAMPLE),
            Modifier.fillMaxWidth(), mono = !glass, enabled = !state.busy, glass = glass,
        )
        if (creditDraft != recap.creditLine) {
            SourceButton(glass, tr(UiText.SAVE_CREDIT), { model.setCreditLine(creditDraft) }, icon = if (glass) AfIcons.Regular.Check else null,
                small = glass)
        }
        val script = state.script
        var confirming by remember(state.projectDir) { mutableStateOf<String?>(null) }
        // ≈ tokens of ✨ Write script, read again when what it would send changes.
        val rates = io.github.alalkipgen.autoflow.ui.jobs.LocalCostRates.current
        val cost = remember(state.projectDir, recap, state.summary, state.transcribe.lines, rates) { model.scriptCost(rates) }
        val running = state.job == RecapModel.WRITING
        if (running) {
            if (!pinnedRun) AfButton(tr(UiText.CANCEL), { model.cancelScript() }, kind = ButtonKind.Danger)
        } else if (confirming != null) {
            val gemini = confirming == WRITE_SCRIPT || confirming == WRITE_MANUAL_AI
            val manual = confirming == WRITE_MANUAL_AI
            // In Watch Mode the script is written over the approved beats, not one segment per picked scene.
            val text = if (gemini) (if (recap.watch != null) tr(UiText.WATCH_SCRIPT_CONFIRM, "ai" to LocalAiNames.current.text) else tr(UiText.SCRIPT_GENERATE_CONFIRM, "size" to (recap.picked.size), "ai" to LocalAiNames.current.text)) +
                (if (script != null) tr(UiText.SCRIPT_REPLACE_HINT) else "")
                else tr(UiText.SCRIPT_MANUAL_CONFIRM)
            if (glass) GlassCallout(AfIcons.Fill.Warn, text, AutoFlowColors.Amber) else AfText(text, color = AutoFlowColors.Amber)
            if (manual) AfText(My.breakSyllables(tr(UiText.MANUAL_RUN_HINT)), Modifier.testTag("script-manual-hint"), muted = true, size = 12.sp)
            else if (gemini) {
                cost?.let { io.github.alalkipgen.autoflow.ui.jobs.RunCost(it, "script-cost") }
                io.github.alalkipgen.autoflow.ui.jobs.LastRunFact(model.runnerJobs.collectAsState().value,
                    io.github.alalkipgen.autoflow.core.recap.AiJobKind.SCRIPT, "script-last")
            }
            WrapRow {
                SourceButton(glass, if (manual) tr(UiText.MANUAL_RUN_BUTTON) else if (gemini) tr(UiText.WRITE) else tr(UiText.START), {
                    confirming = null
                    if (gemini) model.writeScript(manual) else model.writeManually()
                }, Modifier.testTag("script-confirm-start"), kind = ButtonKind.Primary,
                    enabled = !(gemini && !manual && io.github.alalkipgen.autoflow.ui.jobs.overBudget(cost)),
                    icon = if (!glass) null else if (manual) AfIcons.Regular.Copy else if (gemini) AfIcons.Regular.Spark else AfIcons.Regular.Edit)
                SourceButton(glass, tr(UiText.BACK), { confirming = null }, icon = AfIcons.Regular.Back)
            }
        } else {
            val gate = RecapRulesV2.canGenerateScript(recap, state.summary, if (recap.subtitles != null || state.transcribe.lines > 0) "srt" else "")
            if (!gate.allowed) {
                if (glass) SourceHint(true, gate.blockers.first().text(LocalUiLanguage.current))
                else AfText(gate.blockers.first().text(LocalUiLanguage.current), muted = true, size = 12.sp)
            }
            WrapRow {
                SourceButton(glass, tr(UiText.WRITE_SCRIPT, "ai" to LocalAiNames.current.text), { if (script == null && !studioOptions) model.writeScript() else confirming = WRITE_SCRIPT },
                    kind = ButtonKind.Primary, icon = AfIcons.Regular.Spark, enabled = gate.allowed && !state.busy &&
                        !(script == null && !studioOptions && io.github.alalkipgen.autoflow.ui.jobs.overBudget(cost)))
                if (io.github.alalkipgen.autoflow.ui.manual.manualRunOffered())
                    SourceButton(glass, tr(UiText.MANUAL_RUN_BUTTON), { if (script == null && !studioOptions) model.writeScript(manual = true) else confirming = WRITE_MANUAL_AI },
                        Modifier.testTag("script-manual"), enabled = gate.allowed && !state.busy, icon = AfIcons.Regular.Copy)
                SourceButton(glass, tr(UiText.WRITE_MYSELF), { if (script == null) model.writeManually() else confirming = WRITE_MYSELF }, enabled = !state.busy,
                    icon = AfIcons.Regular.Edit)
            }
            // The first script starts without a confirm here, so its ≈ tokens stand under the button.
            if (script == null && !studioOptions && gate.allowed) cost?.let { io.github.alalkipgen.autoflow.ui.jobs.RunCost(it, "script-cost") }
        }
        if (script == null || studioOptions) return@content
        // v2 rules on the story: outdated only when a clip lies outside the movie.
        val story = state.story
        val current = story != null && RecapRulesV2.isCurrent(recap, story)
        if (!current) AfText(RecapRulesV2.canApproveScript(recap, story).blockers.first().text(LocalUiLanguage.current), color = AutoFlowColors.Amber, bold = true)
        script.segments.forEachIndexed { i, seg -> if (blockIndex == null || i == blockIndex) SegmentRow(model, state, i, seg, enabled = current && !state.busy) }
        if (recap.scriptApproved && current) {
            AfText(tr(UiText.SCRIPT_APPROVED_NEXT), color = AutoFlowColors.Green, bold = true)
        } else if (current) {
            val gate = RecapRulesV2.canApproveScript(recap, story)
            if (!gate.allowed) AfText(gate.blockers.first().text(LocalUiLanguage.current), muted = true, size = 12.sp)
            AfButton(tr(UiText.APPROVE_SCRIPT), { model.approveScript() }, kind = ButtonKind.Primary, enabled = gate.allowed && !state.busy,
                icon = AfIcons.Regular.Check)
        }
    }
    if (studioOptions) io.github.alalkipgen.autoflow.ui.components.SectionCard(My.breakSyllables(tr(UiText.V3_STORY_OPTIONS)),
        initiallyExpanded = state.story == null, tile = RecapTiles.WritingOptions, content = content)
    else AfCard(tr(UiText.RECAP_SCRIPT_CARD), content = content)
}

/** Shared bindings: Studio puts source context on Source; Classic retains its original controls. */
@Composable
internal fun SourceSummary(model: RecapModel, state: RecapUiState) {
    AfText(tr(UiText.STORY_SUMMARY_HINT), muted = true)
    AfTextField(state.summary, { model.setSummary(it) }, tr(UiText.SUMMARY), Modifier.fillMaxWidth().testTag("source-summary"), lines = 5, mono = false, enabled = !state.busy)
    // Plot from Wikipedia: searched and picked by the owner, never by itself.
    WikiPlotPanel(model, state)
}

/**
 * Subtitles present = file-text · subtitles.srt · check (icons instead of "📄 … ✓"); [glass] = the Studio
 * Source card's small glass buttons with icons, the movie's tracks as glass filter chips and the hints as Muted info rows
 *
 */
@Composable
internal fun SourceSubtitles(model: RecapModel, state: RecapUiState, recap: RecapV2, glass: Boolean = false) {
    if (recap.subtitles != null) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AfIcon(AfIcons.Fill.FileText, tint = AutoFlowColors.Green, size = 18.dp)
            AfText(tr(UiText.SUBTITLES_PRESENT), Modifier.weight(1f, fill = false),
                size = 14.sp, bold = true, color = AutoFlowColors.SuccessText)
            AfIcon(AfIcons.Regular.Check, tint = AutoFlowColors.Green, size = 16.dp)
        }
    }
    WrapRow {
        if (recap.subtitles == null) {
            SourceButton(glass, tr(UiText.IMPORT_SUBTITLES), { model.importSubtitles() }, enabled = !state.busy, icon = AfIcons.Regular.Folder)
        } else {
            SourceButton(glass, tr(UiText.REPLACE), { model.importSubtitles() }, enabled = !state.busy,
                icon = if (glass) AfIcons.Regular.ArrowsClockwise else null, small = glass)
            SourceButton(glass, tr(UiText.REMOVE), { model.removeSubtitles() }, kind = ButtonKind.Danger, enabled = !state.busy,
                icon = if (glass) AfIcons.Regular.Close else null, small = glass)
        }
    }
    // An .srt or a track of the movie costs nothing; Transcribe (below) shows its ≈ range.
    if (recap.subtitles == null) SourceCost(null, "source-cost-subtitles")
    if (recap.movie != null && recap.subtitles == null) {
        val movieTracks = state.movieSubtitleTracks
        if (!state.movieSubtitleTracksRead) {
            SourceButton(glass, tr(UiText.V3_READ_TRACKS), { model.readMovieSubtitleTracks() }, Modifier.testTag("source-read-tracks"),
                enabled = !state.busy, icon = if (glass) AfIcons.Regular.Search else null)
        } else if (movieTracks.isNotEmpty()) {
            AfText(tr(UiText.EXTRACT_FROM_MOVIE), muted = true)
            WrapRow {
                movieTracks.forEach { track ->
                    val label = buildString {
                        append(tr(UiText.SUBTITLE_TRACK, "index" to track.index))
                        track.language?.let { append(" [$it]") }
                        track.title?.let { append(" — $it") }
                        append(if (track.isText) "" else tr(UiText.IMAGE_TRACK_SUFFIX))
                    }
                    val pick: () -> Unit = { if (track.isText) model.extractSubtitleTrack(track) else model.setSubtitleTrack(track.index) }
                    val selected = recap.sources.subtitleTrack == track.index
                    if (glass) GlassFilterChip(label, selected, pick, Modifier.testTag("source-track-${track.index}"), enabled = !state.busy)
                    else AfChip(label, selected, pick, Modifier.testTag("source-track-${track.index}"), enabled = !state.busy)
                }
            }
            if (movieTracks.any { !it.isText }) SourceHint(glass, tr(UiText.IMAGE_TRACK_HINT))
        } else SourceHint(glass, tr(UiText.NO_EMBEDDED_SUBS))
    }
}

/**
 * "Transcribe picked scenes": offered for picked scenes without `.srt` lines; a confirm card (scenes,
 * requests, today's usage) before anything is sent; progress with Cancel; Retry for a paused or failed job (only the
 * requests left are sent). [glass] (Studio): the confirm / paused / failed text as amber callouts
 * (warning; pause when paused), Start / Resume / Retry primary with play / arrow-clockwise, Back arrow-left, Cancel job
 * danger x, and the job as the glass job card.
 */
@Composable
internal fun TranscribeSection(model: RecapModel, state: RecapUiState, recap: RecapV2, pinnedRun: Boolean = false, glass: Boolean = false) {
    val t = state.transcribe
    if (!t.available || recap.movie == null) return
    val active = t.job?.state in setOf(AiJobState.QUEUED, AiJobState.RUNNING)
    if (t.lines > 0 || t.transcribedScenes > 0) {
        val summary = (if (active) tr(UiText.TRANSCRIPT_PREVIOUS) + " · " else "") + transcriptSummary(t.lines, t.transcribedScenes, LocalUiLanguage.current)
        // The microphone icon line instead of "🎙 … ✓".
        GlassFact(AfIcons.Regular.Microphone, summary, colour = AutoFlowColors.SuccessText, iconColour = AutoFlowColors.Green,
            textModifier = Modifier.testTag("transcribe-summary"))
    }
    val running = state.runnerJobId == null && state.job?.startsWith("Transcribing") == true
    val confirm = t.confirm
    val job = t.job
    when {
        running -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AfText(state.jobNotice?.text(LocalUiLanguage.current) ?: state.job.orEmpty(), Modifier.weight(1f).testTag("transcribe-progress"), muted = true, size = 12.sp)
            SourceButton(glass, tr(UiText.CANCEL), { model.cancelTranscribe() }, Modifier.testTag("transcribe-cancel"), kind = ButtonKind.Danger,
                icon = if (glass) AfIcons.Regular.Close else null, small = glass)
        }
        confirm != null -> Column(verticalArrangement = Arrangement.spacedBy(if (glass) 10.dp else 6.dp)) {
            val text = transcribeConfirmText(confirm.scenes, confirm.requests, LocalUiLanguage.current, LocalAiNames.current.transcribe) + tr(UiText.TRANSCRIBE_AUDIO_DURATION, "audioMs" to (clock(confirm.audioMs))) +
                tr(UiText.TRANSCRIBE_PRIVACY) +
                tr(UiText.TRANSCRIBE_USED_TODAY, "toString" to (confirm.usedToday?.toString() ?: "…"))
            if (glass) GlassCallout(AfIcons.Fill.Warn, text, AutoFlowColors.Amber, textModifier = Modifier.testTag("transcribe-confirm"))
            else AfText(text, Modifier.testTag("transcribe-confirm"), color = AutoFlowColors.Amber)
            WrapRow {
                SourceButton(glass, tr(UiText.START), { model.transcribeScenes(confirmed = true) }, Modifier.testTag("transcribe-confirm-start"),
                    kind = ButtonKind.Primary, enabled = !io.github.alalkipgen.autoflow.ui.jobs.overBudget(t.estimate),
                    icon = if (glass) AfIcons.Fill.Play else null)
                SourceButton(glass, tr(UiText.BACK), { model.dismissTranscribe() }, Modifier.testTag("transcribe-confirm-back"), icon = AfIcons.Regular.Back)
            }
        }
        job != null && (job.state == AiJobState.FAILED || job.state == AiJobState.PAUSED) -> Column(verticalArrangement = Arrangement.spacedBy(if (glass) 10.dp else 6.dp)) {
            val paused = job.state == AiJobState.PAUSED
            val text = (jobErrorText(job.error, LocalUiLanguage.current) ?: tr(UiText.TRANSCRIBE_STOPPED)) +
                tr(UiText.TRANSCRIBE_REQUESTS_LEFT, "size" to (job.items.size))
            if (glass) GlassCallout(if (paused) AfIcons.Fill.Pause else AfIcons.Fill.Warn, text, AutoFlowColors.Amber,
                textModifier = Modifier.testTag("transcribe-failed"))
            else AfText(text, Modifier.testTag("transcribe-failed"), color = AutoFlowColors.Amber)
            WrapRow {
                SourceButton(glass, if (paused) tr(UiText.V3_RESUME_REMAINING, "n" to job.items.size) else tr(UiText.RETRY), { model.retryTranscribe() },
                    Modifier.testTag("transcribe-retry"), kind = ButtonKind.Primary, enabled = !state.busy,
                    icon = if (!glass) null else if (paused) AfIcons.Fill.Play else AfIcons.Regular.Redo)
                SourceButton(glass, tr(UiText.CANCEL_JOB), { model.cancelTranscribe() }, Modifier.testTag("transcribe-cancel"), kind = ButtonKind.Danger,
                    icon = if (glass) AfIcons.Regular.Close else null)
            }
        }
        job != null -> if (!pinnedRun) RecapTranscribeRun(model, job, glass = glass)
        t.todoScenes > 0 -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            AfText(tr(UiText.TRANSCRIBE_OFFER, "todoScenes" to (t.todoScenes)), muted = true, size = 12.sp)
            SourceButton(glass, tr(UiText.TRANSCRIBE_SCENES), { model.transcribeScenes() }, Modifier.testTag("transcribe-start"),
                enabled = !state.busy && !io.github.alalkipgen.autoflow.ui.jobs.overBudget(t.estimate), icon = AfIcons.Regular.Wave)
            t.estimate?.let { SourceCost(it, "transcribe-cost") }
        }
    }
}

@Composable
private fun SegmentRow(model: RecapModel, state: RecapUiState, index: Int, seg: RecapSegment, enabled: Boolean) {
    var editing by remember(seg) { mutableStateOf(false) }
    var editTiming by remember(seg) { mutableStateOf(false) }
    var draft by remember(seg) { mutableStateOf(seg.textMy) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AfText("#${index + 1} · ${clock(seg.startMs)}–${clock(seg.endMs)} · ${(seg.durationMs + 500) / 1000} s", Modifier.weight(1f), muted = true, size = 12.sp)
            if (!editing && !editTiming) {
                AfIconButton(AfIcons.Regular.Edit, tr(UiText.EDIT), { editing = true }, Modifier.testTag("segment-edit-$index"), enabled = enabled)
                AfIconButton(AfIcons.Regular.Clock, tr(UiText.EDIT_CAPTION_TIMING), { editTiming = true },
                    Modifier.testTag("segment-timing-$index"), enabled = enabled)
            }
        }
        TakeVoiceLabel(state.recap?.takeFor(state.story!!.blocks[index].id), state.recap?.voiceLock)
        if (editTiming) {
            // Caption timing: in the voice take, saved as captions.chunkEdits; the movie clip
            // shown above is not changed.
            val window = state.captionWindow(index)
            if (window != null) {
                TimingEditRow(window.first, window.second, state.hasCaptionTiming(index), { model.resetCaptionTiming(index) }) { s, e ->
                    model.saveSegmentTiming(index, s, e).also { if (it) editTiming = false }
                }
            }
            AfButton(tr(UiText.BACK), { editTiming = false }, icon = AfIcons.Regular.Back)
        } else if (editing) {
            AfTextField(draft, { draft = it }, tr(UiText.NARRATION_FOR_SCENE, "index1" to (index + 1)), Modifier.fillMaxWidth(), lines = 3, mono = false)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AfButton(tr(UiText.SAVE), { if (model.saveSegment(index, draft)) editing = false }, kind = ButtonKind.Primary)
                AfButton(tr(UiText.BACK), { editing = false; draft = seg.textMy }, icon = AfIcons.Regular.Back)
            }
        } else {
            AfText(seg.textMy.ifBlank { tr(UiText.EMPTY_SCRIPT_EDIT) }, muted = seg.textMy.isBlank())
        }
    }
}

/** Format ms as `hh:mm:ss` for display. */
private fun clock(ms: Long): String {
    val s = ms / 1000; return "${s / 3600}:${(s / 60 % 60).toString().padStart(2,'0')}:${(s % 60).toString().padStart(2,'0')}"
}

/** "Transcribe picked scenes" summary once lines are saved (Burmese). */
internal fun transcriptSummary(lines: Int, scenes: Int, language: UiLanguage = UiLanguage.ENGLISH): String = UiText.TRANSCRIPT_SUMMARY.text(language, "scenes" to (scenes), "lines" to (lines))

/** First sentence of the Transcribe confirm card: picked scenes without subtitles and the requests to [ai]. */
internal fun transcribeConfirmText(scenes: Int, requests: Int, language: UiLanguage = UiLanguage.ENGLISH, ai: String = AiNames().transcribe): String =
    UiText.TRANSCRIBE_CONFIRM.text(language, "scenes" to (scenes), "requests" to (requests), "ai" to ai)

/** A Source card's hint: a Muted info row (Studio) or the Muted text (Classic). */
@Composable
private fun SourceHint(glass: Boolean, text: String) {
    if (glass) GlassFact(AfIcons.Fill.Info, My.breakSyllables(text), colour = AutoFlowColors.Muted, caption = true)
    else AfText(text, muted = true)
}

/** A Source card's button: glass (Studio) or the app button (Classic). */
@Composable
private fun SourceButton(glass: Boolean, text: String, onClick: () -> Unit, modifier: Modifier = Modifier,
    kind: ButtonKind = ButtonKind.Secondary, enabled: Boolean = true, icon: ImageVector? = null, small: Boolean = false) {
    if (glass) GlassButton(text, onClick, modifier, kind = kind, enabled = enabled, icon = icon, small = small)
    else AfButton(text, onClick, modifier, kind = kind, enabled = enabled, icon = icon)
}

/** The chip label of each preset part (EN + MY in [UiText]). */
internal fun ScriptCategory.label(): UiText = when (this) {
    ScriptCategory.MOVIE_SERIES -> UiText.CATEGORY_MOVIE_SERIES
    ScriptCategory.ANIME -> UiText.CATEGORY_ANIME
    ScriptCategory.DOCUMENTARY -> UiText.CATEGORY_DOCUMENTARY
    ScriptCategory.SCIENCE_HISTORY -> UiText.CATEGORY_SCIENCE_HISTORY
    ScriptCategory.DIY_COOKING -> UiText.CATEGORY_DIY_COOKING
    ScriptCategory.MYSTERY -> UiText.CATEGORY_MYSTERY
}

internal fun ScriptTone.label(): UiText = when (this) {
    ScriptTone.CASUAL -> UiText.TONE_CASUAL
    ScriptTone.DOCUMENTARY -> UiText.TONE_DOCUMENTARY
    ScriptTone.DRAMATIC_HOOK -> UiText.TONE_DRAMATIC_HOOK
}

internal fun ScriptTelling.label(): UiText = when (this) {
    ScriptTelling.TO_THE_POINT -> UiText.TELLING_TO_THE_POINT
    ScriptTelling.MEDIUM -> UiText.TELLING_MEDIUM
    ScriptTelling.CONDENSED -> UiText.TELLING_CONDENSED
}
