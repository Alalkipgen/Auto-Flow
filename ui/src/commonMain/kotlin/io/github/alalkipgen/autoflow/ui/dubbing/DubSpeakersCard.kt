package io.github.alalkipgen.autoflow.ui.dubbing

import io.github.alalkipgen.autoflow.ui.jobs.overNotice
import io.github.alalkipgen.autoflow.ui.jobs.refuses
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.sp
import io.github.alalkipgen.autoflow.ai.usage.CostEstimate
import io.github.alalkipgen.autoflow.core.dubbing.DubSpeakers
import io.github.alalkipgen.autoflow.core.library.VoiceCards
import io.github.alalkipgen.autoflow.core.voice.VoiceTakes
import io.github.alalkipgen.autoflow.core.model.CastAge
import io.github.alalkipgen.autoflow.core.model.CastGender
import io.github.alalkipgen.autoflow.core.model.DubSpeaker
import io.github.alalkipgen.autoflow.core.recap.AiJob
import io.github.alalkipgen.autoflow.core.recap.AiJobKind
import io.github.alalkipgen.autoflow.core.recap.AiJobRunner
import io.github.alalkipgen.autoflow.core.recap.AiJobState
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleDoc
import io.github.alalkipgen.autoflow.ui.components.*
import io.github.alalkipgen.autoflow.ui.i18n.*
import io.github.alalkipgen.autoflow.ui.icons.AfIcons
import io.github.alalkipgen.autoflow.ui.jobs.ToolAiJobCard
import io.github.alalkipgen.autoflow.ui.projects.OpenProject
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import io.github.alalkipgen.autoflow.ui.quality.grouped
import io.github.alalkipgen.autoflow.ui.theme.AutoFlowColors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** The Speakers card's state of project [dir]: the confirm card ([confirm] + its cost range) or the last notice. */
data class DubSpeakersUi(val dir: String? = null, val confirm: DubSpeakerRequest? = null, val estimate: CostEstimate? = null,
    val notice: UiNotice? = null, val ok: Boolean = false)

/** What the card says now: speakers in `dubbing.speakers`, lines whose speaker needs the user, lines Find speakers would ask about. */
data class DubSpeakersSummary(val speakers: Int, val toCheck: Int, val asked: Int)

/**
 * Find speakers (no flag): the confirm card with the cost range (nothing is sent without Start), then
 * a resumable DUB_SPEAKERS job on the app's runner ([DubSpeakerJob]). Its answers are suggestions only: the user confirms
 * each speaker.
 */
