package io.github.alalkipgen.autoflow.ui.dubbing

import io.github.alalkipgen.autoflow.ai.usage.DubLengthEstimate
import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.config.ToolsConfig
import io.github.alalkipgen.autoflow.core.dubbing.DubBlock
import io.github.alalkipgen.autoflow.core.dubbing.DubRules
import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.core.model.DubbingTool
import io.github.alalkipgen.autoflow.core.subtitles.Edit
import io.github.alalkipgen.autoflow.core.subtitles.EditRefusal
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleDoc
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleOps
import io.github.alalkipgen.autoflow.ui.i18n.UiNotice
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.projects.OpenProject
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import io.github.alalkipgen.autoflow.ui.subtitles.SubtitleEditorModel
import io.github.alalkipgen.autoflow.ui.subtitles.SubtitleVersions
import kotlin.time.Clock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** One Dub script row: number, times, slot, subtitle text and the spoken line. */
data class DubScriptRow(val n: Int, val id: String, val startMs: Long, val endMs: Long, val slotMs: Long,
    val textMy: String, val spoken: String, val own: Boolean, val speaker: String? = null,
    val speakerConfidence: io.github.alalkipgen.autoflow.core.subtitles.SpeakerConfidence? = null,
    /** The line's voice offset (ms; 0 = at its time). */
    val voiceOffsetMs: Long = 0)

/**
 * [dir]'s current `st` as Dub script rows; [notice] is the last result line. [undo] / [redo]: the times of each line
 * before / after the timing edits made here (newest last), for Undo and Redo.
 */
data class DubScriptUi(val dir: String? = null, val base: io.github.alalkipgen.autoflow.core.model.ArtifactId? = null, val doc: SubtitleDoc? = null,
    val notice: UiNotice? = null, val ok: Boolean = false, val undo: List<SubtitleDoc> = emptyList(), val redo: List<SubtitleDoc> = emptyList())

/** What the five steps show for the open project; the gates are `DubRules` (`:core`), the UI only says them. */
data class DubGates(val video: DubBlock?, val script: DubBlock?, val voice: DubBlock?, val notTranslated: Int, val approved: Boolean)

/**
 * The Dub script step. Every change is a new immutable `st` version through [SubtitleVersions], whose
 * same `project.json` write clears the approval when the spoken lines changed; Approve stores `DubRules.approve`.
 */
