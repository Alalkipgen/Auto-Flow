package io.github.alalkipgen.autoflow.ui.recap

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.alalkipgen.autoflow.ai.usage.CostEstimate
import io.github.alalkipgen.autoflow.core.recap.AiJob
import io.github.alalkipgen.autoflow.core.recap.AiJobState
import io.github.alalkipgen.autoflow.core.recap.BudgetVerdict
import io.github.alalkipgen.autoflow.core.watch.Beat
import io.github.alalkipgen.autoflow.core.watch.BeatEdits
import io.github.alalkipgen.autoflow.core.watch.BeatIssue
import io.github.alalkipgen.autoflow.core.watch.BeatLedger
import io.github.alalkipgen.autoflow.core.watch.BeatLedgers
import io.github.alalkipgen.autoflow.core.watch.BeatType
import io.github.alalkipgen.autoflow.core.workflow.Blocker
import io.github.alalkipgen.autoflow.core.workflow.WorkflowRules
import io.github.alalkipgen.autoflow.ui.components.*
import io.github.alalkipgen.autoflow.ui.i18n.*
import io.github.alalkipgen.autoflow.ui.icons.AfIcons
import io.github.alalkipgen.autoflow.ui.jobs.ToolAiJobCard
import io.github.alalkipgen.autoflow.ui.projects.OpenProject
import io.github.alalkipgen.autoflow.ui.quality.grouped
import io.github.alalkipgen.autoflow.ui.settings.BackupModel
import io.github.alalkipgen.autoflow.ui.storyboard.text
import io.github.alalkipgen.autoflow.ui.theme.AutoFlowColors
import io.github.alalkipgen.autoflow.ui.jobs.jobErrorText

/**
 * The Story step's Beats card (no flag): ✨ Watch the video (asks first: the windows, the
 * upload, the cost range at 0.5 and 1 fps), the running job with its progress, Resume and Cancel, then the beats — time,
 * type, importance −/+, what is seen and said, what blocks the approval in amber — with Edit, Merge with the next and
 * Delete, and Approve beats. Watch is opt-in: nothing runs until the user taps it and starts on the cost card; when the
 * device hears little speech in the film ([WatchBeatsModel.suggestion]) a line suggests it. Hidden while
 * [LocalWatchBeats] is null.
 */