class DubSpeakersModel(
    private val session: ProjectSession,
    private val job: DubSpeakerJob?,
    private val runner: AiJobRunner?,
    private val scope: CoroutineScope,
    /** For the user's edits: each is a new `st` version and / or the speakers list, in one `project.json` write. */
    private val fs: io.github.alalkipgen.autoflow.core.io.FileSystem? = null,
    private val clock: kotlin.time.Clock = kotlin.time.Clock.System,
    /** Shown a line edit's new version at once ([DubScriptModel.adopt]). */
    private val script: DubScriptModel? = null,
    /** The Library's voice cards; null = no cards offered. */
    private val library: io.github.alalkipgen.autoflow.core.library.LibraryStore? = null,
    /** Settings → AI's run budget: Start refuses a run past its cap, and the job pauses before a part that would pass it. */
    private val budget: () -> io.github.alalkipgen.autoflow.core.recap.RunBudget = { io.github.alalkipgen.autoflow.core.recap.RunBudget() },
) {
    private val _state = MutableStateFlow(DubSpeakersUi())
    val state: StateFlow<DubSpeakersUi> = _state.asStateFlow()
    val jobs: StateFlow<List<AiJob>> = runner?.jobs ?: MutableStateFlow(emptyList())
    val available: Boolean get() = job?.available == true && runner != null

    fun jobOf(dir: String?, list: List<AiJob>): AiJob? = list.lastOrNull { it.kind == AiJobKind.DUB_SPEAKERS && it.project == dir && it.state in OPEN }

    fun summary(open: OpenProject?, doc: SubtitleDoc): DubSpeakersSummary {
        val speakers = open?.project?.dubbing?.speakers.orEmpty()
        return DubSpeakersSummary(speakers.size, DubSpeakers.toCheck(doc.cues, speakers).size, DubSpeakerJob.asked(doc).size)
    }

    /** ✨ Find speakers: the confirm card with what would be sent and its cost range; nothing is sent yet. */
    fun ask(): Job? {
        val open = session.open ?: return null
        val t = job?.takeIf { available } ?: return say(open.dir, UiNotice(UiText.DUB_SPEAKERS_UNAVAILABLE))
        if (jobOf(open.dir, jobs.value) != null) return say(open.dir, UiNotice(UiText.JOB_ALREADY_RUNNING))
        when (t.blocker(open.dir)) {
            null -> Unit
            DubSpeakerJob.Blocker.NO_PROJECT -> return say(open.dir, UiNotice(UiText.NO_PROJECT_IS_OPEN))
            DubSpeakerJob.Blocker.NO_VIDEO -> return say(open.dir, UiNotice(UiText.DUB_LOCK_NO_VIDEO))
            DubSpeakerJob.Blocker.NO_SOUND -> return say(open.dir, UiNotice(UiText.DUB_SPEAKERS_NO_SOUND))
            DubSpeakerJob.Blocker.NO_LINES -> return say(open.dir, UiNotice(UiText.DUB_SPEAKERS_NO_LINES))
            DubSpeakerJob.Blocker.ALL_CONFIRMED -> return say(open.dir, UiNotice(UiText.DUB_SPEAKERS_ALL_CONFIRMED), ok = true)
        }
        val request = t.plan(open.dir) ?: return say(open.dir, UiNotice(UiText.DUB_SPEAKERS_NO_LINES))
        _state.value = DubSpeakersUi(open.dir, confirm = request, estimate = t.estimate(request))
        return null
    }

    fun dismiss() { _state.value = DubSpeakersUi(_state.value.dir) }

    fun start(): Job? {
        val s = _state.value
        val c = s.confirm ?: return null
        val dir = s.dir ?: return null
        val t = job ?: return null
        val r = runner ?: return null
        val cost = s.estimate ?: t.estimate(c)
        val b = budget()
        if (b.refuses(cost)) { _state.value = DubSpeakersUi(dir, notice = b.overNotice(cost)); return null }
        _state.value = DubSpeakersUi(dir)
        return scope.launch { follow(r, dir, t.enqueue(r, dir, c, b.limitTokens, cost.highTokens)) }
    }

    /** Sends only the parts not saved yet. */
    fun resume(job: AiJob): Job? {
        val r = runner ?: return null
        _state.value = DubSpeakersUi(job.project)
        return scope.launch { follow(r, job.project, r.enqueue(job)) }
    }

    /** Stops the job; nothing joins the project. */
    fun cancel(job: AiJob): Job? {
        val r = runner ?: return null
        return scope.launch { r.cancel(job.id); say(job.project, UiNotice(UiText.DUB_SPEAKERS_CANCELLED)) }
    }

    /** The open project's speakers in id order. */
    fun speakers(open: OpenProject?): List<DubSpeaker> = DubSpeakers.sorted(open?.project?.dubbing?.speakers.orEmpty())

    /** Line [cue] is said by [speaker] (null = nobody): the user's choice, confirmed. */
    fun assign(cue: String, speaker: String?): Boolean = edit { d, s -> d.line(cue) { DubSpeakers.assign(it, speaker) } to s }

    /** Line [cue]'s suggestion is right (unsure → nobody). */
    fun confirmLine(cue: String): Boolean = edit { d, s -> d.line(cue) { DubSpeakers.confirm(it) } to s }

    /** Splits line [cue] off to a new speaker (the user's, confirmed); its id, or null when nothing was saved. */
    fun newSpeakerFor(cue: String): String? {
        var id: String? = null
        val ok = edit { d, s -> DubSpeakers.added(s)?.let { n -> id = n.id; d.line(cue) { DubSpeakers.assign(it, n.id) } to s + n } }
        return id.takeIf { ok }
    }

    fun rename(id: String, name: String): Boolean = speaker(id) { it.copy(nameMy = name.trim()) }
    fun setGender(id: String, gender: CastGender): Boolean = speaker(id) { it.copy(gender = gender) }
    fun setAge(id: String, age: CastAge): Boolean = speaker(id) { it.copy(ageGroup = age) }
    fun confirmSpeaker(id: String): Boolean = speaker(id) { it.copy(confirmed = true) }

    /**
     * Speaker [id] speaks with [lock] (null = the project voice): saved now; Speak uses it (multi-voice dubbing). A
     * style the new voice does not offer (Elder off Edge) is cleared.
     */
    fun setVoice(id: String, lock: io.github.alalkipgen.autoflow.core.recap.VoiceLock?): Boolean = speaker(id) {
        it.copy(voice = lock, tone = it.tone?.takeIf { t -> VoiceTakes.offered(t, lock ?: projectLock()) })
    }

    /** Speaker [id]'s own style (a tap on the chosen one clears it: the project's style again). */
    fun setTone(id: String, tone: String?): Boolean = speaker(id) { sp ->
        sp.copy(tone = tone?.takeIf { it in VoiceTakes.TONES && it != sp.tone && VoiceTakes.offered(it, sp.voice ?: projectLock()) })
    }

    /** Speaker [id]'s speed (`VoiceTakes.SPEEDS`; normal = null). */
    fun setSpeed(id: String, speed: Double?): Boolean = speaker(id) { it.copy(speed = VoiceTakes.speedOrNull(speed)) }

    /** The Library's voice cards, in their order. */
    fun cards(): List<io.github.alalkipgen.autoflow.core.library.SavedVoice> = library?.load()?.voices.orEmpty()

    /** The card speaker [id] came from while it still matches ([VoiceCards.linked]). */
    fun linked(s: DubSpeaker): io.github.alalkipgen.autoflow.core.library.SavedVoice? =
        library?.load()?.let { VoiceCards.linked(it, s) }

    /** Speaker [id] speaks as card [cardId] — its voice, style and speed; the gender stays the user's. */
    fun useCard(id: String, cardId: String): Boolean {
        val card = cards().firstOrNull { it.id == cardId } ?: return false
        val ok = speaker(id) { VoiceCards.apply(card, it) }
        if (ok) session.open?.dir?.let { say(it, UiNotice(UiText.VOICE_CARD_USED, "name" to card.name), ok = true) }
        return ok
    }

    /** Speaker [id]'s voice, style and speed saved in the Library as the card [name] (same name = that card replaced). */
    fun saveCard(id: String, name: String): Boolean {
        val store = library ?: return false
        val open = session.open ?: return false
        val s = speakers(open).firstOrNull { it.id == id } ?: return false
        val lib = store.load()
        val card = VoiceCards.fromSpeaker(lib, name, s, open.project.dubbing)
            ?: return false.also { say(open.dir, UiNotice(UiText.VOICE_CARD_NO_VOICE)) }
        runCatching { store.save(VoiceCards.put(lib, card)) }.onFailure {
            say(open.dir, if (it is io.github.alalkipgen.autoflow.core.library.LibraryDamagedException) UiNotice(UiText.LIBRARY_DAMAGED_NOT_SAVED)
                else UiNotice(UiText.VOICE_CARD_SAVE_FAILED, "detail" to (it.message ?: "")))
            return false
        }
        // The speaker is now that card (its voice made explicit), so the card line shows.
        if (!speaker(id) { VoiceCards.apply(card, it) }) return false.also { say(open.dir, UiNotice(UiText.VOICE_CARD_SAVED_NOT_USED, "name" to card.name)) }
        say(open.dir, UiNotice(UiText.VOICE_CARD_SAVED, "name" to card.name), ok = true)
        return true
    }

    private fun projectLock() = session.open?.project?.dubbing?.lock

    /**
     * Every speaker without a voice whose gender is known gets [SpeakerVoices.byGender], in one write; how many got one
     * (-1 = not saved).
     */
    fun voicesByGender(project: io.github.alalkipgen.autoflow.core.recap.VoiceLock?, edge: io.github.alalkipgen.autoflow.ai.config.EdgeTtsConfig?,
        models: List<String>): Int {
        var n = 0
        val ok = edit { d, s ->
            n = 0
            d to s.map { sp -> if (sp.voice != null) sp else SpeakerVoices.byGender(sp.gender, project, edge, models)?.let { n++; sp.copy(voice = it) } ?: sp }
        }
        return if (ok) n else -1
    }

    /** Every suggested line of [id] confirmed. */
    fun confirmLines(id: String): Boolean = edit { d, s -> DubSpeakers.confirmLines(d, id) to s }

    /** [from] is [into]: its lines move there and it leaves the list ([DubSpeakers.merge]). */
    fun merge(from: String, into: String): Boolean = edit { d, s -> DubSpeakers.merge(d, s, from, into) }

    private fun speaker(id: String, f: (DubSpeaker) -> DubSpeaker): Boolean = edit { d, s -> d to s.map { if (it.id == id) f(it) else it } }

    private fun SubtitleDoc.line(id: String, f: (io.github.alalkipgen.autoflow.core.subtitles.SubtitleCue) -> io.github.alalkipgen.autoflow.core.subtitles.SubtitleCue) =
        copy(cues = cues.map { if (it.id == id) f(it) else it })

    /** One edit of the open project's lines and speakers: a new `st` version only when a line changed; one write. */
    private fun edit(f: (SubtitleDoc, List<DubSpeaker>) -> Pair<SubtitleDoc, List<DubSpeaker>>?): Boolean {
        val fs = fs ?: return false
        val open = session.open ?: return false
        val versions = io.github.alalkipgen.autoflow.ui.subtitles.SubtitleVersions(session, fs, clock)
        val doc = open.project.subtitles?.current?.let { versions.read(open.dir, it) } ?: return false
        val speakers = open.project.dubbing?.speakers.orEmpty()
        val (d, s) = f(doc, speakers) ?: return false
        if (d == doc && s == speakers) return true
        val with: (io.github.alalkipgen.autoflow.core.model.Project) -> io.github.alalkipgen.autoflow.core.model.Project = { p ->
            p.copy(dubbing = (p.dubbing ?: io.github.alalkipgen.autoflow.core.model.DubbingTool()).copy(speakers = DubSpeakers.sorted(s)))
        }
        val r = if (d == doc) session.update(open.dir, open.project.id, with)
            else versions.save(open.dir, d, with).also { if (it is io.github.alalkipgen.autoflow.core.CoreResult.Ok) script?.adopt(open.dir, it.value.first, it.value.second) }
        return when (r) {
            is io.github.alalkipgen.autoflow.core.CoreResult.Ok -> true
            is io.github.alalkipgen.autoflow.core.CoreResult.Err -> false.also { say(open.dir, UiNotice(UiText.RESULT_DETAIL, "detail" to r.error.message)) }
        }
    }

    private suspend fun follow(r: AiJobRunner, dir: String, id: String) {
        val end = r.jobs.first { list -> list.firstOrNull { it.id == id }?.state?.let { it !in ACTIVE } ?: true }.firstOrNull { it.id == id }
        // A job removed from the list as it finished counts as Done when its result is there.
        when (end?.state ?: AiJobState.DONE.takeIf { job?.result(dir, id) != null }) {
            AiJobState.DONE -> when (val found = job?.result(dir, id)) {
                null -> say(dir, UiNotice(UiText.DUB_SPEAKERS_NO_RESULT))
                else -> say(dir, UiNotice(UiText.DUB_SPEAKERS_DONE, "n" to found.speakers, "s" to found.suggested, "u" to found.unsure), ok = true)
            }
            null, AiJobState.CANCELLED -> say(dir, UiNotice(UiText.DUB_SPEAKERS_CANCELLED))
            else -> Unit // PAUSED / FAILED: the card says why and offers Resume
        }
    }

    private fun say(dir: String, notice: UiNotice, ok: Boolean = false): Job? { _state.value = DubSpeakersUi(dir, notice = notice, ok = ok); return null }

    companion object {
        private val ACTIVE = setOf(AiJobState.QUEUED, AiJobState.RUNNING)
        private val OPEN = ACTIVE + setOf(AiJobState.PAUSED, AiJobState.FAILED)
    }
}

