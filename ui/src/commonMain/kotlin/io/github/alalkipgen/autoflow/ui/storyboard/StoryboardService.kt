package io.github.alalkipgen.autoflow.ui.storyboard

import io.github.alalkipgen.autoflow.core.model.SceneText
import io.github.alalkipgen.autoflow.core.model.SceneLang
import io.github.alalkipgen.autoflow.core.lyrics.LyricsLanguage
import io.github.alalkipgen.autoflow.core.lyrics.ShotLyrics
import io.github.alalkipgen.autoflow.core.lyrics.LyricsChange
import io.github.alalkipgen.autoflow.core.lyrics.LyricSync
import io.github.alalkipgen.autoflow.core.lyrics.LyricTimings
import io.github.alalkipgen.autoflow.core.workflow.SyncedSplitter
import io.github.alalkipgen.autoflow.ui.i18n.*
import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.usage.CostEstimate
import io.github.alalkipgen.autoflow.ai.usage.CostRates
import io.github.alalkipgen.autoflow.ai.storyboard.StoryboardBrief
import io.github.alalkipgen.autoflow.ai.storyboard.StoryboardGenerator
import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.model.Artifact
import io.github.alalkipgen.autoflow.core.model.ArtifactId
import io.github.alalkipgen.autoflow.core.model.ArtifactKind
import io.github.alalkipgen.autoflow.core.model.CoreJson
import io.github.alalkipgen.autoflow.core.model.Project
import io.github.alalkipgen.autoflow.core.model.Shot
import io.github.alalkipgen.autoflow.core.model.ShotSpec
import io.github.alalkipgen.autoflow.core.model.SongAnalysis
import io.github.alalkipgen.autoflow.core.model.StoryboardShot
import io.github.alalkipgen.autoflow.core.model.StoryboardVersion
import io.github.alalkipgen.autoflow.core.store.ArtifactStore
import io.github.alalkipgen.autoflow.core.workflow.ApprovalStep
import io.github.alalkipgen.autoflow.core.workflow.BeatSnap
import io.github.alalkipgen.autoflow.core.workflow.Blocker
import io.github.alalkipgen.autoflow.core.workflow.Inputs
import io.github.alalkipgen.autoflow.core.workflow.ShotSplitter
import io.github.alalkipgen.autoflow.core.workflow.WorkflowRules
import io.github.alalkipgen.autoflow.core.recap.AiTimingStage
import io.github.alalkipgen.autoflow.core.recap.timedAiStage
import io.github.alalkipgen.autoflow.ui.projects.OpenProject
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive

/**
 * "Lyrics changed — n lines, m shots affected": [kept] = affected shots that are approved or hand-edited,
 * which "Rewrite affected shots" keeps unless the user picks them.
 */
data class LyricsStale(val lines: Int, val affected: List<Int>, val kept: List<Int>)

/** Outcome of a storyboard action. Nothing in the project changes unless it is [Done] or [KeptEdits]. */
sealed interface StoryboardResult {
    data object Done : StoryboardResult
    /** Saved, except for [shots]: the user changed them while the AI was writing, so their edits stayed. */
    data class KeptEdits(val shots: List<Int>) : StoryboardResult
    data class Blocked(val blockers: List<Blocker>) : StoryboardResult
    data class Failed(val message: String, val notice: UiNotice? = null) : StoryboardResult
}

/**
 * Storyboard pipeline for the open project (ARCHITECTURE.md): analyse → split → batch shot specs, stored as
 * `an` / `sb` / `sp` artifacts, then one project save. A shot whose spec changes loses only its storyboard approval
 *; downstream pointers stay and turn stale. An AI result is written into the project as it is when the answer comes
 * ([commit]), so an edit made while the AI was writing is kept. Call from one coroutine at a time (the UI disables
 * actions while one runs); cancelling a running call leaves the project unchanged.
 */
class StoryboardService(private val session: ProjectSession, private val generator: StoryboardGenerator) {
    /** Generates a new storyboard version for the whole song ("Storyboard ထုတ်မယ်", regenerate all). */
    suspend fun generateAll(report: (UiNotice) -> Unit = {}): StoryboardResult {
        val origin = session.open ?: return noProject
        val project = origin.project
        val lyrics = session.readLyrics()
        val gate = WorkflowRules.canGenerateStoryboard(project, lyrics)
        if (!gate.allowed) return StoryboardResult.Blocked(gate.blockers)
        val brief = brief(project, lyrics)
        report(UiNotice(UiText.JOB_STORYBOARD_ANALYZE))
        val analysis = when (val r = generator.analyze(brief)) {
            is AiResult.Ok -> r
            else -> return failed(r)
        }
        coroutineContext.ensureActive()
        if (!isCurrent(origin, whole = true)) return projectChanged
        return generateFrom(origin, lyrics, analysis, report)
    }

