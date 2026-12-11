package io.github.alalkipgen.autoflow.ui.subtitles

import io.github.alalkipgen.autoflow.ai.usage.CostEstimate
import io.github.alalkipgen.autoflow.ai.usage.CostRates
import io.github.alalkipgen.autoflow.ai.usage.UsageCounter
import io.github.alalkipgen.autoflow.core.model.SourceVideo
import io.github.alalkipgen.autoflow.core.recap.AiJob
import io.github.alalkipgen.autoflow.core.recap.AiJobKind
import io.github.alalkipgen.autoflow.core.recap.AiJobRunner
import io.github.alalkipgen.autoflow.core.recap.AiJobState
import io.github.alalkipgen.autoflow.core.recap.RunBudget
import io.github.alalkipgen.autoflow.ui.jobs.overNotice
import io.github.alalkipgen.autoflow.ui.jobs.refuses
import io.github.alalkipgen.autoflow.ui.i18n.UiNotice
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * What Read burned-in subtitles will send (nothing is sent before Start): video length, requests, today's usage, and
 * how ([engine], on the device — Chinese, free — or Gemini).
 */
data class SubtitleOcrConfirm(val videoMs: Long, val requests: Int, val usedToday: Int?, val again: Boolean,
    val engine: String = VideoOcr.Request.GEMINI) {
    val onDevice: Boolean get() = engine == VideoOcr.Request.ON_DEVICE
}

data class SubtitleOcrUi(val dir: String? = null, val confirm: SubtitleOcrConfirm? = null, val notice: UiNotice? = null, val ok: Boolean = false)

/**
 * Read burned-in subtitles on the Subtitles source card: the confirm card,
 * then the [VideoOcr] job of this project on the app's runner. Progress, Pause / Resume / Cancel come from that job
 * ([jobOf]), so a job resumed after a restart shows the same way; Done makes a new version that the editor opens.
 */