@Composable
internal fun WatchBeatsCard(open: OpenProject?, idle: Boolean) {
    val model = LocalWatchBeats.current ?: return
    val dir = open?.dir ?: return
    val recap = open.project.recap ?: return
    val all by model.state.collectAsState()
    val shares by model.speechShares.collectAsState()
    val jobs by model.jobs.collectAsState()
    val job = model.jobOf(dir, jobs)
    val s = all.takeIf { it.dir == dir } ?: WatchBeatsUi()
    if (job != null) { WatchJobCard(model, job); return }
    val watch = recap.watch
    val ledger = remember(dir, watch?.ledger) { model.ledger(open) }
    val gate = remember(recap, ledger) { model.gate(open, ledger) }
    val approved = watch?.approved == true && WorkflowRules.canUseLedger(recap).allowed
    val duration = recap.movie?.durationMs ?: 0L
    var expanded by remember(dir, approved) { mutableStateOf(!approved) }
    var editing by remember(dir) { mutableStateOf<String?>(null) }
    val title = if (approved) "${tr(UiText.WATCH_BEATS)} · ${tr(UiText.APPROVED)}" else tr(UiText.WATCH_BEATS)
    GlassCollapsible(title, expanded, { expanded = !expanded }, Modifier.testTag("watch-beats-card")) {
        s.notice?.let {
            GlassCallout(if (s.ok) AfIcons.Fill.CheckCircle else AfIcons.Fill.Warn, My.breakSyllables(it.text(LocalUiLanguage.current)),
                if (s.ok) AutoFlowColors.Green else AutoFlowColors.Amber, textModifier = Modifier.testTag("watch-notice"))
        }
        if (watch?.ledger == null) {
            // No beats yet: Watch the video (asks first). A Quick Recap started in Watch Mode is here too, with
            // the gate already on; Don't use Watch Mode takes it back to the subtitle-and-scene script.
            AfText(My.breakSyllables(tr(UiText.WATCH_INTRO)), Modifier.testTag("watch-intro"), size = 14.sp)
            // Little speech heard on the device → suggest Watch (it still asks first).
            LaunchedEffect(dir, recap.movie, watch == null) { model.checkSpeech(open) }
            model.suggestion(open, shares)?.let { share ->
                val text = if (recap.movie?.hasAudio == false) tr(UiText.WATCH_SUGGEST_SILENT)
                    else tr(UiText.WATCH_SUGGEST, "p" to kotlin.math.round(share * 100).toInt())
                GlassCallout(AfIcons.Regular.Spark, My.breakSyllables(text), AutoFlowColors.Cyan, textModifier = Modifier.testTag("watch-suggest"))
            }
            if (watch != null) GlassCallout(AfIcons.Fill.Warn, My.breakSyllables(Blocker.NO_LEDGER.text(LocalUiLanguage.current)), AutoFlowColors.Amber,
                textModifier = Modifier.testTag("watch-blocker"))
            WrapRow {
                GlassButton(My.breakSyllables(tr(UiText.JOB_WATCH_LEDGER)), { model.ask() }, Modifier.testTag("watch-start"),
                    kind = if (watch != null) ButtonKind.Primary else ButtonKind.Secondary, enabled = idle && s.confirm == null, icon = AfIcons.Regular.Spark)
                if (watch != null) GlassButton(My.breakSyllables(tr(UiText.WATCH_LEAVE)), { model.askLeave() }, Modifier.testTag("watch-leave"),
                    enabled = idle, icon = AfIcons.Regular.Close)
            }
        } else {
            val problems = remember(ledger, duration) { ledger?.let { BeatLedgers.problems(it, duration) }.orEmpty() }
            gate.blockers.firstOrNull()?.takeIf { it == Blocker.NO_LEDGER || it == Blocker.LEDGER_OUTDATED }?.let {
                GlassCallout(AfIcons.Fill.Warn, My.breakSyllables(it.text(LocalUiLanguage.current)), AutoFlowColors.Amber,
                    textModifier = Modifier.testTag("watch-blocker"))
            }
            if (ledger != null) {
                AfText(My.breakSyllables(tr(UiText.WATCH_SUMMARY, "n" to ledger.beats.size, "m" to problems.size)),
                    Modifier.testTag("watch-summary"), size = 14.sp, bold = true)
                if (ledger.gaps.isNotEmpty()) GlassFact(AfIcons.Regular.Info, My.breakSyllables(tr(UiText.WATCH_GAPS, "n" to ledger.gaps.size)),
                    caption = true, colour = AutoFlowColors.Muted, textModifier = Modifier.testTag("watch-gaps"))
                ledger.beats.forEachIndexed { i, beat -> key(beat.id, beat.startMs) {
                    BeatRow(model, ledger, i, beat, BeatLedgers.issue(beat, duration), idle) { editing = beat.id }
                } }
            }
            WrapRow {
                if (!approved) GlassButton(My.breakSyllables(tr(UiText.WATCH_APPROVE)), { model.approve() }, Modifier.testTag("watch-approve"),
                    kind = ButtonKind.Primary, enabled = idle && gate.allowed, icon = AfIcons.Regular.Check)
                GlassButton(My.breakSyllables(tr(UiText.WATCH_AGAIN)), { model.ask() }, Modifier.testTag("watch-again"),
                    enabled = idle && s.confirm == null, icon = AfIcons.Regular.Spark)
                GlassButton(My.breakSyllables(tr(UiText.WATCH_LEAVE)), { model.askLeave() }, Modifier.testTag("watch-leave"),
                    enabled = idle, icon = AfIcons.Regular.Close)
            }
        }
    }
    s.confirm?.let { WatchDialog(model, it, s) }
    if (s.leaving) LeaveDialog(model)
    editing?.let { id -> ledger?.beats?.firstOrNull { it.id == id } }?.let { beat -> BeatDialog(model, beat, idle) { editing = null } }
}