    /**
     * ≈ the cost before the press: shot [number]'s new take, the lyrics' [rewrite] of those shots, or (neither) a new
     * version — with a new analysis, or from the saved one when [fromOutline]; null without a project or shots to write.
     */
    fun estimate(number: Int? = null, fromOutline: Boolean = false, rewrite: Set<Int> = emptySet(), rates: CostRates = CostRates()): CostEstimate? {
        val project = session.open?.project ?: return null
        val lyrics = session.readLyrics()
        val saved = (analysis(project) as? CoreResult.Ok)?.value
        if (number != null) {
            val shot = project.shots.firstOrNull { it.number == number } ?: return null
            val others = project.shots.filter { it.number != number }.mapNotNull { s -> spec(s)?.let(::summary)?.let { s.number to it } }.toMap()
            return StoryboardGenerator.estimate(brief(project, lyrics), saved ?: SongAnalysis(), listOf(shot), others, rates)
        }
        if (rewrite.isNotEmpty()) return StoryboardGenerator.estimate(brief(project, lyrics), saved ?: SongAnalysis(),
            project.shots.filter { it.number in rewrite }, rates = rates).takeIf { it.requests > 0 }
        val analysis = saved?.takeIf { fromOutline && project.analysis != null }
        val shots = (split(project, synced(lyrics), analysis?.sections) as? CoreResult.Ok)?.value ?: return null
        return StoryboardGenerator.estimate(brief(project, lyrics), analysis, shots, rates = rates).takeIf { it.requests > 0 }
    }

    /** The analysis' story outline, one line per section (empty without an analysis or an outline). */
    fun outline(): List<String> {
        val project = session.open?.project ?: return emptyList()
        return (analysis(project) as? CoreResult.Ok)?.value?.outlineMy.orEmpty()
    }

    /** The user's edited outline, saved as a new analysis (provider user); nothing else changes, no AI call. */
    fun editOutline(lines: List<String>): StoryboardResult {
        val project = session.open?.project ?: return noProject
        val current = (analysis(project) as? CoreResult.Ok)?.value ?: return StoryboardResult.Failed("The analysis could not be read", UiNotice(UiText.STORYBOARD_ANALYSIS_UNREADABLE))
        val outline = lines.map { it.trim() }.filter { it.isNotEmpty() }
        if (outline == current.outlineMy) return StoryboardResult.Done
        val artifacts = session.artifacts() ?: return noProject
        val an = put(artifacts, CoreJson.encodeToString(SongAnalysis.serializer(), current.copy(outlineMy = outline)), ArtifactKind.ANALYSIS,
            provider = PROVIDER_USER) ?: return writeFailed
        return save(project.copy(analysis = an.id))
    }

    /**
     * "Write shots from the outline": a new storyboard version from the saved analysis and its (edited)
     * outline — the analysis request is skipped. Same gates and result as [generateAll].
     */
    suspend fun writeFromOutline(report: (UiNotice) -> Unit = {}): StoryboardResult {
        val origin = session.open ?: return noProject
        val project = origin.project
        val lyrics = session.readLyrics()
        val gate = WorkflowRules.canGenerateStoryboard(project, lyrics)
        if (!gate.allowed) return StoryboardResult.Blocked(gate.blockers)
        val analysis = when (val r = analysis(project)) {
            is CoreResult.Ok -> r.value.takeIf { project.analysis != null } ?: return generateAll(report)
            is CoreResult.Err -> return StoryboardResult.Failed(r.error.message)
        }
        return generateFrom(origin, lyrics, AiResult.Ok(analysis), report)
    }

    private suspend fun generateFrom(origin: OpenProject, lyrics: String, analysis: AiResult.Ok<SongAnalysis>,
        report: (UiNotice) -> Unit): StoryboardResult {
        val project = origin.project
        val brief = brief(project, lyrics)
        // With synced lyrics the sections and cuts follow the sung lines; otherwise estimated.
        val synced = synced(lyrics)
        val timedAnalysis = synced?.let { t -> AiResult.Ok(analysis.value.copy(sections = SyncedSplitter.sections(analysis.value.sections, t.lines,
            project.settings.durationMs)), analysis.usage) } ?: analysis
        val shots = when (val r = split(project, synced, analysis.value.sections)) {
            is CoreResult.Ok -> r.value
            is CoreResult.Err -> return StoryboardResult.Failed(r.error.message)
        }
        report(UiNotice(UiText.JOB_STORYBOARD_BATCH, "n" to shots.size))
        val placed = synced?.let { ShotLyrics.attach(shots, lyrics, it, project.settings.durationMs).byShot }
        val sung = synced?.let { sungNumbers(shots, lyrics, it) }
        val specs = when (val r = generator.storyboard(brief, timedAnalysis.value, shots, sung = sung)) {
            is AiResult.Ok -> if (placed == null) r else AiResult.Ok(r.value.map { it.copy(lyricsMy = placed[it.shot].orEmpty()) }, r.usage)
            else -> return failed(r)
        }
        coroutineContext.ensureActive()
        return timedAiStage(AiTimingStage.SAVE) {
            saveGeneration(origin, brief.sceneLang, shots, timedAnalysis, specs, LyricsChange.hashes(lyrics), synced != null)
        }
    }

