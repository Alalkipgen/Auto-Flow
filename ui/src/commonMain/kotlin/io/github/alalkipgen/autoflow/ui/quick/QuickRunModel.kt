package io.github.alalkipgen.autoflow.ui.quick

import io.github.alalkipgen.autoflow.core.dubbing.DubRules
import io.github.alalkipgen.autoflow.core.model.QuickRun
import io.github.alalkipgen.autoflow.core.model.QuickRuns
import io.github.alalkipgen.autoflow.core.model.QuickStage
import io.github.alalkipgen.autoflow.core.model.QuickTool
import io.github.alalkipgen.autoflow.core.recap.AiJob
import io.github.alalkipgen.autoflow.core.recap.AiJobState
import io.github.alalkipgen.autoflow.core.recap.VoiceLock
import io.github.alalkipgen.autoflow.core.subtitles.MediaTranscribeRequest
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleDoc
import io.github.alalkipgen.autoflow.ui.dubbing.DubExportModel
import io.github.alalkipgen.autoflow.ui.dubbing.DubScriptModel
import io.github.alalkipgen.autoflow.ui.dubbing.DubVoiceModel
import io.github.alalkipgen.autoflow.ui.i18n.UiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.UiNotice
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.projects.OpenProject
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import io.github.alalkipgen.autoflow.ui.subtitles.SubtitleTranscribeModel
import io.github.alalkipgen.autoflow.ui.subtitles.SubtitleTranslateModel
import io.github.alalkipgen.autoflow.ui.voice.EdgeVoices
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * The Quick run of project [dir]: [running] while it goes by itself; [notice] = why it stopped (Continue goes on from
 * there); [finished] = the run of this tool just ended well (Quick Dub: the video is made).
 */
data class QuickRunUi(val dir: String? = null, val running: Boolean = false, val notice: UiNotice? = null, val finished: QuickTool? = null)

/**
 * Quick Subtitles / Quick Dub: like Quick Recap — one confirm card, one approval, everything else by itself
 * up to the export draft. It drives the project's own steps through their own models (the same jobs, cards and Jobs rows
 * as step by step; nothing new is sent or made): Transcribe ([SubtitleTranscribeModel.startQuick]) → Translate to Burmese
 * ([SubtitleTranslateModel.startQuick]) → the one approval ([QuickStage.REVIEW]: Quick Subtitles = "Looks good — Export",
 * then the run ends and Export opens; Quick Dub = the Dub script's own Approve) → Quick Dub only: Speak
 * ([DubVoiceModel.startQuick]) → the dubbed video ([DubExportModel.start]). The stage is saved in
 * `project.subtitles.quick`, so a run stopped by a paused or failed job, or by closing the app, goes on with Continue; Step by
 * step ends the run and leaves the project as it is. While it goes by itself the run holds the app in the foreground
 * ([QuickPresence.hold]: one foreground job showing the step it is on), so every step starts and goes on with the app in
 * the background or the screen off; where it cannot hold it (Android 12+ refused, the app was already in the background)
 * the run waits before its next step with a notification naming it; a step already running goes on. A run cut off mid-step
 * (the app was killed) goes on from its saved step when its project opens again ([attach]).
 */