class SubtitleOcrModel(
    private val session: ProjectSession,
    private val ocr: VideoOcr?,
    private val runner: AiJobRunner?,
    private val usage: UsageCounter?,
    private val scope: CoroutineScope,
    private val rates: CostRates = CostRates(),
    /** On-device reading (Chinese); null = not in this build. */
    val onDevice: io.github.alalkipgen.autoflow.ui.ondevice.OcrOnDevice? = null,
    /** Settings → AI's run budget: Start refuses a run past its cap, and the job pauses before an item that would pass it. */
    private val budget: () -> RunBudget = { RunBudget() },
) {
    private val _state = MutableStateFlow(SubtitleOcrUi())
    val state: StateFlow<SubtitleOcrUi> = _state.asStateFlow()
    val jobs: StateFlow<List<AiJob>> = runner?.jobs ?: MutableStateFlow(emptyList())
    private var plan: VideoOcr.Plan? = null

    /** The unfinished Read subtitles job of project [dir] in [list] (running, paused or failed), if any. */
    fun jobOf(dir: String?, list: List<AiJob>): AiJob? =
        list.lastOrNull { it.kind == AiJobKind.OCR_SUBTITLES && it.project == dir && it.state in OPEN }

    /** The ≈ range on the source card ([CostEstimate.ocr] over [video]'s sheets); null = no reader or nothing to read. */
    fun estimate(video: SourceVideo): CostEstimate? {
        val p = ocr?.takeIf { it.available }?.plan(video) ?: return null
        return CostEstimate.ocr(p.videoMs, p.requests, rates).takeIf { it.requests > 0 }
    }

    /** What the confirm card's run sends: Gemini's ≈ range, nothing on the device. */
    fun cost(p: VideoOcr.Plan, c: SubtitleOcrConfirm): CostEstimate? = if (c.onDevice) null else CostEstimate.ocr(p.videoMs, p.requests, rates)

    /** The open confirm card's run, for its budget line; null on the device or without a card. */
    val confirmCost: CostEstimate? get() { val c = _state.value.confirm ?: return null; return cost(plan ?: return null, c) }

    /** Gemini can read here (a key is set). */
    val aiAvailable: Boolean get() = ocr?.available == true

    /** On-device reading (Chinese subtitles) is offered here. */
    val onDeviceOffered: Boolean get() = ocr?.onDeviceOffered == true

    /** Subtitle languages read on the device as a labeled choice (less accurate than Gemini). */
    val onDeviceBelow: List<String> get() = ocr?.onDeviceBelow.orEmpty()

    /** Free first: the device when its model is here (or Gemini is not set up), else Gemini with the device beside it. */
    private fun engine(): String =
        if (onDeviceOffered && (onDevice?.ready == true || !aiAvailable)) VideoOcr.Request.ON_DEVICE else VideoOcr.Request.GEMINI

    /** The device (Chinese) or Gemini. */
    fun setEngine(engine: String) {
        val c = _state.value.confirm ?: return
        if (engine == VideoOcr.Request.ON_DEVICE && !onDeviceOffered) return
        _state.value = _state.value.copy(confirm = c.copy(engine = engine))
    }

    /** "Read burned-in subtitles": plans the sheets (nothing is sent), then shows the confirm card. */
    fun ask(): Job? {
        val open = session.open ?: return null
        val video = open.project.subtitles?.video ?: return null
        val o = ocr?.takeIf { (it.available || it.onDeviceOffered) && runner != null } ?: return say(open.dir, UiNotice(UiText.V3_SUB_NO_GEMINI))
        if (jobOf(open.dir, jobs.value) != null) return say(open.dir, UiNotice(UiText.JOB_ALREADY_RUNNING))
        val p = o.plan(video)
        if (p.requests == 0) return say(open.dir, UiNotice(UiText.SUB_OCR_NONE))
        plan = p
        val confirm = SubtitleOcrConfirm(p.videoMs, p.requests, null, again = open.project.subtitles?.current != null, engine = engine())
        _state.value = SubtitleOcrUi(open.dir, confirm = confirm)
        val u = usage ?: return null
        return scope.launch {
            val today = runCatching { u.today().values.sum() }.getOrNull() ?: return@launch
            val now = _state.value
            if (now.dir == open.dir && now.confirm != null) _state.value = now.copy(confirm = now.confirm.copy(usedToday = today))
        }
    }

    /** Back on the confirm card: nothing is sent. */
    fun dismiss() { plan = null; _state.value = SubtitleOcrUi(_state.value.dir) }

    /** Start on the confirm card: the job of this project; the cues arrive as a new version when every sheet is read. */
    fun start(): Job? {
        val c = _state.value.confirm ?: return null
        val p = plan ?: return null
        val dir = _state.value.dir ?: return null
        val o = ocr ?: return null
        val r = runner ?: return null
        if (if (c.onDevice) onDevice?.ready != true else !aiAvailable) return null
        val cost = cost(p, c)
        val b = budget()
        if (b.refuses(cost)) return say(dir, b.overNotice(cost!!))
        plan = null
        _state.value = SubtitleOcrUi(dir)
        return scope.launch { follow(r, o, dir, o.enqueue(r, dir, p, c.engine, b.limitTokens, cost?.highTokens ?: 0)) }
    }

    /** The sheet being read finishes and is kept; the job then pauses. */
    fun pause(job: AiJob) { ocr?.pause(job.id) }

    /** Sends only the sheets not saved yet. */
    fun resume(job: AiJob): Job? {
        val o = ocr ?: return null
        val r = runner ?: return null
        o.clearPause(job.id)
        _state.value = SubtitleOcrUi(job.project)
        return scope.launch { follow(r, o, job.project, r.enqueue(job)) }
    }

    /** Stops the job; the subtitles do not change (saved sheets stay in the project's cache). */
    fun cancel(job: AiJob): Job? {
        val r = runner ?: return null
        ocr?.clearPause(job.id)
        return scope.launch { r.cancel(job.id); say(job.project, UiNotice(UiText.SUB_OCR_CANCELLED)) }
    }

    private suspend fun follow(r: AiJobRunner, o: VideoOcr, dir: String, id: String) {
        val end = r.jobs.first { list -> list.firstOrNull { it.id == id }?.state?.let { it !in ACTIVE } ?: true }.firstOrNull { it.id == id }
        // A job removed from the list as it finished counts as Done when its result is there.
        when (end?.state ?: AiJobState.DONE.takeIf { o.resultCues(dir, id) != null }) {
            AiJobState.DONE -> o.resultCues(dir, id)?.let { n ->
                if (n > 0) say(dir, UiNotice(UiText.SUB_OCR_DONE, "n" to n), ok = true) else say(dir, UiNotice(UiText.SUB_OCR_NONE))
            }
            null, AiJobState.CANCELLED -> say(dir, UiNotice(UiText.SUB_OCR_CANCELLED))
            else -> Unit // PAUSED / FAILED: the job card says why and offers Resume
        }
    }

    private fun say(dir: String, notice: UiNotice, ok: Boolean = false): Job? { _state.value = SubtitleOcrUi(dir, notice = notice, ok = ok); return null }

    private companion object {
        val ACTIVE = setOf(AiJobState.QUEUED, AiJobState.RUNNING)
        val OPEN = ACTIVE + setOf(AiJobState.PAUSED, AiJobState.FAILED)
    }
}