    /**
     * "✎ Write it myself": a new storyboard version with empty scenes and no AI call — `ShotSplitter` shots
     * from the song and clip length, each with its original lyrics ([ShotLyrics]: synced = exact, else estimated and
     * marked). Lyrics are optional; the user writes the scenes, and "✨ English prompt" fills the English fields later.
     */
    fun writeItMyself(): StoryboardResult {
        val project = session.open?.project ?: return noProject
        val lyrics = session.readLyrics()
        val gate = WorkflowRules.canWriteStoryboard(project)
        if (!gate.allowed) return StoryboardResult.Blocked(gate.blockers)
        val synced = synced(lyrics)
        val shots = when (val r = split(project, synced, null)) {
            is CoreResult.Ok -> r.value
            is CoreResult.Err -> return StoryboardResult.Failed(r.error.message)
        }
        val attached = ShotLyrics.attach(shots, lyrics, synced, project.settings.durationMs)
        val scene = LyricsLanguage.sceneLang(project.settings.sceneLang, project.currentStoryboard != null, lyrics)
        val main = LyricsLanguage.mainScene(scene, lyrics).takeIf { it == SceneLang.ENGLISH }
        val version = StoryboardVersion(shots = shots.map { s ->
            val text = attached.byShot[s.number].orEmpty()
            StoryboardShot(s.number, s.startMs, s.durationMs, s.section,
                ShotSpec(shot = s.number, lyricsMy = text, sceneLang = main, lyricsEstimated = attached.estimated && text.isNotEmpty()))
        }, lyricLines = LyricsChange.hashes(lyrics), syncedTiming = synced != null)
        val artifacts = session.artifacts() ?: return noProject
        val sb = put(artifacts, CoreJson.encodeToString(StoryboardVersion.serializer(), version), ArtifactKind.STORYBOARD, provider = PROVIDER_USER)
            ?: return writeFailed
        val settled = project.copy(settings = project.settings.copy(sceneLang = scene))
        val next = applyVersion(settled, artifacts, sb.id, version, model = null, provider = PROVIDER_USER) ?: return writeFailed
        return save(next)
    }

    /**
     * How the current lyrics differ from the ones the current version was made for, or null (no change,
     * or a version made before lyric hashes were recorded). No AI; never changes anything.
     */
    fun lyricsChange(): LyricsStale? {
        val project = session.open?.project ?: return null
        val (version, realigned) = realigned(project) ?: return null
        if (!realigned.diff.changed) return null
        val lookup = session.lookup()
        val kept = realigned.affected.filter { n ->
            val shot = project.shots.firstOrNull { it.number == n } ?: return@filter false
            shot.approvals.storyboard || (shot.spec?.let { lookup(it) }?.provider == PROVIDER_USER && spec(shot)?.let { scene(it) } != null)
        }
        return LyricsStale(realigned.diff.changedLines, realigned.affected, kept).takeIf { version.shots.isNotEmpty() }
    }

    /**
     * "Captions only" ([rewrite] empty, no AI) / "Rewrite affected shots" (one request for [rewrite]): a new
     * storyboard version for the current lyrics — the current one is kept in the list. Every shot gets its new lyric
     * lines; shots in [rewrite] get a new spec for them; the other shots keep their specs (lyrics-only changes keep the
     * prompt fresh and the approval). Nothing is regenerated without the user's press.
     */
    suspend fun applyLyricsChange(rewrite: Set<Int> = emptySet()): StoryboardResult {
        val origin = session.open ?: return noProject
        val project = origin.project
        val lyrics = session.readLyrics()
        val old = project.currentStoryboard ?: return StoryboardResult.Failed("Generate the storyboard first", UiNotice(UiText.STORYBOARD_FIRST))
        val (version, realigned) = realigned(project) ?: return StoryboardResult.Done
        val todo = project.shots.filter { it.number in rewrite }
        val written: Map<Int, ShotSpec> = if (todo.isEmpty()) emptyMap() else {
            val analysis = when (val r = analysis(project)) {
                is CoreResult.Ok -> r.value
                is CoreResult.Err -> return StoryboardResult.Failed(r.error.message)
            }
            val r = generator.storyboard(brief(project, lyrics), analysis, todo)
            if (r !is AiResult.Ok) return failed(r)
            coroutineContext.ensureActive()
            r.value.associateBy { it.shot }.takeIf { it.keys == todo.map { s -> s.number }.toSet() } ?: return aiMismatch
        }
        val next = project.shots.associate { shot ->
            val before = spec(shot) ?: ShotSpec(shot = shot.number)
            // Shots the change does not touch keep their spec exactly.
            if (shot.number !in realigned.affected && shot.number !in written) return@associate shot.number to before
            val text = realigned.lyrics[shot.number].orEmpty()
            shot.number to (written[shot.number] ?: before).copy(shot = shot.number, lyricsMy = text,
                lyricsEstimated = before.lyricsEstimated && text.isNotEmpty())
        }
        val artifacts = session.artifacts() ?: return noProject
        val kept = mutableListOf<Int>()
        val result = commit(origin) { latest ->
            // A shot the user changed meanwhile keeps their spec, in the project and in the new version.
            val edited = latest.shots.filter { it.spec != origin.project.shots.first { o -> o.number == it.number }.spec }
                .associate { it.number to spec(it) }
            kept.clear()
            kept += edited.keys.filter { it in written || it in realigned.affected }
            val specs = next + edited.mapNotNull { (n, s) -> s?.let { n to it } }
            val sb = put(artifacts, CoreJson.encodeToString(StoryboardVersion.serializer(), version.copy(
                shots = version.shots.map { s -> s.copy(spec = specs[s.number] ?: s.spec) }, lyricLines = LyricsChange.hashes(lyrics),
            )), ArtifactKind.STORYBOARD, inputs = mapOf(Inputs.CARRIES to old.value), provider = if (todo.isEmpty()) PROVIDER_USER else PROVIDER_AI)
                ?: return@commit null
            var updated = latest.copy(storyboards = (latest.storyboards + sb.id).distinct(), currentStoryboard = sb.id)
            for (shot in origin.project.shots) {
                if (shot.number in edited) continue
                val spec = next.getValue(shot.number)
                val before = spec(shot)
                if (spec == before) continue
                val ai = shot.number in written
                // A lyrics-only change keeps who made the spec (an AI scene is not "edited" by new captions).
                val provider = if (ai) PROVIDER_AI else shot.spec?.let { session.lookup()(it) }?.provider ?: PROVIDER_USER
                updated = withNewSpec(updated, updated.shots.first { it.number == shot.number }, spec, provider, null,
                    sceneOnly = !ai && before != null) ?: return@commit null
            }
            updated
        }
        return keptOr(result, kept)
    }