/** The Speakers card's model (AppShell provides it; no flag); null hides the card. */
val LocalDubSpeakers = staticCompositionLocalOf<DubSpeakersModel?> { null }

/**
 * The Voice step's Speakers card: "{n} speakers · {m} lines to check" and ✨ Find speakers, which first shows the
 * confirm dialog with the cost range and what is sent; while the job runs its progress, Resume and Cancel. Hidden while
 * [LocalDubSpeakers] is null.
 */
@Composable
internal fun DubSpeakersCard(open: OpenProject?, doc: SubtitleDoc, idle: Boolean, voice: DubVoiceModel? = null) {
    val model = LocalDubSpeakers.current ?: return
    val dir = open?.dir ?: return
    val all by model.state.collectAsState()
    val jobs by model.jobs.collectAsState()
    val job = model.jobOf(dir, jobs)
    val s = all.takeIf { it.dir == dir } ?: DubSpeakersUi()
    val sum = remember(open.project, doc) { model.summary(open, doc) }
    val tile = CardTile(AfIcons.Regular.UsersThree, AutoFlowColors.Purple)
    if (job != null) {
        ToolAiJobCard(job, Modifier.testTag("dub-speakers-job"), tile = tile) {
            val n = maxOf(job.initialItemCount ?: 0, job.items.size)
            val done = n - job.items.size
            val text = when (job.state) {
                AiJobState.PAUSED -> tr(UiText.DUB_SPEAKERS_PAUSED, "done" to done, "n" to n) + (job.error?.let { " $it" } ?: "")
                AiJobState.FAILED -> tr(UiText.DUB_SPEAKERS_STOPPED, "detail" to (job.error ?: ""), "done" to done, "n" to n)
                else -> tr(UiText.DUB_SPEAKERS_PROGRESS, "k" to minOf(done + 1, n), "n" to n)
            }
            if (job.state == AiJobState.FAILED) GlassCallout(AfIcons.Fill.XCircle, My.breakSyllables(text), AutoFlowColors.Failed,
                textModifier = Modifier.testTag("dub-speakers-progress"))
            else AfText(My.breakSyllables(text), Modifier.testTag("dub-speakers-progress"), size = 15.sp)
            WrapRow {
                if (job.state == AiJobState.PAUSED || job.state == AiJobState.FAILED) GlassButton(My.breakSyllables(tr(UiText.V3_RESUME_REMAINING,
                    "n" to job.items.size)), { model.resume(job) }, Modifier.testTag("dub-speakers-resume"), kind = ButtonKind.Primary, icon = AfIcons.Fill.Play)
                GlassButton(My.breakSyllables(tr(UiText.CANCEL)), { model.cancel(job) }, Modifier.testTag("dub-speakers-cancel"), kind = ButtonKind.Danger,
                    icon = AfIcons.Regular.Close)
            }
        }
        return
    }
    TileCard(My.breakSyllables(tr(UiText.DUB_SPEAKERS)), tile, Modifier.testTag("dub-speakers-card")) {
        AfText(My.breakSyllables(if (sum.speakers == 0 && sum.toCheck == 0) tr(UiText.DUB_SPEAKERS_NONE)
            else tr(UiText.DUB_SPEAKERS_SUMMARY, "n" to sum.speakers, "m" to sum.toCheck)), Modifier.testTag("dub-speakers-summary"), size = 14.sp)
        s.notice?.let {
            GlassCallout(if (s.ok) AfIcons.Fill.CheckCircle else AfIcons.Fill.Warn, My.breakSyllables(it.text(LocalUiLanguage.current)),
                if (s.ok) AutoFlowColors.Green else AutoFlowColors.Amber, textModifier = Modifier.testTag("dub-speakers-notice"))
        }
        if (sum.asked > 0) GlassButton(My.breakSyllables(tr(UiText.DUB_SPEAKERS_FIND)), { model.ask() }, Modifier.testTag("dub-speakers-find"),
            enabled = idle && model.available && s.confirm == null, icon = AfIcons.Regular.Spark)
        SpeakerVoicesSection(model, open, voice, idle)
    }
    s.confirm?.let { c -> FindDialog(model, c, s.estimate) }
}

