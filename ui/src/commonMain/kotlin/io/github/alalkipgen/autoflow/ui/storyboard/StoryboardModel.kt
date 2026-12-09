package io.github.alalkipgen.autoflow.ui.storyboard

import io.github.alalkipgen.autoflow.core.lyrics.LyricsLanguage
import io.github.alalkipgen.autoflow.core.model.SceneLang
import io.github.alalkipgen.autoflow.ui.i18n.*
import io.github.alalkipgen.autoflow.core.model.ArtifactId
import io.github.alalkipgen.autoflow.core.model.Project
import io.github.alalkipgen.autoflow.core.model.Shot
import io.github.alalkipgen.autoflow.core.model.ShotSpec
import io.github.alalkipgen.autoflow.core.workflow.Stale
import io.github.alalkipgen.autoflow.ui.input.InputModel
import io.github.alalkipgen.autoflow.ui.media.MediaTools
import io.github.alalkipgen.autoflow.ui.projects.OpenProject
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import kotlin.math.round
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map

/** One storyboard card (DESIGN.md). [tag] is the version, plus "edited" for the user's own text. */
data class StoryCard(
    val number: Int,
    val timecode: String,
    val lyric: String,
    val spec: ShotSpec?,
    val tag: String,
    val approved: Boolean,
    val stale: Boolean,
    /** The shot already has a prompt, reference image or video that a new spec would make stale. */
    val hasDownstream: Boolean,
    /** The most similar other shot ([io.github.alalkipgen.autoflow.core.workflow.RepeatCheck]), a warning only. */
    val similarTo: Int? = null,
)

data class StoryVersion(val id: ArtifactId, val label: String, val current: Boolean)

data class StoryboardUiState(
    val projectName: String? = null,
    val cards: List<StoryCard> = emptyList(),
    val versions: List<StoryVersion> = emptyList(),
    /** "Snap cuts to beat". */
    val snapToBeat: Boolean = false,
    /** The project's scene language (Burmese / English / Both) and the lyrics' own language (shown first). */
    val sceneLang: SceneLang = SceneLang.BURMESE,
    val lyricsLang: SceneLang = SceneLang.BURMESE,
    /** Shots per shown language with no scene yet ("✨ Add … scenes"). */
    val missingScenes: Map<SceneLang, Int> = emptyMap(),
    /** The lyrics changed since this version was made ("Lyrics changed" banner), or null. */
    val lyricsStale: LyricsStale? = null,
    /** The current version's cuts are estimated, not on synced lyric lines. */
    val timingEstimated: Boolean = false,
    /** The story outline from the analysis, one line per section (empty = none). */
    val outline: List<String> = emptyList(),
    /** Shots with no English fields yet ("✨ English prompts"). */
    val missingEnglish: Int = 0,
) {
    val approvedCount: Int get() = cards.count { it.approved }
}

/**
 * What the last "Snap cuts to beat" did: [moved] of the [total] cuts after the first, the song's [bpm] when known —
 * "Cuts snapped to the beat: 7 of 11 moved · about 92 BPM." (V3_SNAP_DONE + V3_SNAP_BPM).
 */
data class SnapSummary(val moved: Int, val total: Int, val bpm: Int?) {
    fun text(language: UiLanguage): String = UiText.V3_SNAP_DONE.text(language, "moved" to moved, "total" to total) +
        (bpm?.let { UiText.V3_SNAP_BPM.text(language, "bpm" to it) } ?: "") + "."
}

/**
 * Storyboard screen logic. State is rebuilt from the open project after every save. Quick actions (approve, edit,
 * switch version) run at once; AI actions go through [jobs]. Nothing runs while a job is busy, because the job saves
 * the project when it ends and would overwrite the change.
 */