    /** The current version's cuts are estimated (not on synced lyric lines) — labelled on the Shot sheet. */
    fun timingEstimated(): Boolean {
        val id = session.open?.project?.currentStoryboard ?: return false
        return (session.readJson(id, StoryboardVersion.serializer()) as? CoreResult.Ok)?.value?.syncedTiming == false
    }

    /** The lyric timings when they were made for exactly these lyrics, else null. */
    private fun synced(lyrics: String) = session.readLyricTimings()?.takeIf { it.lines.isNotEmpty() && LyricSync.matches(it, lyrics) }

    private fun split(project: Project, synced: LyricTimings?, sections: List<io.github.alalkipgen.autoflow.core.model.AnalysisSection>?) =
        if (synced != null) SyncedSplitter.split(project.settings.durationMs, project.settings.clipMs, synced.lines, sections)
        else ShotSplitter.split(project.settings.durationMs, project.settings.clipMs, sections)

    /** Each shot's sung line numbers as numbered in the prompt, from the synced timings (a line goes where it overlaps most). */
    private fun sungNumbers(shots: List<Shot>, lyrics: String, synced: LyricTimings): Map<Int, List<Int>> {
        val numbers = LyricsLanguage.numbers(lyrics)
        return shots.associate { shot ->
            shot.number to synced.lines.indices.filter { i ->
                val l = synced.lines[i]
                shots.maxByOrNull { minOf(it.startMs + it.durationMs, l.endMs) - maxOf(it.startMs, l.startMs) }?.number == shot.number
            }.mapNotNull { numbers.getOrNull(it) }
        }
    }

    /** The current version and the current lyrics laid on its shots, or null without lyric hashes. */
    private fun realigned(project: Project): Pair<StoryboardVersion, LyricsChange.Realigned>? {
        val id = project.currentStoryboard ?: return null
        val version = (session.readJson(id, StoryboardVersion.serializer()) as? CoreResult.Ok)?.value ?: return null
        val old = version.lyricLines ?: return null
        val shots = project.shots.map { it.number to (spec(it)?.lyricsMy ?: it.lyricsMy) }
        val lyrics = session.readLyrics()
        val realigned = LyricsChange.realign(shots, old, lyrics)
        // Lyrics added to a storyboard made without any: placed as "✎ Write it myself" does (synced, else by length).
        if (old.isNotEmpty() || !realigned.diff.changed) return version to realigned
        val placed = ShotLyrics.attach(project.shots, lyrics, session.readLyricTimings(), project.settings.durationMs).byShot
        return version to realigned.copy(lyrics = project.shots.associate { it.number to placed[it.number].orEmpty() },
            affected = placed.keys.sorted())
    }

    /**
     * A whole new version replaces every shot's spec, so it is refused ([projectChanged]) when the shots or the analysis
     * changed while the AI was writing; other changes (settings, style) stay. [sceneLang] = the scene language used, kept
     * so a later regenerate writes the same language.
     */
    private fun saveGeneration(origin: OpenProject, sceneLang: SceneLang, shots: List<Shot>, analysis: AiResult.Ok<SongAnalysis>,
        specs: AiResult.Ok<List<ShotSpec>>, lyricLines: List<String>, syncedTiming: Boolean): StoryboardResult {
        if (specs.value.size != shots.size) return aiMismatch
        val artifacts = session.artifacts() ?: return noProject
        return commit(origin, whole = true) { latest ->
            val an = put(artifacts, CoreJson.encodeToString(SongAnalysis.serializer(), analysis.value), ArtifactKind.ANALYSIS,
                model = analysis.usage?.model) ?: return@commit null
            val version = StoryboardVersion(
                analysis = an.id,
                shots = shots.zip(specs.value) { s, spec -> StoryboardShot(s.number, s.startMs, s.durationMs, s.section, spec) },
                lyricLines = lyricLines,
                syncedTiming = syncedTiming,
            )
            val sb = put(artifacts, CoreJson.encodeToString(StoryboardVersion.serializer(), version), ArtifactKind.STORYBOARD,
                model = specs.usage?.model) ?: return@commit null
            val settled = latest.copy(settings = latest.settings.copy(sceneLang = sceneLang))
            applyVersion(settled, artifacts, sb.id, version, specs.usage?.model)?.copy(analysis = an.id)
        }
    }

