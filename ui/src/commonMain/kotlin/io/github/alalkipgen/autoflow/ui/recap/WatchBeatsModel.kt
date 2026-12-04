package io.github.alalkipgen.autoflow.ui.recap

import androidx.compose.runtime.staticCompositionLocalOf
import io.github.alalkipgen.autoflow.ai.usage.CostEstimate
import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.io.joinPath
import io.github.alalkipgen.autoflow.core.model.ArtifactKind
import io.github.alalkipgen.autoflow.core.model.CoreJson
import io.github.alalkipgen.autoflow.core.ondevice.SpeechShare
import io.github.alalkipgen.autoflow.core.recap.AiJob
import io.github.alalkipgen.autoflow.core.recap.AiJobKind
import io.github.alalkipgen.autoflow.core.recap.AiJobRunner
import io.github.alalkipgen.autoflow.core.recap.AiJobState
import io.github.alalkipgen.autoflow.core.recap.BudgetCheck
import io.github.alalkipgen.autoflow.core.recap.BudgetStop
import io.github.alalkipgen.autoflow.core.recap.BudgetVerdict
import io.github.alalkipgen.autoflow.core.recap.RunBudget
import io.github.alalkipgen.autoflow.core.watch.BeatEdits
import io.github.alalkipgen.autoflow.core.watch.BeatLedger
import io.github.alalkipgen.autoflow.core.watch.BeatLedgers
import io.github.alalkipgen.autoflow.core.watch.Highlights
import io.github.alalkipgen.autoflow.core.watch.RecapWatch
import io.github.alalkipgen.autoflow.core.workflow.Gate
import io.github.alalkipgen.autoflow.core.workflow.WorkflowRules
import io.github.alalkipgen.autoflow.media.render.MediaTaskJob
import io.github.alalkipgen.autoflow.media.watch.ShortClip
import io.github.alalkipgen.autoflow.ui.i18n.UiNotice
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.media.MediaTaskRun
import io.github.alalkipgen.autoflow.ui.media.MediaTasks
import io.github.alalkipgen.autoflow.ui.projects.OpenProject
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import io.github.alalkipgen.autoflow.ui.shell.RECAP_SCREEN
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * The Beats card's state of project [dir]: the confirm dialog ([confirm] + its cost range, and the [budget] of Settings →
 * AI with its [verdict] on that range, P13-6; the speeds to choose from, [options], F5 U-3), the last notice, Leave asked.
 */
data class WatchBeatsUi(val dir: String? = null, val confirm: WatchLedgerRequest? = null, val estimate: CostEstimate? = null,
    val notice: UiNotice? = null, val ok: Boolean = false, val leaving: Boolean = false, val budget: RunBudget = RunBudget(),
    val verdict: BudgetVerdict = BudgetVerdict.SEND, val options: List<WatchOption> = emptyList())

/** One speed on Watch's cost card (F5 U-3, D-202): its [request], cost range and paid-tier [usd] (null = not measured). */
data class WatchOption(val slow: Boolean, val request: WatchLedgerRequest, val estimate: CostEstimate, val usd: Double?)

/**
 * The Story step's Beats card (P13-3b, next-level §6.9 / §9, D-175; a visible opt-in with no flag since F5 U-3, D-220):
 * ✨ Watch the video asks first (the windows, the upload and the cost range at 0.5 fps — the default — and at 1 fps, D-202;
 * nothing is sent without Start), then runs the resumable WATCH_LEDGER job
 * ([WatchLedgerJob]); the user checks the beats — edit, delete, merge with the next, importance — and approves them.
 * Every edit is a new `bl` artifact and takes the approval back, so no script, voice or render runs on beats the user
 * has not approved ([WorkflowRules.canUseLedger]). [changed] re-reads the Recap screen after the project changed here or
 * a Watch the video job ended (it writes the ledger in the background).
 *
 * P13-6 (§6.10, D-178): the dialog also gives the time and Google's upload notice, and checks the run's high end against
 * [budget] (Settings → AI): above the confirm line it must be started anyway; past the cap it says the run stops before
 * the request that would pass it. The cap goes with the job; a job stopped there offers Continue this run ([continueRun]).
 *
 * F5 U-3 (D-220): [checkSpeech] hears the film on the device ([SpeechShareCheck], only with a VAD model the user already
 * has) and [suggestion] gives its share of speech when it is little — the card then suggests Watch; it never starts it.
 */