class StoryboardModel(
    private val session: ProjectSession,
    private val service: StoryboardService,
    private val jobs: StoryboardJobs,
    media: MediaTools? = null,
) {
    private val beats = BeatFinder(session, media)

    val state: Flow<StoryboardUiState> = session.state.map(::build)
    private val _message = MutableStateFlow<StoryboardResult?>(null)

    /**
     * Result of the last quick action, said in the UI language by the screen ([message]); null = nothing to say.
     * AI job results are in [StoryboardJobs.state].
     */
    val message: StateFlow<StoryboardResult?> = _message.asStateFlow()
    private val _snapped = MutableStateFlow<SnapSummary?>(null)

    /** How many cuts the last "Snap cuts to beat" moved, until the next action; shown in the UI language. */
    val snapped: StateFlow<SnapSummary?> = _snapped.asStateFlow()

    internal val openProject get() = session.open

    fun current(): StoryboardUiState = build(session.open)

    fun approve(number: Int, approved: Boolean = true) = quick { service.approve(number, approved) }
    fun approveAll() = quick { service.approveAll() }
    /** "✎ Write it myself": empty shots with their lyrics, no AI (a new version when one exists). */
    fun writeItMyself() = quick { service.writeItMyself() }
    fun switchVersion(id: ArtifactId) = quick { service.switchVersion(id) }

    /**
     * "♩ Snap cuts to beat": on = find the song's beats (cached after the first time) and move every cut
     * to the nearest beat within ±250 ms; off = the storyboard's own cuts again. Approvals and prompts stay.
     */
    fun setSnapToBeat(on: Boolean): Boolean {
        say(null)
        if (!on) return quick { service.retime(false) }
        val before = session.open?.project?.shots.orEmpty()
        return jobs.run(BEAT_LABEL, notice = UiNotice(UiText.FINDING_BEATS), onDone = { r -> if (r == StoryboardResult.Done) _snapped.value = snapSummary(before) }) {
            when (val found = beats.find()) {
                is BeatFinder.Found.Failed -> StoryboardResult.Failed(found.message, found.notice)
                is BeatFinder.Found.Ok -> retime(true)
            }
        }
    }

    internal fun snapSummary(before: List<Shot>): SnapSummary? {
        val p = session.open?.project ?: return null
        val bpm = session.readBeats()?.bpm?.let { round(it).toInt() }
        val first = p.shots.firstOrNull() ?: return null // no shots: nothing to summarise (never "0 of -1")
        val old = before.associate { it.number to it.startMs }
        val moved = p.shots.count { s -> s.number != first.number && old[s.number]?.let { it != s.startMs } == true }
        return SnapSummary(moved, p.shots.size - 1, bpm)
    }

    /** A new message from an action; it replaces the snap summary too. */
    private fun say(result: StoryboardResult?) {
        _message.value = result?.takeIf { it != StoryboardResult.Done }
        _snapped.value = null
    }

    /** ✎ ပြင်မယ်: saves the edited Burmese scene and English fields of shot [number]. */
    fun edit(number: Int, edit: (ShotSpec) -> ShotSpec) = quick {
        val shot = session.open?.project?.shots?.firstOrNull { it.number == number }
        val spec = shot?.let(service::spec) ?: return@quick StoryboardResult.Failed("Shot $number has no storyboard yet", UiNotice(UiText.STORYBOARD_NO_SCENE))
        val next = edit(spec)
        if (next == spec) StoryboardResult.Done else service.editSpec(number, next)
    }

    /** Shot sheet display toggle MY / EN / Both (no AI, nothing saved): which scenes a Both project shows. */
    val sceneView = MutableStateFlow(SceneLang.BOTH)

    /** "✨ Re-sync": the out-of-date scene of shot [number] written again from the other one (one request). */
    fun resync(number: Int): Boolean {
        say(null)
        return jobs.runGemini(session.open ?: return false, io.github.alalkipgen.autoflow.ui.shell.SHOT_SHEET,
            "Re-syncing shot #${number.toString().padStart(2, '0')}", UiNotice(UiText.SCENE_RESYNCING, "n" to number)) { resyncScene(number) }
    }

    /**
     * "Captions only" ([rewrite] empty, no AI) / "✨ Rewrite affected shots" ([rewrite] = the shots to
     * write again, one request): a new version for the changed lyrics; the current one stays in the list.
     */
    fun applyLyrics(rewrite: Set<Int> = emptySet()): Boolean {
        say(null)
        val open = session.open ?: return false
        if (rewrite.isEmpty()) return jobs.run("Updating the captions", notice = UiNotice(UiText.LYRICS_UPDATING)) { applyLyricsChange() }
        return jobs.runGemini(open, io.github.alalkipgen.autoflow.ui.shell.SHOT_SHEET, "Rewriting ${rewrite.size} shots",
            UiNotice(UiText.LYRICS_REWRITING, "n" to rewrite.size)) { applyLyricsChange(rewrite) }
    }

    /** "✨ English prompt": shot [number], or every shot without English fields (null); one request. */
    fun englishPrompt(number: Int? = null): Boolean {
        say(null)
        return jobs.runGemini(session.open ?: return false, io.github.alalkipgen.autoflow.ui.shell.SHOT_SHEET,
            "Writing English prompts", UiNotice(UiText.WRITING_ENGLISH)) { englishPrompt(number?.let { listOf(it) }) }
    }

    /** "✨ Translate": the missing scene of shot [number] written from the other one (one request). */
    fun translate(number: Int): Boolean {
        say(null)
        return jobs.runGemini(session.open ?: return false, io.github.alalkipgen.autoflow.ui.shell.SHOT_SHEET,
            "Translating shot #${number.toString().padStart(2, '0')}", UiNotice(UiText.SCENE_TRANSLATING, "n" to number)) { translateScene(number) }
    }

    /** "✨ Add … scenes": every empty scene of the shown languages, one request per language. */
    fun addScenes(): Boolean {
        say(null)
        val setting = current().sceneLang
        return jobs.runGemini(session.open ?: return false, io.github.alalkipgen.autoflow.ui.shell.SHOT_SHEET,
            "Adding scenes", UiNotice(UiText.SCENE_ADDING)) { addScenes(setting) }
    }

    /** ↻ ပြန်ထုတ်မယ်: one AI request for shot [number]; [keepScene] keeps the Burmese scene. */
    fun regenerate(number: Int, keepScene: Boolean): Boolean {
        say(null)
        return jobs.runGemini(session.open ?: return false, io.github.alalkipgen.autoflow.ui.shell.SHOT_SHEET,
            regenerateLabel(number), UiNotice(UiText.REGENERATING_SHOT, "n" to number)) { regenerateShot(number, keepScene) }
    }

    /** Regenerate all: a new storyboard version; the current one stays in the version list. */
    fun regenerateAll(): Boolean {
        say(null)
        return jobs.runGemini(session.open ?: return false, io.github.alalkipgen.autoflow.ui.shell.SHOT_SHEET,
            InputModel.GENERATE_LABEL, UiNotice(UiText.GENERATING_STORYBOARD)) { report -> generateAll(report) }
    }

    /**
     * ≈ tokens and requests of shot [number]'s new take, of rewriting the [rewrite] shots for new lyrics, or (neither)
     * of a new version (from the saved outline when [fromOutline]).
     */
    fun cost(number: Int? = null, fromOutline: Boolean = false, rewrite: Set<Int> = emptySet(),
        rates: io.github.alalkipgen.autoflow.ai.usage.CostRates) = service.estimate(number, fromOutline, rewrite, rates)

    /** Save the edited outline (no AI). */
    fun editOutline(lines: List<String>) = quick { service.editOutline(lines) }

    /** "Write shots from the outline": a new version from the saved analysis; one AI request. */
    fun writeFromOutline(): Boolean {
        say(null)
        return jobs.runGemini(session.open ?: return false, io.github.alalkipgen.autoflow.ui.shell.SHOT_SHEET,
            InputModel.GENERATE_LABEL, UiNotice(UiText.GENERATING_STORYBOARD)) { report -> writeFromOutline(report) }
    }

    private fun quick(action: () -> StoryboardResult): Boolean {
        if (jobs.busy) {
            val running = jobs.state.value
            say(StoryboardResult.Failed("Wait for “${running.running}” to finish.", UiNotice(UiText.STORYBOARD_WAIT_FOR_JOB, "job" to (running.notice ?: running.running))))
            return false
        }
        jobs.clearLast()
        val result = action()
        say(result)
        return result == StoryboardResult.Done
    }

    private fun build(open: OpenProject?): StoryboardUiState {
        val p: Project = open?.project ?: return StoryboardUiState()
        val lookup = session.lookup()
        val currentIndex = p.storyboards.indexOf(p.currentStoryboard)
        val versionTag = if (currentIndex >= 0) "v${currentIndex + 1}" else "v?"
        val cards = p.shots.map { shot ->
            val edited = shot.spec?.let { lookup(it) }?.provider == PROVIDER_USER
            StoryCard(
                number = shot.number,
                timecode = timecode(shot),
                lyric = shot.lyricsMy,
                spec = service.spec(shot),
                tag = if (edited) "$versionTag · edited" else versionTag,
                approved = shot.approvals.storyboard,
                stale = Stale.spec(p, shot, lookup),
                hasDownstream = hasDownstream(shot),
            )
        }
        val similar = io.github.alalkipgen.autoflow.core.workflow.RepeatCheck.similar(cards.mapNotNull { c -> c.spec?.let { c.number to it } }.toMap())
        val versions = p.storyboards.mapIndexed { i, id -> StoryVersion(id, "v${i + 1}", id == p.currentStoryboard) }
        val lyrics = session.readLyrics()
        val scene = LyricsLanguage.sceneLang(p.settings.sceneLang, p.currentStoryboard != null, lyrics)
        return StoryboardUiState(p.name, cards.map { it.copy(similarTo = similar[it.number]) }, versions, snapToBeat = p.settings.snapToBeat, sceneLang = scene,
            lyricsLang = LyricsLanguage.detect(lyrics), missingScenes = service.missingScenes(scene), missingEnglish = service.missingEnglish(), lyricsStale = service.lyricsChange(),
            timingEstimated = service.timingEstimated(), outline = service.outline())
    }

    companion object {
        private const val PROVIDER_USER = "user"

        const val BEAT_LABEL = "Finding the beat"

        fun regenerateLabel(number: Int) = "Regenerating shot #${number.toString().padStart(2, '0')}"

        fun timecode(shot: Shot): String =
            "${InputModel.formatDuration(shot.startMs)}–${InputModel.formatDuration(shot.startMs + shot.durationMs)}"

        fun hasDownstream(shot: Shot): Boolean = shot.promptIr != null || shot.refImages.isNotEmpty() || shot.videos.isNotEmpty()
    }
}