    /** New take for one shot. [keepScene]: keep the user's sceneMy and only rewrite the English fields to match. */
    suspend fun regenerateShot(number: Int, keepScene: Boolean = false): StoryboardResult {
        val origin = session.open ?: return noProject
        val project = origin.project
        val shot = project.shots.firstOrNull { it.number == number } ?: return StoryboardResult.Failed("No shot $number", UiNotice(UiText.SHOT_NOT_FOUND, "n" to number))
        // A written-by-hand storyboard has no analysis; the request then works from the lyrics and scenes.
        val analysis = when (val r = analysis(project)) {
            is CoreResult.Ok -> r.value
            is CoreResult.Err -> return StoryboardResult.Failed(r.error.message)
        }
        val old = spec(shot)
        val notes = if (keepScene) old?.sceneMy?.takeIf { it.isNotBlank() }?.let { mapOf(number to it) }.orEmpty() else emptyMap()
        // The new take sees its neighbours and the scene list, so it fits the story and repeats nothing.
        val others = project.shots.filter { it.number != number }.mapNotNull { s -> spec(s)?.let(::summary)?.let { s.number to it } }.toMap()
        return when (val r = generator.storyboard(brief(project, session.readLyrics()), analysis, listOf(shot), notes, others = others)) {
            is AiResult.Ok -> {
                // Keep my scene: both scene texts stay exactly as they were.
                val spec = (r.value.singleOrNull() ?: return aiMismatch).let { s ->
                    if (notes.isEmpty() || old == null) s
                    else s.copy(sceneMy = old.sceneMy, sceneAltMy = old.sceneAltMy, sceneLang = old.sceneLang, sceneOutOfDate = old.sceneOutOfDate)
                }
                coroutineContext.ensureActive()
                timedAiStage(AiTimingStage.SAVE) { commitSpecs(origin, mapOf(number to spec), PROVIDER_AI, r.usage?.model) }
            }
            else -> failed(r)
        }
    }

    /**
     * "✨ English prompt": the English fields of shots [numbers] (null = every shot without them) written
     * from their scenes in one request — the scenes and the shot's original lyrics stay exactly as they are. Works without
     * an analysis. A shot with no scene yet gets one written too (nothing of the user's is replaced).
     */
    suspend fun englishPrompt(numbers: List<Int>? = null): StoryboardResult {
        val origin = session.open ?: return noProject
        val project = origin.project
        val targets = project.shots.filter { shot -> numbers?.contains(shot.number) ?: spec(shot).let { it == null || !hasEnglish(it) } }
        if (targets.isEmpty()) return StoryboardResult.Done
        val analysis = when (val r = analysis(project)) {
            is CoreResult.Ok -> r.value
            is CoreResult.Err -> return StoryboardResult.Failed(r.error.message)
        }
        val old = targets.associate { it.number to spec(it) }
        val notes = old.mapNotNull { (n, s) -> s?.let { scene(it) }?.let { n to it } }.toMap()
        val r = generator.storyboard(brief(project, session.readLyrics()), analysis, targets, notes)
        if (r !is AiResult.Ok) return failed(r)
        coroutineContext.ensureActive()
        if (r.value.map { it.shot }.toSet() != old.keys) return aiMismatch
        val specs = r.value.associate { written ->
            val before = old[written.shot]
            written.shot to when {
                before == null -> written
                scene(before) == null -> written.copy(lyricsMy = before.lyricsMy, lyricsEstimated = before.lyricsEstimated)
                else -> written.copy(sceneMy = before.sceneMy, sceneAltMy = before.sceneAltMy, sceneLang = before.sceneLang,
                    sceneOutOfDate = before.sceneOutOfDate, lyricsMy = before.lyricsMy, lyricsEstimated = before.lyricsEstimated)
            }
        }
        return timedAiStage(AiTimingStage.SAVE) { commitSpecs(origin, specs, PROVIDER_AI, r.usage?.model) }
    }

    /** Shots whose spec has no English fields yet ("✨ English prompts", flagged before making clips; no AI). */
    fun missingEnglish(): Int = session.open?.project?.shots.orEmpty().count { shot -> spec(shot)?.let { !hasEnglish(it) } == true }

    /**
     * "✨ Translate": shot [number] has a scene in one language only; the other is written from it — that
     * shot only, one request, scene text only (the prompt stays fresh and the approval stays).
     */
    suspend fun translateScene(number: Int): StoryboardResult {
        val origin = session.open ?: return noProject
        val project = origin.project
        val shot = project.shots.firstOrNull { it.number == number } ?: return StoryboardResult.Failed("No shot $number", UiNotice(UiText.SHOT_NOT_FOUND, "n" to number))
        val spec = spec(shot) ?: return StoryboardResult.Failed("No scene for shot $number", UiNotice(UiText.STORYBOARD_NO_SCENE))
        val langs = listOf(SceneLang.BURMESE, SceneLang.ENGLISH)
        val from = langs.singleOrNull { SceneText.of(spec, it).isNotBlank() } ?: return StoryboardResult.Done
        val to = SceneText.other(from)
        return when (val r = generator.scenes(brief(project, session.readLyrics()), listOf(number to SceneText.of(spec, from)), to)) {
            is AiResult.Ok -> {
                coroutineContext.ensureActive()
                val text = r.value[number] ?: return aiMismatch
                commitSpecs(origin, mapOf(number to SceneText.with(spec, to, text)), PROVIDER_AI, r.usage?.model, sceneOnly = true)
            }
            else -> failed(r)
        }
    }

    private fun hasEnglish(spec: ShotSpec) = listOf(spec.subjectEn, spec.actionEn, spec.settingEn).any { it.isNotBlank() }

    private fun summary(spec: ShotSpec): String? =
        scene(spec) ?: listOf(spec.actionEn, spec.settingEn).filter { it.isNotBlank() }.joinToString(", ").ifEmpty { null }

    private fun scene(spec: ShotSpec): String? = listOf(spec.sceneMy, spec.sceneAltMy).firstOrNull { it.isNotBlank() }