class WatchBeatsModel(
    private val session: ProjectSession,
    private val job: WatchLedgerJob?,
    private val runner: AiJobRunner?,
    private val scope: CoroutineScope,
    private val changed: () -> Unit = {},
    private val budget: () -> RunBudget = { RunBudget() },
    /** N-12b: the host clipboard for Shorts ideas → Copy times; false when it failed. */
    private val clipboard: (String) -> Boolean = { false },
    /** N-12c: the media tasks for Shorts ideas → Save clip; null = this app cannot make files here. */
    private val tasks: MediaTasks? = null,
    /** F5 U-3: how much of the film is speech, heard on the device; null = never suggest. */
    private val speech: SpeechShareCheck? = null,
) {
    private val _state = MutableStateFlow(WatchBeatsUi())
    val state: StateFlow<WatchBeatsUi> = _state.asStateFlow()
    val jobs: StateFlow<List<AiJob>> = runner?.jobs ?: MutableStateFlow(emptyList())
    val available: Boolean get() = job?.available == true && runner != null
    private var active = emptySet<String>()
    private val _speech = MutableStateFlow<Map<String, Double?>>(emptyMap())
    /** F5 U-3: the share of speech heard per film ([BeatLedgers.movieKey]); null = it could not be heard here. */
    val speechShares: StateFlow<Map<String, Double?>> = _speech.asStateFlow()

    init {
        runner?.let { r -> scope.launch {
            r.jobs.collect { list ->
                val now = list.filter { it.kind == AiJobKind.WATCH_LEDGER && it.state in ACTIVE }.map { it.id }.toSet()
                val ended = active - now
                active = now
                if (ended.isNotEmpty()) changed()
            }
        } }
    }

    /** N-12b: [text] on the clipboard; false when it could not be copied. */
    fun copy(text: String): Boolean = clipboard(text)

    /** N-12c: Save clip is offered only where media tasks can run. */
    val canSaveClips: Boolean get() = tasks?.available == true
    val clipRuns: StateFlow<List<MediaTaskRun>> = tasks?.runs ?: MutableStateFlow(emptyList())

    /** The newest Save clip run of [clip] in [open], if any. */
    fun clipRun(open: OpenProject, clip: Highlights.Highlight, runs: List<MediaTaskRun>): MediaTaskRun? {
        val file = open.project.recap?.movie?.file ?: return null
        val out = MediaTaskJob.absolute(open.dir, ShortClip.output(file, clip.startMs, clip.endMs))
        return runs.lastOrNull { it.projectDir == open.dir && it.output == out }
    }

    /**
     * N-12c (D-185): [clip] copied from the film into the project's `shorts/` folder as a media task
     * (Jobs shows it, Cancel there); null when there is no film or no media tasks.
     */
    fun saveClip(clip: Highlights.Highlight): MediaTaskRun? {
        val open = session.open ?: return null
        val file = open.project.recap?.movie?.file ?: return null
        val t = tasks?.takeIf { it.available } ?: return null
        clipRun(open, clip, t.runs.value)?.takeIf { !it.state.finished }?.let { return it }
        return t.start(ShortClip.task(file, clip.startMs, clip.endMs), open.dir,
            "${open.project.name} · Short ${RecapModel.clock(clip.startMs)}–${RecapModel.clock(clip.endMs)}", RECAP_SCREEN)
    }

    fun jobOf(dir: String?, list: List<AiJob>): AiJob? = list.lastOrNull { it.kind == AiJobKind.WATCH_LEDGER && it.project == dir && it.state in OPEN }

    /** The open project's current ledger; null when it has none or it cannot be read. */
    fun ledger(open: OpenProject?): BeatLedger? {
        val id = open?.project?.recap?.watch?.ledger ?: return null
        if (session.open?.dir != open.dir) return null
        return (session.readJson(id, BeatLedger.serializer()) as? CoreResult.Ok)?.value
    }

    /** Whether [ledger] of [open] can be approved now (the first blocker says why not). */
    fun gate(open: OpenProject?, ledger: BeatLedger?): Gate =
        open?.project?.recap?.let { WorkflowRules.canApproveLedger(it, ledger) } ?: Gate(listOf(io.github.alalkipgen.autoflow.core.workflow.Blocker.NO_LEDGER))

    /** ✨ Watch the video: the confirm dialog with what would be uploaded and its cost range; nothing is sent yet. */
    fun ask(): Job? {
        val open = session.open ?: return null
        val t = job?.takeIf { available } ?: return say(open.dir, UiNotice(UiText.WATCH_UNAVAILABLE))
        if (jobOf(open.dir, jobs.value) != null) return say(open.dir, UiNotice(UiText.JOB_ALREADY_RUNNING))
        when (t.blocker(open.dir)) {
            null -> Unit
            WatchLedgerJob.Blocker.NO_RIGHTS -> return say(open.dir, UiNotice(UiText.BLOCKER_NO_RIGHTS))
            else -> return say(open.dir, UiNotice(UiText.BLOCKER_NO_MOVIE))
        }
        // F5 U-3 (D-202): 0.5 fps first (the default), 1 fps beside it, each with its measured cost for this film.
        val options = listOfNotNull(t.plan(open.dir, slow = true), t.plan(open.dir, slow = false)).distinctBy { it.fps }
            .map { WatchOption(it.slow, it, t.estimate(it), t.usd(it)) }
        val first = options.firstOrNull() ?: return say(open.dir, UiNotice(UiText.BLOCKER_NO_MOVIE))
        val b = budget()
        _state.value = WatchBeatsUi(open.dir, confirm = first.request, estimate = first.estimate, budget = b,
            verdict = BudgetCheck.start(first.estimate.highTokens, b), options = options)
        return null
    }

    /** The speed on the cost card: 0.5 fps with [slow] (the default), else 1 fps; the range and the budget line follow it. */
    fun choose(slow: Boolean) {
        val s = _state.value
        val o = s.options.firstOrNull { it.slow == slow } ?: return
        _state.value = s.copy(confirm = o.request, estimate = o.estimate, verdict = BudgetCheck.start(o.estimate.highTokens, s.budget))
    }

    /**
     * F5 U-3 (D-220): hears [open]'s film on the device once per film (never with a model it would have to download, never
     * sending anything), for [suggestion]. Only while the project does not use Watch Mode and Watch could run.
     */
    fun checkSpeech(open: OpenProject?): Job? {
        val check = speech ?: return null
        val recap = open?.project?.recap ?: return null
        val movie = recap.movie?.takeIf { it.durationMs > 0 } ?: return null
        if (recap.watch != null || !available) return null
        val key = BeatLedgers.movieKey(movie)
        if (key in _speech.value) return null
        _speech.value = _speech.value + (key to null)
        return scope.launch {
            val share = check.share(joinPath(open.dir, movie.file), movie.durationMs, movie.hasAudio,
                joinPath(joinPath(open.dir, ".cache"), "speech-share"))
            _speech.value = _speech.value + (key to share)
        }
    }

    /** The share of speech of [open]'s film when it is little ([SpeechShare.little]), so the card suggests Watch; else null. */
    fun suggestion(open: OpenProject?, shares: Map<String, Double?>): Double? {
        val recap = open?.project?.recap ?: return null
        if (recap.watch != null) return null
        val movie = recap.movie ?: return null
        return shares[BeatLedgers.movieKey(movie)]
            ?.takeIf { SpeechShare.little(it) }
    }

    /** About how long the run waits on Gemini, in whole minutes (one request per window, at most [WatchLedgerJob.RPM] a minute). */
    fun minutes(e: CostEstimate): Long = (maxOf(e.seconds, e.requests * 60L / WatchLedgerJob.RPM) + 59) / 60

    fun dismiss() { _state.value = WatchBeatsUi(_state.value.dir) }

    fun start(): Job? {
        val s = _state.value
        val c = s.confirm ?: return null
        val dir = s.dir ?: return null
        val t = job ?: return null
        val r = runner ?: return null
        _state.value = WatchBeatsUi(dir)
        return scope.launch { follow(r, dir, t.enqueue(r, dir, c, s.budget.limitTokens)) }
    }

    /** Where [job] stopped at its budget (nothing was sent), or null. */
    fun budgetStop(job: AiJob): BudgetStop? = this.job?.budgetStop(job.project, job.id)

    /** Continue this run: the user lets [job] pass its budget, then Resume sends the windows not saved. */
    fun continueRun(job: AiJob): Job? {
        val t = this.job ?: return null
        if (!t.continuePastBudget(job.project, job.id)) return null
        return resume(job)
    }

    /** Sends only the windows not saved yet. */
    fun resume(job: AiJob): Job? {
        val r = runner ?: return null
        _state.value = WatchBeatsUi(job.project)
        return scope.launch { follow(r, job.project, r.enqueue(job)) }
    }

    /** Stops the job; the project keeps the beats it had. */
    fun cancel(job: AiJob): Job? {
        val r = runner ?: return null
        return scope.launch { r.cancel(job.id); say(job.project, UiNotice(UiText.WATCH_CANCELLED)) }
    }

    /** Beat [id] runs [startMs]…[endMs] and shows [visualMy] / [dialogue]: one new ledger. */
    fun save(id: String, startMs: Long, endMs: Long, visualMy: String, dialogue: String): Boolean =
        edit { l -> BeatEdits.text(l, id, visualMy, dialogue)?.let { BeatEdits.times(it, id, startMs, endMs) } }

    fun importance(id: String, value: Int): Boolean = edit { BeatEdits.importance(it, id, value) }
    fun delete(id: String): Boolean = edit { BeatEdits.delete(it, id) }
    fun mergeWithNext(id: String): Boolean = edit { BeatEdits.mergeWithNext(it, id) }

    /** Approve beats: only when [WorkflowRules.canApproveLedger] allows it (the current movie's, not empty, every beat valid). */
    fun approve(): Boolean {
        val open = session.open ?: return false
        if (!gate(open, ledger(open)).allowed) return false
        return update(open) { it.copy(approved = true) }
    }

    fun askLeave() { _state.value = WatchBeatsUi(session.open?.dir, leaving = true) }
    fun stay() { _state.value = WatchBeatsUi(_state.value.dir) }

    /** Don't use Watch Mode: the project forgets its ledger (the artifact stays), so the script is written as before. */
    fun leave(): Boolean {
        val open = session.open ?: return false
        _state.value = WatchBeatsUi(open.dir)
        return update(open) { null }
    }

    /** One edit of the ledger: a new `bl` artifact set as the project's ledger, not approved. */
    private fun edit(f: (BeatLedger) -> BeatLedger?): Boolean {
        val open = session.open ?: return false
        val ledger = ledger(open) ?: return false
        val next = f(ledger) ?: return false
        if (next == ledger) return true
        val store = session.artifacts() ?: return false
        return when (val put = store.put(CoreJson.encodeToString(BeatLedger.serializer(), next).encodeToByteArray(), ArtifactKind.BEAT_LEDGER, "json")) {
            is CoreResult.Ok -> update(open) { it.copy(ledger = put.value.id, approved = false) }
            is CoreResult.Err -> false.also { say(open.dir, UiNotice(UiText.RESULT_DETAIL, "detail" to put.error.message)) }
        }
    }

    private fun update(open: OpenProject, f: (RecapWatch) -> RecapWatch?): Boolean {
        val r = session.update(open.dir, open.project.id) { p ->
            val recap = p.recap ?: return@update p
            val watch = recap.watch ?: return@update p
            p.copy(recap = recap.copy(watch = f(watch)))
        }
        return when (r) {
            is CoreResult.Ok -> true.also { changed() }
            is CoreResult.Err -> false.also { say(open.dir, UiNotice(UiText.RESULT_DETAIL, "detail" to r.error.message)) }
        }
    }

    private suspend fun follow(r: AiJobRunner, dir: String, id: String) {
        val end = r.jobs.first { list -> list.firstOrNull { it.id == id }?.state?.let { it !in ACTIVE } ?: true }.firstOrNull { it.id == id }
        when (end?.state) {
            AiJobState.DONE -> job?.result(dir, id)?.let { say(dir, UiNotice(UiText.WATCH_DONE, "n" to it.beats, "g" to it.gaps), ok = true) }
            null, AiJobState.CANCELLED -> say(dir, UiNotice(UiText.WATCH_CANCELLED))
            else -> Unit // PAUSED / FAILED: the job card says why and offers Resume
        }
    }

    private fun say(dir: String, notice: UiNotice, ok: Boolean = false): Job? { _state.value = WatchBeatsUi(dir, notice = notice, ok = ok); return null }

    companion object {
        private val ACTIVE = setOf(AiJobState.QUEUED, AiJobState.RUNNING)
        private val OPEN = ACTIVE + setOf(AiJobState.PAUSED, AiJobState.FAILED)
    }
}

/** The Beats card's model (AppShell); null hides the card. */
val LocalWatchBeats = staticCompositionLocalOf<WatchBeatsModel?> { null }
