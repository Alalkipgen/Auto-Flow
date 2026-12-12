package io.github.alalkipgen.autoflow.ui.subtitles

import io.github.alalkipgen.autoflow.ai.usage.CostEstimate
import io.github.alalkipgen.autoflow.ai.usage.CostRates
import io.github.alalkipgen.autoflow.ai.usage.UsageCounter
import io.github.alalkipgen.autoflow.core.model.SourceVideo
import io.github.alalkipgen.autoflow.core.config.ToolsConfig
import io.github.alalkipgen.autoflow.core.recap.AiJob
import io.github.alalkipgen.autoflow.core.recap.AiJobKind
import io.github.alalkipgen.autoflow.core.recap.AiJobRunner
import io.github.alalkipgen.autoflow.core.recap.AiJobState
import io.github.alalkipgen.autoflow.core.recap.RunBudget
import io.github.alalkipgen.autoflow.ui.jobs.overNotice
import io.github.alalkipgen.autoflow.ui.jobs.refuses
import io.github.alalkipgen.autoflow.core.subtitles.MediaTranscribeRequest
import io.github.alalkipgen.autoflow.ui.ondevice.SpeechOnDevice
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
 * What Transcribe will send (nothing is sent before Start): sound length, requests, today's usage, spoken language, and
 * how ([engine], [MediaTranscribeRequest.ON_DEVICE] — free, nothing sent — or [MediaTranscribeRequest.GEMINI]; [model] =
 * the on-device speech model picked, empty = the language's own).
 */
data class SubtitleTranscribeConfirm(val audioMs: Long, val requests: Int, val usedToday: Int?, val lang: String, val again: Boolean,
    val engine: String = MediaTranscribeRequest.GEMINI, val model: String = "") {
    val onDevice: Boolean get() = engine == MediaTranscribeRequest.ON_DEVICE
}

/** "Try the first 2 minutes" on the confirm card: hearing, then the lines heard (in movie time) or why it could not. */
sealed interface SpeechTrial {
    data object Running : SpeechTrial
    data class Heard(val lines: List<io.github.alalkipgen.autoflow.core.recap.TranscriptLine>) : SpeechTrial
    data class Failed(val reason: String) : SpeechTrial
}

data class SubtitleTranscribeUi(val dir: String? = null, val planning: Boolean = false, val confirm: SubtitleTranscribeConfirm? = null,
    val notice: UiNotice? = null, val ok: Boolean = false)

/**
 * Transcribe in the Subtitles tool: the confirm card, then the [VideoTranscriber] job
 * of this project on the app's runner. Progress, Pause / Resume / Cancel come from that job ([jobOf]), so a job
 * resumed after a restart shows the same way; Done makes a new version that the editor opens.
 */
class SubtitleTranscribeModel(
    private val session: ProjectSession,
    private val transcriber: VideoTranscriber?,
    private val runner: AiJobRunner?,
    private val usage: UsageCounter?,
    private val config: ToolsConfig,
    private val scope: CoroutineScope,
    private val rates: CostRates = CostRates(),
    /** On-device speech; null = not in this build. */
    val speech: SpeechOnDevice? = null,
    /** Settings → AI's run budget: Start refuses a run past its cap, and the job pauses before a chunk that would pass it. */
    private val budget: () -> RunBudget = { RunBudget() },
) {
    private val _state = MutableStateFlow(SubtitleTranscribeUi())
    val state: StateFlow<SubtitleTranscribeUi> = _state.asStateFlow()
    val jobs: StateFlow<List<AiJob>> = runner?.jobs ?: MutableStateFlow(emptyList())
    val languages: List<String> get() = config.transcribe.languages.ifEmpty { listOf(VideoTranscriber.AUTO) }
    private var plan: VideoTranscriber.Plan? = null
    private val _trial = MutableStateFlow<SpeechTrial?>(null)
    /** The confirm card's "Try the first 2 minutes"; cleared when the language, the way or the model changes. */
    val trial: StateFlow<SpeechTrial?> = _trial.asStateFlow()
    private var trialJob: Job? = null

    /** The unfinished Transcribe job of project [dir] in [list] (running, paused or failed), if any. */
    fun jobOf(dir: String?, list: List<AiJob>): AiJob? =
        list.lastOrNull { it.kind == AiJobKind.MEDIA_TRANSCRIBE && it.project == dir && it.state in OPEN }

    /**
     * The ≈ range on the source card before anything is planned — [video]'s sound in pieces of at most
     * `transcribe.chunkMaxMs` (the plan cuts at pauses, so it can be one more); null = nothing to transcribe.
     */
    fun estimate(video: SourceVideo): CostEstimate? {
        if (!video.hasAudio || video.durationMs <= 0) return null
        val requests = ((video.durationMs + config.transcribe.chunkMaxMs - 1) / config.transcribe.chunkMaxMs.coerceAtLeast(1)).toInt()
        return CostEstimate.transcribe(video.durationMs, requests, rates = rates)
    }

    /** What a planned run sends: Gemini's ≈ range over its sound and chunks, nothing on the device. */
    fun cost(p: VideoTranscriber.Plan, c: SubtitleTranscribeConfirm): CostEstimate? =
        if (c.onDevice) null else CostEstimate.transcribe(p.audioMs, p.requests, rates = rates)

    /** The open confirm card's run, for its budget line; null on the device or without a card. */
    val confirmCost: CostEstimate? get() { val c = _state.value.confirm ?: return null; return cost(plan ?: return null, c) }

    /** Gemini can transcribe here (a key is set). */
    val aiAvailable: Boolean get() = transcriber?.available == true

    /** On-device speech is offered for [lang], as the default or as a choice. */
    fun onDeviceOffers(lang: String): Boolean = transcriber?.onDeviceOffers(lang) == true

    /** [lang] is Auto, which on-device speech cannot hear, but a named language can: pick it to hear the video on the device. */
    fun onDeviceIfNamed(lang: String): Boolean = lang == VideoTranscriber.AUTO && !onDeviceOffers(lang) &&
        languages.any { it != VideoTranscriber.AUTO && onDeviceOffers(it) }

    /** On-device speech is the default for [lang]; elsewhere it is a labeled choice after Gemini. */
    fun onDeviceDefault(lang: String): Boolean = transcriber?.onDeviceDefault(lang) == true

    /** The on-device speech models offered for [lang], smallest first (Light, Balanced, Best). */
    fun onDeviceOptions(lang: String): List<io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModel> = transcriber?.onDeviceOptions(lang).orEmpty()

    /** [model] when it is offered on the device for [lang], else empty (the language's own). */
    fun offeredModel(lang: String, model: String?): String = model?.takeIf { m -> onDeviceOptions(lang).any { it.id == m } }.orEmpty()

    /** The languages on-device speech is the default for here (the source card's "free" line). */
    val onDeviceLanguages: List<String> get() = languages.filter(::onDeviceDefault)

    /**
     * Free first: for a language on-device is the default for, the device when its models are here (or Gemini is not
     * set up), else Gemini with the device offered beside it; any other language, Gemini (a choice is never picked by itself).
     */
    private fun engineFor(lang: String): String = when {
        !onDeviceDefault(lang) -> MediaTranscribeRequest.GEMINI
        speech?.ready == true || !aiAvailable -> MediaTranscribeRequest.ON_DEVICE
        else -> MediaTranscribeRequest.GEMINI
    }

    /** "Turn speech into text": finds the pauses, then shows the confirm card. */
    fun ask(): Job? {
        val open = session.open ?: return null
        val video = open.project.subtitles?.video ?: return null
        val t = transcriber?.takeIf { it.canTranscribe(languages) && runner != null } ?: return say(open.dir, UiNotice(UiText.TRANSCRIPTION_UNAVAILABLE))
        if (!video.hasAudio) return say(open.dir, UiNotice(UiText.MOVIE_NO_SOUND_TO_TRANSCRIBE))
        if (jobOf(open.dir, jobs.value) != null) return say(open.dir, UiNotice(UiText.JOB_ALREADY_RUNNING))
        _state.value = SubtitleTranscribeUi(open.dir, planning = true)
        return scope.launch {
            val p = t.plan(open.dir, video)
            val today = usage?.let { runCatching { it.today().values.sum() }.getOrNull() }
            if (_state.value.dir != open.dir || !_state.value.planning) return@launch
            plan = p
            val lang = languages.first()
            _state.value = SubtitleTranscribeUi(open.dir, confirm = SubtitleTranscribeConfirm(p.audioMs, p.requests, today, lang,
                again = open.project.subtitles?.current != null, engine = engineFor(lang)))
        }
    }

    fun setLanguage(lang: String) {
        _state.value.confirm?.let { _state.value = _state.value.copy(confirm = it.copy(lang = lang, engine = engineFor(lang), model = "")) }
        clearTrial()
    }

    /**
     * "Try the first 2 minutes": the confirm card's on-device model, once downloaded, hears the start of this video —
     * nothing saved, nothing sent; [trial] says what it heard. Null when the card is not on the device or its model is not here.
     */
    fun tryFirst(): Job? {
        val c = _state.value.confirm?.takeIf { it.onDevice } ?: return null
        val dir = _state.value.dir ?: return null
        val t = transcriber ?: return null
        if (speech?.ready != true || _trial.value == SpeechTrial.Running) return null
        _trial.value = SpeechTrial.Running
        return scope.launch {
            val r = try {
                SpeechTrial.Heard(t.trial(dir, c.lang, c.model))
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                SpeechTrial.Failed(e.message ?: e::class.simpleName.orEmpty())
            }
            val now = _state.value.confirm
            if (now?.lang == c.lang && now.model == c.model && now.onDevice) _trial.value = r
        }.also { trialJob = it }
    }

    private fun clearTrial() { trialJob?.cancel(); trialJob = null; _trial.value = null }

    /**
     * The device or Gemini, for a language the device can hear; Gemini only otherwise. [model]: the on-device speech
     * model picked on the card (empty = the language's own).
     */
    fun setEngine(engine: String, model: String = "") {
        val c = _state.value.confirm ?: return
        if (engine == MediaTranscribeRequest.ON_DEVICE && !onDeviceOffers(c.lang)) return
        val m = if (engine == MediaTranscribeRequest.ON_DEVICE) offeredModel(c.lang, model) else ""
        if (c.engine != engine || c.model != m) clearTrial()
        _state.value = _state.value.copy(confirm = c.copy(engine = engine, model = m))
    }

    /** Start can run now: the device's models are here, or Gemini is set up. */
    fun canStart(c: SubtitleTranscribeConfirm): Boolean = if (c.onDevice) speech?.ready == true else aiAvailable

    /** Back on the confirm card: nothing is sent. */
    fun dismiss() { plan = null; clearTrial(); _state.value = SubtitleTranscribeUi(_state.value.dir) }

    /** Start on the confirm card: the job of this project; the lines arrive as a new version when every chunk is in. */
    fun start(): Job? {
        val c = _state.value.confirm ?: return null
        val p = plan ?: return null
        val dir = _state.value.dir ?: return null
        val t = transcriber ?: return null
        val r = runner ?: return null
        if (!canStart(c)) return null
        val cost = cost(p, c)
        val b = budget()
        if (b.refuses(cost)) return say(dir, b.overNotice(cost!!))
        plan = null
        clearTrial()
        _state.value = SubtitleTranscribeUi(dir)
        return scope.launch { follow(r, t, dir, t.enqueue(r, dir, p, c.lang, c.engine, b.limitTokens, cost?.highTokens ?: 0, c.model)) }
    }

    /**
     * Quick Subtitles / Quick Dub — the Quick card already said what is sent and how ([lang], [engine], the on-device
     * [model] picked there), so this finds the pauses and starts at once (no second card). The returned job ends when the transcription job
     * ends; done = [SubtitleTranscribeUi.ok]. Null = it could not start (the notice says why).
     */
    fun startQuick(lang: String?, engine: String?, model: String? = null): Job? {
        val open = session.open ?: return null
        val video = open.project.subtitles?.video ?: return null
        val t = transcriber?.takeIf { it.canTranscribe(languages) && runner != null } ?: return say(open.dir, UiNotice(UiText.TRANSCRIPTION_UNAVAILABLE))
        val r = runner ?: return null
        if (!video.hasAudio) return say(open.dir, UiNotice(UiText.MOVIE_NO_SOUND_TO_TRANSCRIBE))
        if (jobOf(open.dir, jobs.value) != null) return say(open.dir, UiNotice(UiText.JOB_ALREADY_RUNNING))
        val l = lang?.takeIf { it in languages } ?: languages.first()
        val how = engine?.takeIf { it != MediaTranscribeRequest.ON_DEVICE || onDeviceOffers(l) } ?: engineFor(l)
        val m = if (how == MediaTranscribeRequest.ON_DEVICE) offeredModel(l, model) else ""
        plan = null
        _state.value = SubtitleTranscribeUi(open.dir, planning = true)
        return scope.launch {
            val p = t.plan(open.dir, video)
            val c = SubtitleTranscribeConfirm(p.audioMs, p.requests, null, l, again = false, engine = how, model = m)
            if (c.onDevice) speech?.use(l, m.ifEmpty { null })
            if (!canStart(c)) { say(open.dir, UiNotice(if (c.onDevice) UiText.OD_MODELS_MISSING else UiText.TRANSCRIPTION_UNAVAILABLE)); return@launch }
            val cost = cost(p, c)
            val b = budget()
            if (b.refuses(cost)) { say(open.dir, b.overNotice(cost!!)); return@launch }
            _state.value = SubtitleTranscribeUi(open.dir)
            follow(r, t, open.dir, t.enqueue(r, open.dir, p, l, how, b.limitTokens, cost?.highTokens ?: 0, m))
        }
    }

    /** The default way [lang] is heard here (free first) — what the Quick card starts on. */
    fun defaultEngine(lang: String): String = engineFor(lang)

    /** The chunk being sent finishes and is kept; the job then pauses. */
    fun pause(job: AiJob) { transcriber?.pause(job.id) }

    /** Sends only the chunks not saved yet. */
    fun resume(job: AiJob): Job? {
        val t = transcriber ?: return null
        val r = runner ?: return null
        t.clearPause(job.id)
        _state.value = SubtitleTranscribeUi(job.project)
        return scope.launch { follow(r, t, job.project, r.enqueue(job)) }
    }

    /** Stops the job; the subtitles do not change (saved chunks stay in the project's cache). */
    fun cancel(job: AiJob): Job? {
        val r = runner ?: return null
        transcriber?.clearPause(job.id)
        return scope.launch { r.cancel(job.id); say(job.project, UiNotice(UiText.SUB_TRANSCRIBE_CANCELLED)) }
    }

    private suspend fun follow(r: AiJobRunner, t: VideoTranscriber, dir: String, id: String) {
        val end = r.jobs.first { list -> list.firstOrNull { it.id == id }?.state?.let { it !in ACTIVE } ?: true }.firstOrNull { it.id == id }
        endNotice(end?.state) { t.resultLines(dir, id) }?.let { (notice, ok) -> say(dir, notice, ok) }
    }

    private fun say(dir: String, notice: UiNotice, ok: Boolean = false): Job? { _state.value = SubtitleTranscribeUi(dir, notice = notice, ok = ok); return null }

    internal companion object {
        /**
         * What the end of a followed job says, and whether it went well: Done with its line count, also for a job that
         * left the list (removed once finished) after writing its result; Cancelled for one that left without a result;
         * nothing for Paused / Failed (the job card says why and offers Resume).
         */
        fun endNotice(state: AiJobState?, resultLines: () -> Int?): Pair<UiNotice, Boolean>? = when (state) {
            AiJobState.DONE -> resultLines()?.let { UiNotice(UiText.SUB_TRANSCRIBE_DONE, "n" to it) to true }
            null -> resultLines()?.let { UiNotice(UiText.SUB_TRANSCRIBE_DONE, "n" to it) to true } ?: (UiNotice(UiText.SUB_TRANSCRIBE_CANCELLED) to false)
            AiJobState.CANCELLED -> UiNotice(UiText.SUB_TRANSCRIBE_CANCELLED) to false
            else -> null
        }

        private val ACTIVE = setOf(AiJobState.QUEUED, AiJobState.RUNNING)
        private val OPEN = ACTIVE + setOf(AiJobState.PAUSED, AiJobState.FAILED)
    }
}