    /** The project's analysis, or an empty one for a storyboard written by hand. */
    private fun analysis(project: Project): CoreResult<SongAnalysis> =
        project.analysis?.let { session.readJson(it, SongAnalysis.serializer()) } ?: CoreResult.Ok(SongAnalysis())

    /**
     * Saves the user's edit of [spec] (scenes and/or English fields) as a new `sp` artifact. With both scenes, editing one
     * marks the other out of date ([SceneText.edit]); nothing is translated until "✨ Re-sync" is pressed.
     */
    fun editSpec(number: Int, spec: ShotSpec): StoryboardResult {
        val project = session.open?.project ?: return noProject
        val shot = project.shots.firstOrNull { it.number == number } ?: return StoryboardResult.Failed("No shot $number", UiNotice(UiText.SHOT_NOT_FOUND, "n" to number))
        val marked = spec(shot)?.let { SceneText.edit(it, spec) } ?: spec
        return replaceSpec(project, shot, marked, provider = PROVIDER_USER, model = null)
    }

    /**
     * "✨ Re-sync": the out-of-date scene of shot [number] written again from the other one — that shot only,
     * one request, scene text only (the prompt stays fresh and the approval stays).
     */
    suspend fun resyncScene(number: Int): StoryboardResult {
        val origin = session.open ?: return noProject
        val project = origin.project
        val shot = project.shots.firstOrNull { it.number == number } ?: return StoryboardResult.Failed("No shot $number", UiNotice(UiText.SHOT_NOT_FOUND, "n" to number))
        val spec = spec(shot) ?: return StoryboardResult.Failed("No scene for shot $number", UiNotice(UiText.STORYBOARD_NO_SCENE))
        val stale = spec.sceneOutOfDate ?: return StoryboardResult.Done
        val source = SceneText.of(spec, SceneText.other(stale)).takeIf { it.isNotBlank() } ?: return StoryboardResult.Done
        return when (val r = generator.scenes(brief(project, session.readLyrics()), listOf(number to source), stale)) {
            is AiResult.Ok -> {
                coroutineContext.ensureActive()
                val next = SceneText.with(spec, stale, r.value[number] ?: return aiMismatch).copy(sceneOutOfDate = null)
                commitSpecs(origin, mapOf(number to next), PROVIDER_AI, r.usage?.model, sceneOnly = true)
            }
            else -> failed(r)
        }
    }

    /** Shots per language with no scene in it yet, for the "✨ Add … scenes" card (no AI). */
    fun missingScenes(setting: SceneLang): Map<SceneLang, Int> {
        val project = session.open?.project ?: return emptyMap()
        return project.shots.mapNotNull { spec(it) }.flatMap { SceneText.missing(it, setting) }.groupingBy { it }.eachCount()
    }

    /**
     * "✨ Add … scenes": the project shows [setting] (saved), and every shot missing a scene in a shown
     * language gets it written from its other scene — one request per language, scene texts only (prompts stay fresh,
     * approvals stay). An approved or edited scene is never rewritten: only empty ones are filled.
     */
    suspend fun addScenes(setting: SceneLang): StoryboardResult {
        val origin = session.open ?: return noProject
        val project = origin.project.let { it.copy(settings = it.settings.copy(sceneLang = setting)) }
        val specs = project.shots.mapNotNull { shot -> spec(shot)?.let { shot.number to it } }.toMap()
        val brief = brief(project, session.readLyrics())
        val filled = specs.toMutableMap()
        var model: String? = null
        for (lang in SceneText.shown(setting)) {
            val todo = specs.filter { (_, s) -> SceneText.of(s, lang).isBlank() && SceneText.of(s, SceneText.other(lang)).isNotBlank() }
            if (todo.isEmpty()) continue
            val r = generator.scenes(brief, todo.map { (n, s) -> n to SceneText.of(s, SceneText.other(lang)) }, lang)
            if (r !is AiResult.Ok) return failed(r)
            coroutineContext.ensureActive()
            if (!isCurrent(origin)) return projectChanged
            for (n in todo.keys) filled[n] = SceneText.with(filled.getValue(n), lang, r.value[n] ?: return aiMismatch)
            model = r.usage?.model ?: model
        }
        return commitSpecs(origin, filled.filter { (n, s) -> s != specs[n] }, PROVIDER_AI, model, sceneOnly = true) {
            it.copy(settings = it.settings.copy(sceneLang = setting))
        }
    }

    /** ✓ Approve / un-approve one shot. Approving follows `WorkflowRules.approveAll` eligibility (spec present, not stale). */
    fun approve(number: Int, approved: Boolean = true): StoryboardResult {
        val project = session.open?.project ?: return noProject
        val shots = project.shots.map { shot ->
            when {
                shot.number != number -> shot
                !approved -> shot.copy(approvals = shot.approvals.copy(storyboard = false))
                else -> WorkflowRules.approveAll(project.copy(shots = listOf(shot)), ApprovalStep.STORYBOARD, session.lookup()).shots.single()
            }
        }
        return save(project.copy(shots = shots))
    }

    fun approveAll(): StoryboardResult {
        val project = session.open?.project ?: return noProject
        return save(WorkflowRules.approveAll(project, ApprovalStep.STORYBOARD, session.lookup()))
    }