/** One beat: its line (id, time, type, importance), what is seen and said, its problem in amber, and its actions. */
@Composable
private fun BeatRow(model: WatchBeatsModel, ledger: BeatLedger, index: Int, beat: Beat, issue: BeatIssue?, idle: Boolean, edit: () -> Unit) {
    Column(Modifier.fillMaxWidth().testTag("watch-beat-$index"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        AfText(My.breakSyllables("${beat.id} · ${beatClock(beat.startMs)}–${beatClock(beat.endMs)} · ${tr(typeText(beat.type))} · " +
            tr(UiText.WATCH_IMPORTANCE, "n" to beat.importance)), Modifier.testTag("watch-beat-head-$index"), size = 13.sp, bold = true)
        if (beat.visualMy.isNotBlank()) AfText(My.breakSyllables(beat.visualMy), Modifier.testTag("watch-beat-seen-$index"), size = 14.sp)
        if (beat.dialogue.isNotBlank()) AfText("“${beat.dialogue}”", Modifier.testTag("watch-beat-said-$index"), muted = true, size = 13.sp)
        issue?.let {
            GlassCallout(AfIcons.Fill.Warn, My.breakSyllables(tr(issueText(it))), AutoFlowColors.Amber, textModifier = Modifier.testTag("watch-beat-issue-$index"))
        }
        WrapRow(spacing = 4.dp) {
            GlassIconButton(AfIcons.Regular.Minus, tr(UiText.WATCH_LESS), { model.importance(beat.id, beat.importance - 1) },
                Modifier.testTag("watch-beat-less-$index"), enabled = idle && beat.importance > 1)
            GlassIconButton(AfIcons.Regular.Plus, tr(UiText.WATCH_MORE), { model.importance(beat.id, beat.importance + 1) },
                Modifier.testTag("watch-beat-more-$index"), enabled = idle && beat.importance < 5)
            GlassIconButton(AfIcons.Regular.Edit, tr(UiText.EDIT), edit, Modifier.testTag("watch-beat-edit-$index"), enabled = idle)
            GlassIconButton(AfIcons.Regular.ArrowsMerge, tr(UiText.WATCH_MERGE), { model.mergeWithNext(beat.id) },
                Modifier.testTag("watch-beat-merge-$index"), enabled = idle && BeatEdits.canMerge(ledger, beat.id))
            GlassIconButton(AfIcons.Regular.Trash, tr(UiText.DELETE), { model.delete(beat.id) }, Modifier.testTag("watch-beat-delete-$index"),
                enabled = idle, tone = AutoFlowColors.Failed)
        }
    }
}

/**
 * The running Watch the video job: part k of n, and Resume (paused / stopped) and Cancel. Stopped at its budget:
 * where and why in amber (nothing was sent), and Continue this run instead of Resume.
 */
@Composable
private fun WatchJobCard(model: WatchBeatsModel, job: AiJob) {
    ToolAiJobCard(job, Modifier.testTag("watch-job"), tile = CardTile(AfIcons.Regular.Film, AutoFlowColors.Cyan)) {
        val n = maxOf(job.initialItemCount ?: 0, job.items.size)
        val done = n - job.items.size
        val stop = remember(job.id, job.state, job.items, job.error) { if (job.state == AiJobState.PAUSED) model.budgetStop(job) else null }
        val reason = jobErrorText(job.error, LocalUiLanguage.current)
        val text = when {
            stop != null -> tr(UiText.WATCH_BUDGET_STOPPED, "k" to minOf(done + 1, n), "n" to n, "limit" to grouped(stop.limitTokens),
                "used" to grouped(stop.usedTokens), "next" to grouped(stop.nextTokens))
            job.state == AiJobState.PAUSED -> tr(UiText.DUB_SPEAKERS_PAUSED, "done" to done, "n" to n) + (reason?.let { " $it" } ?: "")
            job.state == AiJobState.FAILED -> tr(UiText.DUB_SPEAKERS_STOPPED, "detail" to (reason ?: ""), "done" to done, "n" to n)
            else -> tr(UiText.WATCH_PROGRESS, "k" to minOf(done + 1, n), "n" to n)
        }
        when {
            stop != null -> GlassCallout(AfIcons.Fill.Warn, My.breakSyllables(text), AutoFlowColors.Amber, textModifier = Modifier.testTag("watch-budget-stop"))
            job.state == AiJobState.FAILED -> GlassCallout(AfIcons.Fill.XCircle, My.breakSyllables(text), AutoFlowColors.Failed,
                textModifier = Modifier.testTag("watch-progress"))
            else -> AfText(My.breakSyllables(text), Modifier.testTag("watch-progress"), size = 15.sp)
        }
        WrapRow {
            if (stop != null) GlassButton(My.breakSyllables(tr(UiText.WATCH_CONTINUE)), { model.continueRun(job) }, Modifier.testTag("watch-continue"),
                kind = ButtonKind.Primary, icon = AfIcons.Fill.Play)
            else if (job.state == AiJobState.PAUSED || job.state == AiJobState.FAILED) GlassButton(My.breakSyllables(tr(UiText.V3_RESUME_REMAINING,
                "n" to job.items.size)), { model.resume(job) }, Modifier.testTag("watch-resume"), kind = ButtonKind.Primary, icon = AfIcons.Fill.Play)
            GlassButton(My.breakSyllables(tr(UiText.CANCEL)), { model.cancel(job) }, Modifier.testTag("watch-cancel"), kind = ButtonKind.Danger,
                icon = AfIcons.Regular.Close)
        }
    }
}

/**
 * The confirm card of ✨ Watch the video: the film in parts, the speed — 0.5 frames a second first (the
 * default) or 1, each with its measured token range and paid-tier ≈ $ for this film —, the upload's
 * size, the token range and requests, the time and Google's upload notice (what the test run found for the speeds
 * behind the ⓘ); above the confirm line or past the budget of Settings → AI an amber line says so and Start becomes Start anyway.
 */
@Composable
private fun WatchDialog(model: WatchBeatsModel, c: WatchLedgerRequest, s: WatchBeatsUi) {
    val e: CostEstimate? = s.estimate
    val asked = s.verdict != BudgetVerdict.SEND
    GlassDialog({ model.dismiss() }, AfIcons.Regular.Film, AutoFlowColors.Cyan, My.breakSyllables(tr(UiText.JOB_WATCH_LEDGER)),
        Modifier.testTag("watch-dialog"), footer = {
            GlassDialogButtons(GlassDialogAction(tr(UiText.CANCEL), { model.dismiss() }, tag = "watch-dialog-cancel"),
                GlassDialogAction(tr(if (asked) UiText.START_ANYWAY else UiText.START), { model.start() }, ButtonKind.Primary, tag = "watch-dialog-start"))
        }) {
        if (e != null) when (s.verdict) {
            BudgetVerdict.SEND -> Unit
            BudgetVerdict.CONFIRM -> GlassCallout(AfIcons.Fill.Warn, My.breakSyllables(tr(UiText.WATCH_BUDGET_CONFIRM, "hi" to grouped(e.highTokens),
                "line" to grouped(s.budget.confirmTokens))), AutoFlowColors.Amber, textModifier = Modifier.testTag("watch-budget"))
            BudgetVerdict.OVER -> GlassCallout(AfIcons.Fill.Warn, My.breakSyllables(tr(UiText.WATCH_BUDGET_OVER, "hi" to grouped(e.highTokens),
                "limit" to grouped(s.budget.limitTokens ?: 0))), AutoFlowColors.Amber, textModifier = Modifier.testTag("watch-budget"))
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            GlassFact(AfIcons.Regular.FilmStrip, tr(UiText.WATCH_ASK, "d" to RecapModel.clock(c.durationMs), "n" to c.windows.size, "fps" to fps(c.fps)),
                Modifier.weight(1f), textModifier = Modifier.testTag("watch-parts"))
            // What the test run found for the two speeds sits behind the ⓘ; the choices show their tokens and cost.
            if (s.options.size > 1) GlassInfoButton(tr(UiText.JOB_WATCH_LEDGER), Modifier.testTag("watch-fps-info"),
                size = io.github.alalkipgen.autoflow.ui.voice.LabelInfoSize) { InfoParagraph(tr(UiText.WATCH_FPS_HINT)) }
        }
        if (s.options.size > 1) {
            GlassCard(padding = PaddingValues(vertical = 4.dp), gap = 0.dp) {
                s.options.forEachIndexed { i, o ->
                    if (i > 0) GlassInsetDivider(14.dp)
                    GlassChoiceRow(My.breakSyllables(optionText(o)), c.fps == o.request.fps, { model.choose(o.slow) },
                        Modifier.testTag(if (o.slow) "watch-fps-slow" else "watch-fps-fast"))
                }
            }
        }
        e?.let { GlassFact(AfIcons.Regular.Upload, tr(UiText.WATCH_UPLOAD, "size" to BackupModel.fileSize(it.uploadBytes)),
            textModifier = Modifier.testTag("watch-upload")) }
        GlassFact(AfIcons.Regular.Coins, if (e == null) "…" else tr(UiText.COST_RANGE, "lo" to grouped(e.lowTokens), "hi" to grouped(e.highTokens),
            "n" to e.requests), textModifier = Modifier.testTag("watch-cost"))
        io.github.alalkipgen.autoflow.ui.jobs.LastRunFact(model.jobs.collectAsState().value,
            io.github.alalkipgen.autoflow.core.recap.AiJobKind.WATCH_LEDGER, "watch-last")
        e?.let { GlassFact(AfIcons.Regular.Clock, tr(UiText.WATCH_TIME, "m" to model.minutes(it)), textModifier = Modifier.testTag("watch-time")) }
        GlassFact(AfIcons.Regular.Shield, My.breakSyllables(tr(UiText.UPLOAD_NOTE)), textModifier = Modifier.testTag("watch-upload-note"))
    }
}

/** Don't use Watch Mode: what changes, then the choice. */
@Composable
private fun LeaveDialog(model: WatchBeatsModel) {
    GlassDialog({ model.stay() }, AfIcons.Regular.Film, AutoFlowColors.Amber, My.breakSyllables(tr(UiText.WATCH_LEAVE)), Modifier.testTag("watch-leave-dialog"),
        footer = {
            GlassDialogButtons(GlassDialogAction(tr(UiText.CANCEL), { model.stay() }, tag = "watch-leave-cancel"),
                GlassDialogAction(tr(UiText.WATCH_LEAVE), { model.leave() }, ButtonKind.Danger, tag = "watch-leave-confirm"))
        }) {
        GlassFact(AfIcons.Regular.Info, tr(UiText.WATCH_LEAVE_INFO), textModifier = Modifier.testTag("watch-leave-info"))
    }
}

/** Edit beat [beat]: its start and end in exact seconds, what is seen and what is said. */
@Composable
private fun BeatDialog(model: WatchBeatsModel, beat: Beat, idle: Boolean, close: () -> Unit) {
    var from by remember(beat) { mutableStateOf(ClipRangeInput.seconds(beat.startMs)) }
    var to by remember(beat) { mutableStateOf(ClipRangeInput.seconds(beat.endMs)) }
    var seen by remember(beat) { mutableStateOf(beat.visualMy) }
    var said by remember(beat) { mutableStateOf(beat.dialogue) }
    val a = ClipRangeInput.parse(from)
    val b = ClipRangeInput.parse(to)
    val valid = a != null && b != null && b > a
    GlassDialog(close, AfIcons.Regular.Edit, AutoFlowColors.Cyan, My.breakSyllables(tr(UiText.WATCH_BEAT, "id" to beat.id)), Modifier.testTag("watch-beat-dialog"),
        footer = {
            GlassDialogButtons(GlassDialogAction(tr(UiText.DISCARD), close, tag = "watch-beat-discard"),
                GlassDialogAction(tr(UiText.SAVE), { if (a != null && b != null && model.save(beat.id, a, b, seen, said)) close() }, ButtonKind.Primary,
                    AfIcons.Regular.Check, idle && valid, "watch-beat-save"))
        }) {
        @Composable fun Field(label: String, value: String, change: (String) -> Unit, tag: String, lines: Int = 1, bad: Boolean = false) =
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                AfText(My.breakSyllables(label), bold = true)
                AfTextField(value, change, label, Modifier.fillMaxWidth().testTag(tag), lines = lines, mono = false, enabled = idle, glass = true, error = bad)
            }
        Field(tr(UiText.V3_CLIP_FROM), from, { from = it }, "watch-beat-from", bad = !valid)
        Field(tr(UiText.V3_CLIP_TO), to, { to = it }, "watch-beat-to", bad = !valid)
        Field(tr(UiText.WATCH_SEEN), seen, { seen = it }, "watch-beat-seen", lines = 3)
        Field(tr(UiText.WATCH_SAID), said, { said = it }, "watch-beat-said", lines = 2)
    }
}