/** The confirm card of ✨ Find speakers: the lines and parts, the cost range, and that only each line's sound is sent. */
@Composable
private fun FindDialog(model: DubSpeakersModel, c: DubSpeakerRequest, e: CostEstimate?) {
    GlassDialog({ model.dismiss() }, AfIcons.Regular.UsersThree, AutoFlowColors.Purple, My.breakSyllables(tr(UiText.DUB_SPEAKERS_FIND)),
        Modifier.testTag("dub-speakers-dialog"), footer = {
            GlassDialogButtons(GlassDialogAction(tr(UiText.CANCEL), { model.dismiss() }, tag = "dub-speakers-dialog-cancel"),
                GlassDialogAction(tr(UiText.START), { model.start() }, ButtonKind.Primary,
                    enabled = !io.github.alalkipgen.autoflow.ui.jobs.overBudget(e), tag = "dub-speakers-start"))
        }) {
        GlassFact(AfIcons.Regular.UsersThree, tr(UiText.DUB_SPEAKERS_ASK, "n" to c.parts.sumOf { it.lines.size }, "known" to c.known.size),
            textModifier = Modifier.testTag("dub-speakers-lines"))
        GlassFact(AfIcons.Regular.Coins, if (e == null) "…" else tr(UiText.COST_RANGE, "lo" to grouped(e.lowTokens), "hi" to grouped(e.highTokens),
            "n" to e.requests), textModifier = Modifier.testTag("dub-speakers-cost"))
        if (e != null && io.github.alalkipgen.autoflow.ui.jobs.overBudget(e)) io.github.alalkipgen.autoflow.ui.jobs.RunBudgetOver(e, "dub-speakers-cost-over")
        io.github.alalkipgen.autoflow.ui.jobs.LastRunFact(model.jobs.collectAsState().value,
            io.github.alalkipgen.autoflow.core.recap.AiJobKind.DUB_SPEAKERS, "dub-speakers-last")
        GlassFact(AfIcons.Regular.Info, tr(UiText.DUB_SPEAKERS_INFO), caption = true, colour = AutoFlowColors.Muted,
            textModifier = Modifier.testTag("dub-speakers-info"))
    }
}