class DubScriptModel(private val session: ProjectSession, private val fs: FileSystem, private val config: ToolsConfig = ToolsConfig(),
    private val clock: Clock = Clock.System,
    /** The length card's phone notes and budget line (Settings → AI), the cost rates of its tokens and the Gemini voices' price. */
    private val phone: Boolean = !io.github.alalkipgen.autoflow.ui.components.PointerFirst,
    private val budget: () -> io.github.alalkipgen.autoflow.core.recap.RunBudget = { io.github.alalkipgen.autoflow.core.recap.RunBudget() },
    private val rates: io.github.alalkipgen.autoflow.ai.usage.CostRates = io.github.alalkipgen.autoflow.ai.usage.CostRates(),
    private val voiceRate: io.github.alalkipgen.autoflow.ai.usage.PriceRate? = null) {
    private val versions = SubtitleVersions(session, fs, clock)
    /** One step of Dub line timing's − / + and Move line (`subtitles.nudgeMs`, as in Subtitles). */
    val nudgeMs: Long get() = config.subtitles.nudgeMs
    private val _state = MutableStateFlow(DubScriptUi())
    val state: StateFlow<DubScriptUi> = _state.asStateFlow()
    /**
     * The length limit of the open project's video in minutes: with the owner's consent when the length card can
     * still give it (so a video over a set `customMaxMs` says that limit), else as it is now.
     */
    val maxMinutes: Long get() = session.open?.project.let { p ->
        val video = p?.subtitles?.video
        val now = DubRules.limitMs(p?.dubbing, video, config.dubbing)
        if (video == null || p.let(::asks)) now else DubRules.limitMs(DubRules.consent(p.dubbing ?: DubbingTool(), video), video, config.dubbing)
    } / 60_000

    /** [p]'s video is over the limit without consent, and consent would let it through. */
    private fun asks(p: io.github.alalkipgen.autoflow.core.model.Project): Boolean {
        val video = p.subtitles?.video ?: return false
        val tool = p.dubbing ?: DubbingTool()
        return DubRules.tooLong(video.durationMs, DubRules.limitMs(tool, video, config.dubbing)) &&
            !DubRules.tooLong(video.durationMs, DubRules.limitMs(DubRules.consent(tool, video), video, config.dubbing))
    }

    /**
     * The length card for the open project's video when it is over the limit without the owner's consent (a video
     * replaced, or a project from before the card) and consent would let it through; null = not needed or not enough.
     */
    fun lengthAsk(): DubLengthAsk? {
        val open = session.open ?: return null
        val video = open.project.subtitles?.video ?: return null
        val tool = open.project.dubbing ?: DubbingTool()
        if (!asks(open.project)) return null
        val free = runCatching { fs.freeBytes(open.dir) }.getOrNull()
        return DubLengthAsk.of(video.durationMs, video.sizeBytes, free, phone, open.project.subtitles?.quick != null, budget(), rates,
            removeVoices = tool.original.mode == io.github.alalkipgen.autoflow.core.model.DubOriginal.REMOVE, copied = true, voiceRate = voiceRate)
    }

    /** The length card's Continue: the owner's consent for this video is saved and the steps open. */
    fun agreeLength(): Boolean {
        val open = session.open ?: return false
        val ask = lengthAsk() ?: return false
        if (!ask.canContinue) return false
        val video = open.project.subtitles?.video ?: return false
        return session.update(open.dir, open.project.id) { it.copy(dubbing = DubRules.consent(it.dubbing ?: DubbingTool(), video)) } is CoreResult.Ok
    }

    /**
     * After Transcribe: the length card again when the open project's real lines make its agreed dub more than 25 %
     * dearer than the card the owner agreed to (with Gemini voices unless an Edge voice is chosen); null = not due.
     */
    fun linesAsk(): DubLengthAsk? {
        val open = session.open ?: return null
        val video = open.project.subtitles?.video ?: return null
        val tool = open.project.dubbing ?: return null
        if (tool.lengthOk != DubRules.videoKey(video) || !DubRules.tooLong(video.durationMs, config.dubbing.maxSourceMs)) return null
        val s = _state.value
        val lines = s.doc?.takeIf { s.dir == open.dir && s.base == open.project.subtitles?.current }?.cues?.size ?: return null
        val quick = open.project.subtitles?.quick != null
        val removeVoices = tool.original.mode == io.github.alalkipgen.autoflow.core.model.DubOriginal.REMOVE
        val agreed = DubLengthAsk.of(video.durationMs, video.sizeBytes, null, phone, quick, budget(), rates, removeVoices, copied = true,
            lines = tool.lengthLines, voiceRate = voiceRate)
        val free = runCatching { fs.freeBytes(open.dir) }.getOrNull()
        val now = DubLengthAsk.of(video.durationMs, video.sizeBytes, free, phone, quick, budget(), rates, removeVoices, copied = true, lines = lines,
            voiceRate = voiceRate)
        val edge = tool.lock?.provider == "edge"
        val dearer = if (edge) DubLengthEstimate.asksAgain(agreed.edge, now.edge) else DubLengthEstimate.asksAgain(agreed.gemini, now.gemini)
        return now.takeIf { dearer }
    }

    /** The second length card's Continue: the line count is saved as agreed, so the card is due again only past it. */
    fun agreeLines(): Boolean {
        val open = session.open ?: return false
        val ask = linesAsk() ?: return false
        if (!ask.canContinue) return false
        val lines = _state.value.doc?.cues?.size ?: return false
        return session.update(open.dir, open.project.id) { it.copy(dubbing = (it.dubbing ?: DubbingTool()).copy(lengthLines = lines)) } is CoreResult.Ok
    }

    /** Reads the current `st` of the open Dubbing project (again only when the pointer moved). */
    fun open() {
        val open = session.open ?: return
        val current = open.project.subtitles?.current
        val known = _state.value
        if (known.dir == open.dir && known.base == current && (current == null || known.doc != null)) return
        val doc = current?.let { versions.read(open.dir, it) }
        _state.value = DubScriptUi(open.dir, current, doc, notice = if (current != null && doc == null) UiNotice(UiText.SUB_DOC_UNREADABLE) else null)
    }

    /** The open project's length limit now (0 = none). */
    fun limitMs(open: OpenProject?): Long = DubRules.limitMs(open?.project?.dubbing, open?.project?.subtitles?.video, config.dubbing)

    fun gates(open: OpenProject?, doc: SubtitleDoc?): DubGates {
        val video = open?.project?.subtitles?.video
        val max = limitMs(open)
        val videoBlock = when {
            video == null -> DubBlock.NO_VIDEO
            DubRules.tooLong(video.durationMs, max) -> DubBlock.TOO_LONG
            else -> null
        }
        val script = DubRules.canOpenScript(video?.durationMs, max, doc)
        return DubGates(videoBlock, script, DubRules.canSpeak(video?.durationMs, max, open?.project?.dubbing, doc),
            doc?.let { DubRules.notTranslated(it).size } ?: 0, DubRules.isApproved(open?.project?.dubbing, doc))
    }

    fun rows(open: OpenProject?, doc: SubtitleDoc): List<DubScriptRow> {
        val slots = DubRules.places(open?.project?.dubbing, doc, open?.project?.subtitles?.video?.durationMs ?: 0, config.dubbing.minGapMs).map { it.slotMs }
        return doc.cues.mapIndexed { i, c ->
            DubScriptRow(i + 1, c.id, c.startMs, c.endMs, slots[i], c.textMy?.trim().orEmpty(), DubRules.spoken(c), c.spokenMy != null,
                c.speaker, io.github.alalkipgen.autoflow.core.dubbing.DubSpeakers.confidence(c), DubRules.voiceOffset(open?.project?.dubbing, c))
        }
    }

    /**
     * A new `st` version saved elsewhere (a speaker edit) shown at once, so the Dub script neither blinks nor loses
     * its place (scroll, filters, an open dialog) while [open] would read it again.
     */
    fun adopt(dir: String, base: io.github.alalkipgen.autoflow.core.model.ArtifactId, doc: SubtitleDoc) {
        if (session.open?.dir != dir || session.open?.project?.subtitles?.current != base) return
        val known = _state.value.takeIf { it.dir == dir }
        _state.value = DubScriptUi(dir, base, doc, known?.notice, known?.ok ?: false, known?.undo.orEmpty(), known?.redo.orEmpty())
    }

    /** Sets line [id]'s spoken line (blank or equal to the subtitle text = follow it); unchanged text saves nothing. */
    fun setSpoken(id: String, text: String): Boolean = setSpoken(mapOf(id to text), UiNotice(UiText.DUB_LINE_SAVED))

    /** Several spoken lines at once (Shorten's chosen lines): one new `st` version, then [notice]. */
    fun setSpoken(changes: Map<String, String>, notice: UiNotice): Boolean {
        val (open, doc) = current() ?: return false
        val next = changes.entries.fold(doc) { d, (id, text) -> DubRules.setSpoken(d, id, text) }
        if (next == doc) return true
        return when (val r = versions.save(open.dir, next)) {
            is CoreResult.Ok -> true.also {
                val known = _state.value
                _state.value = DubScriptUi(open.dir, session.open?.project?.subtitles?.current, r.value.second, notice, ok = true, known.undo, known.redo)
            }
            is CoreResult.Err -> false.also { say(UiNotice(UiText.RESULT_DETAIL, "detail" to r.error.message)) }
        }
    }

    /**
     * Line [id]'s start and end (the ⋯ menu's times): a new `st` version that keeps the approval and the takes; a time
     * before 0:00 or an end not after the start is refused and says why.
     */
    fun setTimes(id: String, startMs: Long, endMs: Long): Boolean =
        retime(UiNotice(UiText.DUB_TIMES_SAVED)) { SubtitleOps.setTimes(it, id, startMs, endMs) }

    /** The typed Start and End of line [id] (`m:ss.t`); a text that is not a time says so and changes nothing. */
    fun setTimes(id: String, start: String, end: String): Boolean {
        val a = io.github.alalkipgen.autoflow.core.subtitles.TimeText.parse(start)
        val b = io.github.alalkipgen.autoflow.core.subtitles.TimeText.parse(end)
        if (a == null || b == null) return false.also { say(UiNotice(UiText.SUB_TIME_FORMAT)) }
        return setTimes(id, a, b)
    }

    /** Line [id] earlier ([deltaMs] < 0) or later, start and end together. */
    fun nudge(id: String, deltaMs: Long): Boolean = retime(UiNotice(UiText.DUB_TIMES_SAVED)) { doc ->
        doc.cues.firstOrNull { it.id == id }?.let { SubtitleOps.setTimes(doc, id, it.startMs + deltaMs, it.endMs + deltaMs) }
            ?: Edit.Refused(EditRefusal.NoSuchLine)
    }

    /** Every line, or [fromId] and the lines after it, by [deltaMs] (`SubtitleOps.shift`). */
    fun shift(deltaMs: Long, fromId: String? = null): Boolean {
        val doc = current()?.second ?: return false
        val moved = doc.cues.size - (fromId?.let { id -> doc.cues.indexOfFirst { it.id == id } } ?: 0)
        return retime(UiNotice(UiText.SUB_SHIFTED, "lines" to moved, "s" to deltaMs / 1000.0)) { SubtitleOps.shift(it, deltaMs, fromId) }
    }

    /**
     * Line [id]'s voice offset ([DubRules.withVoiceOffset]: held to −1000…+2000 ms, 0 = Reset), saved in `project.json`.
     * The line, its approval and its takes stay; the mix, the preview and the fit chips follow it.
     */
    fun setVoiceOffset(id: String, ms: Long): Boolean {
        val open = session.open ?: return false
        if (_state.value.doc?.cues?.any { it.id == id } != true) return false
        return when (val r = session.update(open.dir, open.project.id) { it.copy(dubbing = DubRules.withVoiceOffset(it.dubbing ?: DubbingTool(), id, ms)) }) {
            is CoreResult.Ok -> true.also { say(UiNotice(UiText.DUB_VOICE_OFFSET_SAVED), ok = true) }
            is CoreResult.Err -> false.also { say(UiNotice(UiText.RESULT_DETAIL, "detail" to r.error.message)) }
        }
    }

    /** Undo the last timing edit made here: the lines get their times back (their text stays as it is now). */
    fun undoTiming(): Boolean = step(back = true)

    fun redoTiming(): Boolean = step(back = false)

    private fun step(back: Boolean): Boolean {
        val (_, doc) = current() ?: return false
        val s = _state.value
        val to = (if (back) s.undo else s.redo).lastOrNull() ?: return false
        val next = timesOf(doc, to)
        val (undo, redo) = if (back) s.undo.dropLast(1) to s.redo + doc else s.undo + doc to s.redo.dropLast(1)
        return save(next, null, undo, redo)
    }

    /** [doc] with each line's times from [from] (lines only in one of them as they are), in time order. */
    private fun timesOf(doc: SubtitleDoc, from: SubtitleDoc): SubtitleDoc {
        val times = from.cues.associate { it.id to (it.startMs to it.endMs) }
        return SubtitleOps.sort(doc.copy(cues = doc.cues.map { c -> times[c.id]?.let { (a, b) -> c.copy(startMs = a, endMs = b) } ?: c }))
    }

    private fun retime(notice: UiNotice, op: (SubtitleDoc) -> Edit): Boolean {
        val (_, doc) = current() ?: return false
        return when (val e = op(doc)) {
            is Edit.Refused -> false.also { say(SubtitleEditorModel.explain(e.reason)) }
            is Edit.Done -> e.doc == doc || save(e.doc, notice, _state.value.undo + doc, emptyList())
        }
    }

    private fun save(next: SubtitleDoc, notice: UiNotice?, undo: List<SubtitleDoc>, redo: List<SubtitleDoc>): Boolean {
        val open = session.open ?: return false
        return when (val r = versions.save(open.dir, next)) {
            is CoreResult.Ok -> true.also {
                _state.value = DubScriptUi(open.dir, session.open?.project?.subtitles?.current, r.value.second, notice, ok = notice != null,
                    undo.takeLast(UNDO_STEPS), redo)
            }
            is CoreResult.Err -> false.also { say(UiNotice(UiText.RESULT_DETAIL, "detail" to r.error.message)) }
        }
    }

    /** "Use the subtitle text": the line follows `textMy` again. */
    fun useSubtitle(id: String): Boolean = setSpoken(id, "")

    /** Approve the dub script (`DUB_APPROVE`): refused by `DubRules` unless the script is open. */
    fun approve(): Boolean {
        val (open, doc) = current() ?: return false
        val video = open.project.subtitles?.video
        val at = clock.now().toEpochMilliseconds()
        val limit = DubRules.limitMs(open.project.dubbing, video, config.dubbing)
        linesAsk()?.let { say(UiNotice(UiText.DUB_LENGTH_AGAIN, "lines" to doc.cues.size)); return false }
        if (DubRules.approve(open.project.dubbing ?: DubbingTool(), video?.durationMs, limit, doc, at) == null) return false
        val r = session.update(open.dir, open.project.id) { p ->
            val d = p.dubbing ?: DubbingTool()
            p.copy(dubbing = DubRules.approve(d, p.subtitles?.video?.durationMs, DubRules.limitMs(d, p.subtitles?.video, config.dubbing), doc, at) ?: d)
        }
        return when (r) {
            is CoreResult.Ok -> DubRules.isApproved(r.value.dubbing, doc).also { if (it) say(UiNotice(UiText.DUB_APPROVED), ok = true) }
            is CoreResult.Err -> false.also { say(UiNotice(UiText.RESULT_DETAIL, "detail" to r.error.message)) }
        }
    }

    /** The open project and its current `st`, only when this state is about exactly that version. */
    private fun current(): Pair<OpenProject, SubtitleDoc>? {
        open()
        val open = session.open ?: return null
        val s = _state.value
        return if (s.dir == open.dir && s.base == open.project.subtitles?.current && s.doc != null) open to s.doc else null
    }

    private fun say(notice: UiNotice, ok: Boolean = false) { _state.value = _state.value.copy(notice = notice, ok = ok) }

    private companion object {
        /** Timing edits Undo can go back. */
        const val UNDO_STEPS = 50
    }
}