/** `m:ss` with tenths when the beat does not start on a whole second. */
internal fun beatClock(ms: Long): String = RecapModel.clock(ms) + if (ms % 1000 >= 100) ".${ms % 1000 / 100}" else ""

private fun fps(v: Double): String = if (v == kotlin.math.floor(v)) v.toLong().toString() else v.toString()

/** One speed on the cost card: "0.5 frames a second (default) · about lo–hi tokens · ≈ $0.05 on the paid tier". */
@Composable
private fun optionText(o: WatchOption): String = listOfNotNull(
    tr(if (o.slow) UiText.WATCH_FPS_DEFAULT else UiText.WATCH_FPS, "fps" to fps(o.request.fps)),
    tr(UiText.WATCH_FPS_TOKENS, "lo" to grouped(o.estimate.lowTokens), "hi" to grouped(o.estimate.highTokens)),
    o.usd?.let { tr(UiText.WATCH_FPS_USD, "usd" to usd(it)) },
).joinToString(" · ")

/** US dollars to the cent ("$0.05"); under half a cent "< $0.01". */
internal fun usd(v: Double): String {
    val cents = kotlin.math.round(v * 100).toLong()
    return if (cents < 1) "< $0.01" else "$" + (cents / 100) + "." + (cents % 100).toString().padStart(2, '0')
}

private fun typeText(t: BeatType): UiText = when (t) {
    BeatType.DIALOGUE -> UiText.WATCH_TYPE_DIALOGUE
    BeatType.VISUAL -> UiText.WATCH_TYPE_VISUAL
    BeatType.MIXED -> UiText.WATCH_TYPE_MIXED
}

internal fun issueText(i: BeatIssue): UiText = when (i) {
    BeatIssue.ENDS_BEFORE_START -> UiText.WATCH_ISSUE_ORDER
    BeatIssue.OUTSIDE_FILM -> UiText.WATCH_ISSUE_OUTSIDE
    BeatIssue.TOO_SHORT -> UiText.WATCH_ISSUE_SHORT
    BeatIssue.TOO_LONG -> UiText.WATCH_ISSUE_LONG
    BeatIssue.IMPORTANCE -> UiText.WATCH_ISSUE_IMPORTANCE
    BeatIssue.NOTHING_SEEN -> UiText.WATCH_ISSUE_SEEN
}