    /** Makes an earlier version current again: its timings and specs (re-put, same ids) replace the shots' specs. */
    fun switchVersion(id: ArtifactId): StoryboardResult {
        val project = session.open?.project ?: return noProject
        if (id !in project.storyboards) return StoryboardResult.Failed("Unknown storyboard version $id", UiNotice(UiText.STORYBOARD_VERSION_UNKNOWN))
        val version = when (val r = session.readJson(id, StoryboardVersion.serializer())) {
            is CoreResult.Ok -> r.value
            is CoreResult.Err -> return StoryboardResult.Failed(r.error.message)
        }
        val artifacts = session.artifacts() ?: return noProject
        val next = applyVersion(project, artifacts, id, version, model = null) ?: return writeFailed
        return save(next.copy(analysis = version.analysis ?: project.analysis))
    }

    /**
     * "Snap cuts to beat" on / off: the shots take the current storyboard version's timings, with the cuts on
     * the cached beats when [snap]. Fails (nothing saved) when snapping but no beats were found for this song.
     */
    fun retime(snap: Boolean): StoryboardResult {
        val project = session.open?.project ?: return noProject
        val id = project.currentStoryboard ?: return StoryboardResult.Failed("Generate the storyboard first", UiNotice(UiText.STORYBOARD_FIRST))
        val version = when (val r = session.readJson(id, StoryboardVersion.serializer())) {
            is CoreResult.Ok -> r.value
            is CoreResult.Err -> return StoryboardResult.Failed(r.error.message)
        }
        val beats = if (snap) session.readBeats() ?: return StoryboardResult.Failed(NO_BEATS) else null
        val shots = BeatSnap.retime(project.shots, timings(version), beats?.beatsMs)
        return save(project.copy(settings = project.settings.copy(snapToBeat = snap), shots = shots))
    }

    /** The spec a shot points at, or `null` (none yet, or unreadable). */
    fun spec(shot: Shot): ShotSpec? = shot.spec?.let { (session.readJson(it, ShotSpec.serializer()) as? CoreResult.Ok)?.value }

    /**
     * Shots follow the version's timings; existing shots keep their downstream pointers. Specs are content-addressed,
     * so a spec identical to one from another version keeps that version's `storyboard` input (rare; shows as stale).
     */
    private fun applyVersion(project: Project, artifacts: ArtifactStore, sb: ArtifactId, version: StoryboardVersion, model: String?,
        provider: String? = PROVIDER_AI): Project? {
        val old = project.shots.associateBy { it.number }
        val shots = version.shots.map { s ->
            val spec = s.spec.copy(shot = s.number)
            val sp = put(artifacts, CoreJson.encodeToString(ShotSpec.serializer(), spec), ArtifactKind.SHOT_SPEC, s.number,
                mapOf(Inputs.STORYBOARD to sb.value), provider, model) ?: return null
            val base = old[s.number] ?: Shot(number = s.number, startMs = s.startMs, durationMs = s.durationMs)
            withSpec(base.copy(startMs = s.startMs, durationMs = s.durationMs, section = s.section), spec, sp.id)
        }
        // With "Snap cuts to beat" on, the new timings snap too (when the beats of this song are cached).
        val beats = if (project.settings.snapToBeat) session.readBeats()?.beatsMs else null
        val timed = if (beats == null) shots else BeatSnap.retime(shots, timings(version), beats)
        return project.copy(storyboards = (project.storyboards + sb).distinct(), currentStoryboard = sb, shots = timed)
    }

    private fun timings(version: StoryboardVersion) = version.shots.associate { it.number to (it.startMs to it.durationMs) }

    private fun replaceSpec(project: Project, shot: Shot, spec: ShotSpec, provider: String, model: String?, sceneOnly: Boolean = false): StoryboardResult {
        if (session.artifacts() == null) return noProject
        return withNewSpec(project, shot, spec, provider, model, sceneOnly)?.let { save(it) } ?: writeFailed
    }

    /**
     * [project] with [shot] pointing at a new `sp` artifact for [spec] (written, not saved); null when it cannot be
     * written. [sceneOnly] = [spec] differs from the shot's spec only in its scene texts: the new spec records it
     * as `sceneOf`, so the prompt made from it stays fresh, and the shot keeps its approval.
     */
    private fun withNewSpec(project: Project, shot: Shot, spec: ShotSpec, provider: String, model: String?, sceneOnly: Boolean = false): Project? {
        val artifacts = session.artifacts() ?: return null
        val sceneOf = if (sceneOnly) shot.spec?.value else null
        val inputs = project.currentStoryboard?.let { mapOf(Inputs.STORYBOARD to it.value) }.orEmpty() +
            (sceneOf?.let { mapOf(Inputs.SCENE_OF to it) } ?: emptyMap())
        val fixed = spec.copy(shot = shot.number)
        val sp = put(artifacts, CoreJson.encodeToString(ShotSpec.serializer(), fixed), ArtifactKind.SHOT_SPEC, shot.number, inputs, provider, model)
            ?: return null
        return project.copy(shots = project.shots.map { if (it.number == shot.number) withSpec(it, fixed, sp.id, keepApproval = sceneOf != null) else it })
    }

    /** A different spec id clears this shot's storyboard approval (not for a scene-text-only change); downstream is kept. */
    private fun withSpec(shot: Shot, spec: ShotSpec, id: ArtifactId, keepApproval: Boolean = false): Shot = shot.copy(
        spec = id,
        lyricsMy = spec.lyricsMy,
        approvals = if (shot.spec == id || keepApproval) shot.approvals else shot.approvals.copy(storyboard = false),
    )