class QuickRunModel(
    private val session: ProjectSession,
    val transcribe: SubtitleTranscribeModel?,
    val translate: SubtitleTranslateModel?,
    private val script: DubScriptModel?,
    val voice: DubVoiceModel?,
    private val export: DubExportModel?,
    private val scope: CoroutineScope,
    private val presence: QuickPresence? = null,
    private val language: () -> UiLanguage = { UiLanguage.ENGLISH },
) {
    private val _state = MutableStateFlow(QuickRunUi())
    val state: StateFlow<QuickRunUi> = _state.asStateFlow()
    private var driver: Job? = null
    /** Projects whose run stopped here with a reason (Continue goes on): opening them again does not go on by itself. */
    private val stopped = MutableStateFlow(emptySet<String>())

    fun runOf(open: OpenProject?): QuickRun? = open?.project?.subtitles?.quick

    /** Home offers [tool] only where it can run end to end here: speech heard (device or Gemini), Translate, and for Dub a voice. */
    fun offered(tool: QuickTool): Boolean {
        val t = transcribe ?: return false
        if (!t.aiAvailable && t.onDeviceLanguages.isEmpty()) return false
        if (translate?.available != true) return false
        return tool == QuickTool.SUBTITLES || (voice?.available == true && quickLock() != null)
    }

    /** The confirm card's spoken language (the Transcribe default until a chip is picked). */
    fun language(run: QuickRun): String = run.lang?.takeIf { transcribe?.languages?.contains(it) == true } ?: transcribe?.languages?.firstOrNull().orEmpty()

    /** How [run]'s speech is heard: the card's choice, else free first. */
    fun engine(run: QuickRun): String = run.engine?.takeIf { it != MediaTranscribeRequest.ON_DEVICE || transcribe?.onDeviceOffers(language(run)) == true }
        ?: transcribe?.defaultEngine(language(run)) ?: MediaTranscribeRequest.GEMINI

    /** The on-device speech model picked on [run]'s card where it is still offered (empty = the language's own). */
    fun model(run: QuickRun): String =
        if (engine(run) != MediaTranscribeRequest.ON_DEVICE) "" else transcribe?.offeredModel(language(run), run.model).orEmpty()

    fun setLanguage(lang: String) = edit { it.copy(lang = lang, engine = null, model = null) }
    fun setEngine(engine: String, model: String = "") = edit { it.copy(engine = engine, model = model.ifEmpty { null }) }

    /**
     * The voice Quick Dub starts on when the project has none: the default Burmese voice on this device once it is
     * downloaded (free, offline) — never a choice, My voice included — else the first Burmese Edge voice (free) where
     * Edge is set up, else the first Gemini voice (as the Voice step's default).
     */
    fun quickLock(): VoiceLock? {
        val v = voice ?: return null
        io.github.alalkipgen.autoflow.ui.voice.OnDeviceVoices.installed()?.let { d -> quickDeviceVoice(d) }
            ?.let { return io.github.alalkipgen.autoflow.ui.voice.OnDeviceVoices.lock(it) }
        val edge = EdgeVoices.offered(v.edgeVoices())
        return edge?.voicesFor("my")?.firstOrNull()?.let { VoiceLock(EdgeVoices.PROVIDER, edge.model, it.id, "my") } ?: v.defaultLock()
    }

    /** Why Start cannot run now (shown on the card), or null. */
    fun blocker(open: OpenProject?, run: QuickRun): UiText? {
        val t = transcribe ?: return UiText.TRANSCRIPTION_UNAVAILABLE
        if (open?.project?.subtitles?.video?.hasAudio == false) return UiText.MOVIE_NO_SOUND_TO_TRANSCRIBE
        val onDevice = engine(run) == MediaTranscribeRequest.ON_DEVICE
        if (onDevice && t.speech?.ready != true) return UiText.OD_MODELS_MISSING
        if (!onDevice && !t.aiAvailable) return UiText.V3_SUB_NO_GEMINI
        if (translate?.available != true) return UiText.QUICK_NEEDS_TEXT_AI
        if (run.tool == QuickTool.DUB) {
            if (voice?.available != true) return UiText.TTS_UNAVAILABLE
            if (open?.project?.dubbing?.lock == null && quickLock() == null) return UiText.VA_NO_VOICE
        }
        return null
    }

    /** Step by step: the run ends here; the project, its lines and any job already running stay as they are. */
    fun stepByStep() {
        driver?.cancel()
        val dir = session.open?.dir
        dir?.let { d -> stopped.update { it - d } }
        save(null)
        _state.value = QuickRunUi(dir)
    }

    /** Start on the Quick card — the one confirm. Quick Dub gets its voice now when the project has none. */
    fun start(): Job? {
        val open = session.open ?: return null
        val run = runOf(open)?.takeIf { it.stage == QuickStage.CONFIRM } ?: return null
        if (blocker(open, run) != null) return null
        if (run.tool == QuickTool.DUB && open.project.dubbing?.lock == null) quickLock()?.let { voice?.setLock(it) }
        save(run.copy(stage = QuickStage.TRANSCRIBE, lang = language(run), engine = engine(run)))
        stopped.update { it - open.dir }
        return drive()
    }

    /** Continue after a stop (a paused or failed job, the app closed, the app in the background): goes on from the saved stage. */
    fun proceed(): Job? {
        session.open?.dir?.let { d -> presence?.clearPaused(d); stopped.update { it - d } }
        return drive()
    }

    /**
     * Quick Subtitles' one approval: the lines look right — the run ends and the caller opens Export (the SRT and the
     * burned-in video are made there, as step by step). False when this is not a Quick Subtitles run waiting on it.
     */
    fun approveLines(): Boolean {
        val open = session.open ?: return false
        val run = runOf(open)?.takeIf { it.tool == QuickTool.SUBTITLES && it.stage == QuickStage.REVIEW } ?: return false
        save(QuickRuns.next(run.tool, run.stage)?.let { run.copy(stage = it) })
        _state.value = QuickRunUi(open.dir, finished = QuickTool.SUBTITLES)
        return true
    }

    /**
     * The screen opened: a Quick Dub waiting on the Dub script's Approve listens for it (this sends nothing); a run cut off
     * in a step that goes by itself (the app was killed or closed mid-run, not stopped here with a reason) goes on from
     * that step — its finished steps are not done again.
     */
    fun attach(): Job? {
        val open = session.open ?: return null
        val run = runOf(open) ?: return null
        return when {
            run.tool == QuickTool.DUB && run.stage == QuickStage.REVIEW -> drive()
            QuickRuns.automatic(run.stage) && open.dir !in stopped.value -> drive()
            else -> null
        }
    }

    private fun drive(): Job? {
        val dir = session.open?.dir ?: return null
        if (driver?.isActive == true && _state.value.dir == dir) return driver
        driver?.cancel()
        _state.value = QuickRunUi(dir, running = true)
        return scope.launch {
            try {
                val stop = loop(dir)
                val now = _state.value
                if (now.dir == dir && now.running) _state.value = stop
            } finally {
                presence?.release(dir)
            }
        }.also { driver = it }
    }

    /** Runs the stages from the saved one until the run waits on the user, stops, or ends; returns the state to show. */
    private suspend fun loop(dir: String): QuickRunUi {
        while (true) {
            val open = session.open?.takeIf { it.dir == dir } ?: return QuickRunUi(dir)
            val run = runOf(open) ?: return QuickRunUi(dir)
            val failure: UiNotice? = when (run.stage) {
                QuickStage.CONFIRM -> return QuickRunUi(dir)
                QuickStage.TRANSCRIBE -> {
                    val t = transcribe ?: return stopped(dir, UiNotice(UiText.TRANSCRIPTION_UNAVAILABLE))
                    waitInBackground(open, run, t.jobOf(dir, t.jobs.value))?.let { return it }
                    val ok = step(t.jobOf(dir, t.jobs.value), t.jobs, { t.resume(it) }, { t.startQuick(run.lang, run.engine, model(run)) }) {
                        t.state.value.let { it.dir == dir && it.ok }
                    }
                    if (ok) null else t.state.value.takeIf { it.dir == dir }?.notice ?: UiNotice(UiText.QUICK_STOPPED)
                }
                QuickStage.TRANSLATE -> {
                    val t = translate ?: return stopped(dir, UiNotice(UiText.QUICK_NEEDS_TEXT_AI))
                    waitInBackground(open, run, t.jobOf(dir, t.jobs.value))?.let { return it }
                    val ok = step(t.jobOf(dir, t.jobs.value), t.jobs, { t.resume(it) }, { t.startQuick() }) {
                        t.state.value.let { it.dir == dir && it.ok }
                    }
                    if (ok) null else t.state.value.takeIf { it.dir == dir }?.notice ?: UiNotice(UiText.QUICK_STOPPED)
                }
                QuickStage.REVIEW -> {
                    if (run.tool == QuickTool.SUBTITLES) return QuickRunUi(dir) // waits on "Looks good — Export"
                    val s = script ?: return stopped(dir, UiNotice(UiText.QUICK_STOPPED))
                    presence?.release(dir) // waits on the user: nothing to hold the app for
                    s.open()
                    // Waits (sending nothing) for the Dub script's Approve, another project, or the run ended / moved.
                    combine(session.state, s.state) { o, st -> o to st }.first { (o, st) ->
                        o?.dir != dir || runOf(o)?.stage != QuickStage.REVIEW || approved(o, st.doc?.takeIf { st.dir == o.dir && st.base == o.project.subtitles?.current })
                    }
                    val now = session.open?.takeIf { it.dir == dir } ?: return QuickRunUi(dir)
                    if (runOf(now)?.stage != QuickStage.REVIEW) continue
                    null
                }
                QuickStage.SPEAK -> {
                    val v = voice ?: return stopped(dir, UiNotice(UiText.TTS_UNAVAILABLE))
                    waitInBackground(open, run, v.jobOf(dir, v.jobs.value))?.let { return it }
                    val ok = step(v.jobOf(dir, v.jobs.value), v.jobs, { v.resume(it) }, { v.startQuick() }) {
                        v.state.value.let { it.dir == dir && it.ok }
                    }
                    if (ok) null else v.state.value.takeIf { it.dir == dir }?.notice ?: UiNotice(UiText.QUICK_STOPPED)
                }
                QuickStage.EXPORT -> {
                    val e = export ?: return stopped(dir, UiNotice(UiText.V3_DUB_CANNOT_MAKE))
                    val doc = currentDoc(dir) ?: return stopped(dir, UiNotice(UiText.DUB_LOCK_NOT_APPROVED))
                    if (e.done() == null && !e.state.value.busy) waitInBackground(open, run, null)?.let { return it }
                    if (e.done() == null) e.start(doc)?.join()
                    if (e.done() != null) null else e.state.value.takeIf { it.dir == dir }?.notice ?: UiNotice(UiText.QUICK_STOPPED)
                }
            }
            if (failure != null) return stopped(dir, failure)
            val now = session.open?.takeIf { it.dir == dir } ?: return QuickRunUi(dir)
            val current = runOf(now)?.takeIf { it.stage == run.stage } ?: continue // moved or ended meanwhile
            val next = QuickRuns.next(current.tool, current.stage)
            save(next?.let { current.copy(stage = it) })
            if (next == null) return QuickRunUi(dir, finished = current.tool)
        }
    }

    /**
     * One automatic stage: an open job of it is waited on (running) or resumed (paused / failed), else [begin] starts it;
     * then [ok] says whether it ended well. A job that ends while nobody follows it counts when it is Done; one that left
     * the list (removed once finished) counts when its tool says it went well.
     */
    private suspend fun step(job: AiJob?, jobs: StateFlow<List<AiJob>>, resume: (AiJob) -> Job?, begin: () -> Job?, ok: () -> Boolean): Boolean =
        followStage(job, jobs, resume, begin, ok)

    /**
     * Before [run]'s stage starts its work: with the app in the background (Android 12+ would refuse the work's
     * foreground start) the run waits here — the notification names the step, a tap opens the project, Continue goes on.
     * Null = go on: the app is on screen, or the stage's [job] is already queued, running (it keeps going) or done.
     */
    private fun waitInBackground(open: OpenProject, run: QuickRun, job: AiJob?): QuickRunUi? {
        val p = presence ?: return null
        if (hold(p, open, run)) return null
        if (job != null && job.state in setOf(AiJobState.QUEUED, AiJobState.RUNNING, AiJobState.DONE)) return null
        if (!p.inBackground()) return null
        val lang = language()
        val step = UiNotice(stepName(run.stage), "ai" to (translate?.service ?: io.github.alalkipgen.autoflow.ai.registry.Engine.GEMINI.label))
        p.notifyPaused(open.dir, UiText.QUICK_PAUSED_TITLE.text(lang, "tool" to quickTitle(run.tool).text(lang), "project" to open.project.name),
            UiText.QUICK_PAUSED_NOTIFICATION.text(lang, "step" to step.text(lang)))
        return stopped(open.dir, UiNotice(UiText.QUICK_PAUSED_BACKGROUND, "step" to step))
    }

    /** Holds the app in the foreground for [run]'s step, its progress saying which step of how many; true = held. */
    private fun hold(p: QuickPresence, open: OpenProject, run: QuickRun): Boolean {
        val lang = language()
        val (k, n) = QuickRuns.place(run.tool, run.stage)
        val step = UiNotice(stepName(run.stage), "ai" to (translate?.service ?: io.github.alalkipgen.autoflow.ai.registry.Engine.GEMINI.label))
        return p.hold(open.dir, UiText.QUICK_RUNNING_TITLE.text(lang, "tool" to quickTitle(run.tool).text(lang), "project" to open.project.name),
            UiText.QUICK_RUNNING_NOTIFICATION.text(lang, "k" to k, "n" to n, "step" to step.text(lang)))
    }

    private fun approved(open: OpenProject, doc: SubtitleDoc?): Boolean = DubRules.isApproved(open.project.dubbing, doc)

    /** The Dub script's current lines of [dir] (as the Script step reads them). */
    private fun currentDoc(dir: String): SubtitleDoc? {
        val s = script ?: return null
        s.open()
        val st = s.state.value
        return st.doc?.takeIf { st.dir == dir && st.base == session.open?.project?.subtitles?.current }
    }

    private fun stopped(dir: String, notice: UiNotice): QuickRunUi {
        stopped.update { it + dir }
        return QuickRunUi(dir, notice = notice)
    }

    /** The step a background wait names (the confirm card's step names). */
    private fun stepName(stage: QuickStage): UiText = when (stage) {
        QuickStage.TRANSCRIBE -> UiText.QUICK_STEP_TRANSCRIBE
        QuickStage.TRANSLATE -> UiText.QUICK_STEP_TRANSLATE
        QuickStage.SPEAK -> UiText.QUICK_STEP_VOICE
        else -> UiText.QUICK_PAUSED_VIDEO
    }

    private fun edit(f: (QuickRun) -> QuickRun) {
        val run = runOf(session.open)?.takeIf { it.stage == QuickStage.CONFIRM } ?: return
        save(f(run))
    }

    private fun save(run: QuickRun?) {
        val open = session.open ?: return
        session.update(open.dir, open.project.id) { p -> p.copy(subtitles = p.subtitles?.copy(quick = run)) }
    }
}

/** [QuickRunModel]'s one automatic stage (see its `step`); top level so a test can follow a job that leaves the list. */
internal suspend fun followStage(job: AiJob?, jobs: StateFlow<List<AiJob>>, resume: (AiJob) -> Job?, begin: () -> Job?, ok: () -> Boolean): Boolean = when {
    job == null -> { begin()?.join(); ok() }
    job.state == AiJobState.QUEUED || job.state == AiJobState.RUNNING -> jobs.first { l ->
        l.firstOrNull { it.id == job.id }?.state.let { it == null || (it != AiJobState.QUEUED && it != AiJobState.RUNNING) }
    }.firstOrNull { it.id == job.id }.let { end -> if (end == null) ok() else end.state == AiJobState.DONE }
    else -> { resume(job)?.join(); ok() }
}

/** The on-device voice a Quick run may start on: the default one, once downloaded; never a choice (null then). */
internal fun quickDeviceVoice(d: io.github.alalkipgen.autoflow.ui.ondevice.VoicesOnDevice): io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModel? =
    d.choices().firstOrNull { it.gate["my"] == io.github.alalkipgen.autoflow.core.ondevice.OnDeviceOffer.DEFAULT && d.readyFor(it.id) }