    private fun put(
        artifacts: ArtifactStore, json: String, kind: ArtifactKind, shot: Int? = null,
        inputs: Map<String, String> = emptyMap(), provider: String? = PROVIDER_AI, model: String? = null,
    ): Artifact? = (artifacts.put(json.encodeToByteArray(), kind, "json", shot, inputs, provider, model) as? CoreResult.Ok)?.value

    /**
     * Writes what a request read from [origin] made into the project as it is now, re-read under its folder lock, so an
     * edit made while the AI was writing is never lost: [change] gets that latest project (null = it could not be
     * written; nothing is saved). Refused ([projectChanged]) when another project is open, the storyboard was replaced
     * or re-timed meanwhile, or (with [whole], for a new version of every shot) any shot, the analysis, the song length
     * or the clip length changed.
     */
    private fun commit(origin: OpenProject, whole: Boolean = false, change: (Project) -> Project?): StoryboardResult {
        if (!isCurrent(origin)) return projectChanged
        var refused: StoryboardResult? = null
        val r = session.update(origin.dir, origin.project.id) { latest ->
            refused = if (changed(origin.project, latest, whole)) projectChanged else null
            if (refused != null) latest else change(latest) ?: latest.also { refused = writeFailed }
        }
        refused?.let { return it }
        return when (r) {
            is CoreResult.Ok -> StoryboardResult.Done
            is CoreResult.Err -> StoryboardResult.Failed(r.error.message)
        }
    }

    /**
     * [commit] of new [specs] by shot number. A shot whose spec the user changed while the AI was writing keeps theirs
     * and is named in the result ([StoryboardResult.KeptEdits]); [settle] changes the rest of the project (settings).
     */
    private fun commitSpecs(origin: OpenProject, specs: Map<Int, ShotSpec>, provider: String, model: String?, sceneOnly: Boolean = false,
        settle: (Project) -> Project = { it }): StoryboardResult {
        if (specs.keys.any { n -> origin.project.shots.none { it.number == n } }) return aiMismatch
        val kept = mutableListOf<Int>()
        val result = commit(origin) { latest ->
            kept.clear()
            var next = settle(latest)
            for ((number, spec) in specs) {
                val shot = next.shots.first { it.number == number }
                if (shot.spec != origin.project.shots.first { it.number == number }.spec) kept += number
                else next = withNewSpec(next, shot, spec, provider, model, sceneOnly) ?: return@commit null
            }
            next
        }
        return keptOr(result, kept)
    }

    private fun keptOr(result: StoryboardResult, kept: List<Int>) =
        if (result == StoryboardResult.Done && kept.isNotEmpty()) StoryboardResult.KeptEdits(kept.sorted()) else result

    /** [latest] no longer fits a result made from [origin] (see [commit]). */
    private fun changed(origin: Project, latest: Project, whole: Boolean): Boolean =
        latest.currentStoryboard != origin.currentStoryboard ||
            latest.shots.map { Triple(it.number, it.startMs, it.durationMs) } != origin.shots.map { Triple(it.number, it.startMs, it.durationMs) } ||
            whole && (latest.shots != origin.shots || latest.analysis != origin.analysis ||
                latest.settings.durationMs != origin.settings.durationMs || latest.settings.clipMs != origin.settings.clipMs)

    private fun save(project: Project): StoryboardResult = when (val r = session.save(project)) {
        is CoreResult.Ok -> StoryboardResult.Done
        is CoreResult.Err -> StoryboardResult.Failed(r.error.message)
    }

    private fun brief(project: Project, lyrics: String) = StoryboardBrief(lyrics, project.settings, project.globalStyle, project.characters,
        LyricsLanguage.sceneLang(project.settings.sceneLang, project.currentStoryboard != null, lyrics))

    private fun failed(r: AiResult<*>): StoryboardResult.Failed = StoryboardResult.Failed(
        when (r) {
            is AiResult.RateLimited -> "The free-tier limit is reached" + (r.retryAfterMs?.let { "; try again in ${it / 1000} s" } ?: "; try again later")
            is AiResult.Failed -> r.msg
            is AiResult.Deferred -> r.instruction
            is AiResult.Ok -> "unexpected"
        },
    )

    internal fun isOpen(run: MusicGeminiRun) = run.belongsTo(session.open)
    /** [origin]'s project is still the open one and (with [whole]) its shots, analysis and timing are as they were. */
    internal fun isCurrent(origin: OpenProject, whole: Boolean = false): Boolean {
        val open = session.open ?: return false
        return open.dir == origin.dir && open.project.id == origin.project.id && !(whole && changed(origin.project, open.project, true))
    }

    companion object {
        internal val projectChanged = StoryboardResult.Failed("Project changed; the result was not saved.", UiNotice(UiText.GEMINI_PROJECT_CHANGED))
        private const val PROVIDER_AI = "ai"
        private const val PROVIDER_USER = "user"
        private val noProject = StoryboardResult.Failed("No project is open", UiNotice(UiText.NO_PROJECT_OPEN))
        private val writeFailed = StoryboardResult.Failed("Could not write to the project's artifacts folder", UiNotice(UiText.STORYBOARD_WRITE_FAILED))
        private val aiMismatch = StoryboardResult.Failed("The AI answer did not match the shots", UiNotice(UiText.STORYBOARD_AI_MISMATCH))
        private const val NO_BEATS = "No beats found for this song yet"
    }
}
