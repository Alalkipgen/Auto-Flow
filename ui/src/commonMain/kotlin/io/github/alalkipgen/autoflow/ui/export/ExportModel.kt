package io.github.alalkipgen.autoflow.ui.export

import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.core.io.joinPath
import io.github.alalkipgen.autoflow.core.lyrics.LyricLine
import io.github.alalkipgen.autoflow.core.lyrics.LyricSync
import io.github.alalkipgen.autoflow.core.model.ArtifactId
import io.github.alalkipgen.autoflow.core.model.CoreJson
import io.github.alalkipgen.autoflow.core.model.Mode
import io.github.alalkipgen.autoflow.core.model.Project
import io.github.alalkipgen.autoflow.core.recap.ExportQuality
import io.github.alalkipgen.autoflow.ui.i18n.*
import io.github.alalkipgen.autoflow.core.recap.PreflightCheck
import io.github.alalkipgen.autoflow.core.recap.PublishKit
import io.github.alalkipgen.autoflow.core.recap.PublishKitText
import io.github.alalkipgen.autoflow.core.recap.RecapFit
import io.github.alalkipgen.autoflow.core.recap.RecapRulesV2
import io.github.alalkipgen.autoflow.core.recap.RecapStory
import io.github.alalkipgen.autoflow.core.store.ArtifactStore
import io.github.alalkipgen.autoflow.media.render.BatteryReader
import io.github.alalkipgen.autoflow.media.render.BurnFit
import io.github.alalkipgen.autoflow.media.render.BurnLength
import io.github.alalkipgen.autoflow.media.render.ProjectRender
import io.github.alalkipgen.autoflow.media.render.RenderPresets
import io.github.alalkipgen.autoflow.media.render.Quality
import io.github.alalkipgen.autoflow.media.render.RenderJob
import io.github.alalkipgen.autoflow.media.render.RenderGraph
import io.github.alalkipgen.autoflow.media.render.RenderQueue
import io.github.alalkipgen.autoflow.media.render.RenderResult
import io.github.alalkipgen.autoflow.media.render.RenderState
import io.github.alalkipgen.autoflow.platform.FileShare
import io.github.alalkipgen.autoflow.platform.PlatformResult
import io.github.alalkipgen.autoflow.ui.projects.OpenProject
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import io.github.alalkipgen.autoflow.ui.settings.SettingsStore
import io.github.alalkipgen.autoflow.ui.storyboard.text
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

/**
 * A finished render of [quality] found in [projectDir]'s `exports/` with its [RenderResult] record: shown when
 * no render of this session is on screen, e.g. after the app restarted. [output] is the mp4 (absolute).
 */
data class LastRender(val projectDir: String, val quality: Quality, val output: String, val result: RenderResult)

/**
 * Exact-frame thumbnails of [projectDir]'s recap: stills made by the export compiler at [times] of the output,
 * from the render job with [fingerprint] ([RecapFrames.fingerprint]); [frames] so far, in [times] order. [stale] =
 * the recap changed since, so they no longer show what Export will render.
 */
data class ExportThumbs(
    val projectDir: String,
    val fingerprint: String,
    val times: List<Long>,
    val frames: List<RecapFrames.Frame> = emptyList(),
    val working: Boolean = true,
    val failed: String? = null,
    val stale: Boolean = false,
)

/**
 * The Publish Kit thumbnail of [projectDir]: `exports/export.thumb.jpg` ([file], absolute) = the export-size
 * frame at [atMs] with [title] on it. [frame] = the image on disk (null while the first one is being made). [stale] =
 * the title or the recap changed since it was made (or it has no record), so it should be made again.
 */
data class PublishThumb(
    val projectDir: String,
    val file: String,
    val atMs: Long,
    val title: String,
    val frame: RecapFrames.Frame? = null,
    val working: Boolean = false,
    val failed: String? = null,
    val stale: Boolean = false,
)

/** `exports/<name>.thumb.json`: what the thumbnail beside it was made from (title, time, [RecapFrames.fingerprint]). */
@Serializable
internal data class PublishThumbRecord(val title: String, val atMs: Long, val fingerprint: String, val bytes: Long)

/**
 * One render started from this screen; [output] is the mp4 it writes (absolute). [removing] = this is the
 * first step, removing the movie's voices (the render follows when it is done); [removeFallback] = Remove the movie's
 * voices could not run for this render, so the movie plays with its own sound — and why.
 */
data class ExportRun(val projectDir: String, val quality: Quality, val id: String, val output: String, val state: RenderState,
    val removing: Boolean = false, val removeFallback: UiNotice? = null)

/**
 * A Movie Recap project on the Export screen: [segments] scenes, [voiced] with a current
 * take, [durationMs] of output, captions burned in or not, [blocker] = why it cannot render yet (null = it can).
 */
data class RecapExport(
    val segments: Int,
    val voiced: Int,
    val durationMs: Long,
    val movieFile: String?,
    val burnCaptions: Boolean,
    val looks: Int,
    val movieVolume: Double,
    val blocker: String?,
    /** The movie plays as its music & effects (its voices removed on the device); only with a movie sound on. */
    val removeVoices: Boolean = false,
    val quality: ExportQuality = ExportQuality.AUTO,
    val publishKit: PublishKit = PublishKit(),
    /** Pre-flight items: computed from data, no render required. */
    val preflight: List<PreflightCheck.Item> = emptyList(),
    val workflowBlocker: io.github.alalkipgen.autoflow.core.workflow.Blocker? = null,
    /** Chapters from the story blocks' start times in the export, used when the kit has none of its own. */
    val chapters: List<io.github.alalkipgen.autoflow.core.recap.PublishChapter> = emptyList(),
)

/** The Music Video preview — the render graph, the accepted videos by artifact (absolute) and the song file. */
/** The longest song fade offered (the render also keeps each fade within half the video). */
const val MAX_FADE_MS = 5_000

/** The Music Video watermark / Brand Kit cards' last answers, for project [dir]. */
data class MvBrandUi(val dir: String? = null, val markNotice: UiNotice? = null, val markOk: Boolean = false,
    val kitNotice: UiNotice? = null, val kitOk: Boolean = false)

internal data class MusicPreview(val graph: RenderGraph, val files: Map<ArtifactId, String>, val song: String?)

/** What the Export screen shows. [unavailable] = this app cannot render here (no render queue). */
data class PreviewFile(val path: String, val bytes: Long, val completedRunId: String? = null)

data class ExportUiState(
    val projectName: String? = null,
    val shots: Int = 0,
    val accepted: Int = 0,
    val durationMs: Long = 0,
    val songFile: String? = null,
    val font: String? = null,
    val lyricShots: Int = 0,
    /** Lines of the saved lyric timings that match the lyrics; they replace the per-shot lyrics. */
    val syncedLines: Int = 0,
    /** Timings exist but the lyrics changed since: per-shot lyrics are used. */
    val timingOutdated: Boolean = false,
    val lowBattery: Boolean = false,
    val unavailable: String? = null,
    val run: ExportRun? = null,
    val message: String? = null,
    /** Resolve action results at display time, including after a UI-language switch. */
    val notice: UiNotice? = null,
    /** [message] is good news (green), e.g. where Save to Gallery put the copy. */
    val messageOk: Boolean = false,
    val savingToGallery: Boolean = false,
    /** Set in a Movie Recap project; then the music-video fields above stay empty. */
    val recap: RecapExport? = null,
    /** Finished Preview / Export of the open project read back from `exports/<name>.result.json`. */
    val lastRenders: List<LastRender> = emptyList(),
    val preview: PreviewFile? = null,
    /** Exact-frame thumbnails of the open recap; null = not made in this session. */
    val thumbs: ExportThumbs? = null,
    /** The Publish Kit thumbnail of the open recap; null = none yet. */
    val publishThumb: PublishThumb? = null,
    /** UI identity only; never persist a draft or show another project's result. */
    val projectDir: String? = null,
) {
    val busy: Boolean get() = run != null && !run.state.finished
    val canRender: Boolean
        get() = projectName != null && unavailable == null && !busy && (recap?.let { it.blocker == null } ?: (shots > 0))
}

/**
 * Export screen logic: builds the job with [ProjectRender] (accepted videos, song, lyrics in the
 * Burmese Settings font), keeps the graph as `project.timeline`, queues it on [queue] (Android: the WorkManager
 * worker, which keeps going with the screen off) and follows its progress. A Koin single, so a render started here
 * is still shown after the user leaves and comes back. Preview = 540p `exports/preview.mp4`, Export = 1080p
 * `exports/export.mp4`; each render replaces the previous file of its kind only when it succeeds.
 */
class ExportModel(
    private val session: ProjectSession,
    private val settings: SettingsStore,
    private val fs: FileSystem,
    private val queue: RenderQueue?,
    private val share: FileShare?,
    private val battery: BatteryReader?,
    private val scope: CoroutineScope,
    private val clipboard: io.github.alalkipgen.autoflow.platform.Clipboard? = null,
    private val builtInFonts: io.github.alalkipgen.autoflow.ui.settings.BuiltInFonts? = null,
    frames: RecapFrames? = null,
    private val config: io.github.alalkipgen.autoflow.core.config.ToolsConfig = io.github.alalkipgen.autoflow.core.config.ToolsConfig(),
    /** The Brand Kits, the image picker and the UI language for the watermark and Brand Kit cards. */
    private val library: io.github.alalkipgen.autoflow.ui.library.LibraryModel? = null,
    private val picker: io.github.alalkipgen.autoflow.platform.FilePicker? = null,
    private val uiLanguage: () -> io.github.alalkipgen.autoflow.ui.i18n.UiLanguage = { io.github.alalkipgen.autoflow.ui.i18n.UiLanguage.ENGLISH },
    /** The quality checks in the pre-flight report (warn only); null = none. */
    private val quality: PreflightQuality? = null,
    /** On-device voice removal for the recap's music bed (null = not in this build). */
    val removals: io.github.alalkipgen.autoflow.ui.ondevice.VoiceRemovals? = null,
    /** Voice pace: a finished recap render teaches its takes' voices their pace; null = not kept. */
    private val voicePace: io.github.alalkipgen.autoflow.core.recap.VoicePaceStore? = null,
) : io.github.alalkipgen.autoflow.ui.dubbing.CaptionStyleEditor, io.github.alalkipgen.autoflow.ui.dubbing.BrandEditor {
    /** The recap job and its Exact frames, the same graph as the Recap screen's Style preview. */
    private val frames = frames ?: RecapFrames(session, settings, fs, null, builtInFonts)

    private val _state = MutableStateFlow(ExportUiState())
    val state: StateFlow<ExportUiState> = _state.asStateFlow()
    val projects: StateFlow<OpenProject?> get() = session.state
    /** Each project's last render started here, by project folder: back in a project, its run, progress and Cancel show again. */
    private val runs = MutableStateFlow<Map<String, ExportRun>>(emptyMap())

    /** The observer of each project's run, by project folder: a render of one project never stops following another's. */
    private val watchers = mutableMapOf<String, Job>()

    init {
        refresh()
        this.frames.lexicon?.let { changes -> scope.launch { changes.collect { refresh() } } }
        // A take measured or read back meanwhile updates the report (at most one refresh per 300 ms burst).
        quality?.let { q -> scope.launch { q.changes.collectLatest { kotlinx.coroutines.delay(300); refresh() } } }
    }

    /** Re-reads the open project, the song, the font and the battery (the screen calls it when it opens). */
    fun refresh() {
        val open = session.open
        val run = open?.let { runs.value[it.dir] }
        if (open == null) {
            _state.value = ExportUiState(run = null)
            return
        }
        val p = open.project
        val font = frames.font()
        val last = lastRenders(open.dir)
        val preview = existingPreview(open.dir, run)
        recapExport(open)?.let { r ->
            val fingerprint = runCatching { frames.fingerprint(open) }.getOrNull()
            val before = _state.value
            _state.value = ExportUiState(
                projectDir = open.dir,
                projectName = p.name,
                font = font?.family,
                lowBattery = battery?.read()?.lowWarning == true,
                unavailable = if (queue == null) NO_QUEUE else null,
                run = run,
                recap = r,
                lastRenders = last,
                preview = preview,
                thumbs = before.thumbs?.takeIf { it.projectDir == open.dir }?.let { it.copy(stale = it.fingerprint != fingerprint) },
                publishThumb = before.publishThumb?.takeIf { it.projectDir == open.dir && it.working }
                    ?: savedPublishThumb(open, r.publishKit, fingerprint),
            )
            return
        }
        val saved = session.readLyricTimings()
        val synced = timings()
        _state.value = ExportUiState(
            projectDir = open.dir,
            projectName = p.name,
            shots = p.shots.count { it.durationMs > 0 },
            accepted = p.shots.count { s -> s.durationMs > 0 && s.acceptedVideo?.let { videoFile(open, it) } != null },
            durationMs = p.shots.filter { it.durationMs > 0 }.sumOf { it.durationMs },
            songFile = session.songPath()?.substringAfterLast('/'),
            font = font?.family,
            lyricShots = p.shots.count { it.durationMs > 0 && it.lyricsMy.isNotBlank() },
            syncedLines = synced?.size ?: 0,
            timingOutdated = saved != null && synced == null,
            lowBattery = battery?.read()?.lowWarning == true,
            unavailable = if (queue == null) NO_QUEUE else null,
            run = run,
            lastRenders = last,
            preview = preview,
        )
    }

    private fun existingPreview(dir: String, run: ExportRun?): PreviewFile? {
        val path = joinPath(joinPath(dir, EXPORTS_DIR), "$PREVIEW_NAME.mp4")
        return runCatching { if (fs.exists(path)) fs.size(path) else 0L }.getOrNull()?.takeIf { it > 0L }?.let {
            PreviewFile(path, it, run?.id?.takeIf { run.quality == Quality.PREVIEW && run.state is RenderState.Done })
        }
    }

    internal suspend fun inspectPreview(file: PreviewFile) = frames.inspectPreview(file.path)
    internal fun previewVlcDir() = frames.previewVlcDir()

    internal fun openPreview(file: PreviewFile) {
        if (_state.value.preview != file || _state.value.projectDir != session.open?.dir) return
        result(share?.open(file.path, MP4) ?: PlatformResult.Unsupported(NO_SHARE))
    }

    /** The Preview and Export of [dir] that left a matching result record (absent, stale or damaged ones are skipped). */
    /** The mix of the last export (else the last preview), for its AudioCheck in the pre-flight. */
    private fun lastMix(dir: String): PreflightQuality.Mix? = lastRenders(dir).let { l -> l.firstOrNull { it.quality == Quality.EXPORT } ?: l.firstOrNull() }
        ?.let { PreflightQuality.Mix(io.github.alalkipgen.autoflow.ui.quality.AudioChecks.mixHash(it.output, "${it.result.durationMs}|${it.result.wallMs}"),
            it.result.loudness?.targetLufs) }

    private fun lastRenders(dir: String): List<LastRender> = listOf(Quality.PREVIEW to PREVIEW_NAME, Quality.EXPORT to EXPORT_NAME).mapNotNull { (q, name) ->
        val mp4 = joinPath(joinPath(dir, EXPORTS_DIR), "$name.mp4")
        runCatching { RenderResult.read(fs, mp4) }.getOrNull()?.let { LastRender(dir, q, mp4, it) }
    }

    /** Plays [last] (a render found after a restart) in another app; only while its project is open. */
    fun openLast(last: LastRender) {
        if (session.open?.dir != last.projectDir) return
        result(share?.open(last.output, MP4) ?: PlatformResult.Unsupported(NO_SHARE))
    }

    /** Share sheet for [last]; only while its project is open. */
    /** Sync check: the warning recorded beside the finished video at [output], or null. */
    fun syncWarning(output: String): UiNotice? = SyncWarnings.read(fs, output)

    fun shareLast(last: LastRender) {
        if (session.open?.dir != last.projectDir) return
        result(share?.share(last.output, MP4, shareTitle(UiText.EXPORT_SHARE_VIDEO)) ?: PlatformResult.Unsupported(NO_SHARE))
    }

    /**
     * Makes the Exact-frame thumbnails: up to [max] stills of the open recap, spread over captions (else
     * clips), each made by the export compiler one after another and shown as it comes. Bound to the project it was
     * started in: a switch to another project drops them; a newer request replaces them.
     */
    fun makeThumbnails(max: Int = THUMBS) {
        val open = session.open ?: return
        if (!isRecap(open.project) || _state.value.thumbs?.let { it.working && it.projectDir == open.dir } == true) return
        val fingerprint = frames.fingerprint(open) ?: return say(NO_RECAP_JOB)
        val times = frames.sampleTimes(max, open)
        if (times.isEmpty()) return say(NO_RECAP_JOB)
        val start = ExportThumbs(open.dir, fingerprint, times)
        _state.value = _state.value.copy(thumbs = start, message = null, notice = null)
        scope.launch {
            val made = mutableListOf<RecapFrames.Frame>()
            for (t in times) {
                val r = withContext(Dispatchers.Default) { frames.frame(t, open = open) }
                val cur = _state.value.thumbs?.takeIf { it.projectDir == open.dir && it.times == times && it.working } ?: return@launch
                if (session.open?.dir != open.dir) {
                    _state.value = _state.value.copy(thumbs = null)
                    return@launch
                }
                when (r) {
                    is RecapFrames.Result.Ok -> {
                        made += r.frame
                        _state.value = _state.value.copy(thumbs = cur.copy(frames = made.toList()))
                    }
                    is RecapFrames.Result.Failed -> {
                        _state.value = _state.value.copy(thumbs = cur.copy(working = false, failed = r.reason))
                        return@launch
                    }
                }
            }
            _state.value.thumbs?.takeIf { it.projectDir == open.dir && it.times == times }?.let {
                _state.value = _state.value.copy(thumbs = it.copy(working = false))
            }
        }
    }

    /**
     * Makes the Publish Kit thumbnail `exports/export.thumb.jpg`: the export-size frame at [atMs] (default:
     * the time of the last thumbnail, else the first caption) with the saved title as a TEXT layer, no captions.
     * Written whole (temporary file + move) with a record of what it shows, so a reopen can tell when it is stale.
     */
    fun makePublishThumbnail(atMs: Long? = null) {
        val open = session.open ?: return
        if (!isRecap(open.project)) return
        val previous = _state.value.publishThumb?.takeIf { it.projectDir == open.dir }
        if (previous?.working == true) return
        val title = open.project.recap?.publishKit?.title?.trim().orEmpty()
        if (title.isEmpty()) return say("Write the video title and press Save first.", UiNotice(UiText.EXPORT_WRITE_TITLE_FIRST))
        val fingerprint = frames.fingerprint(open) ?: return say(NO_RECAP_JOB)
        val at = atMs ?: previous?.atMs ?: frames.firstTime(open) ?: return say(NO_RECAP_JOB)
        val exports = joinPath(open.dir, EXPORTS_DIR)
        val file = joinPath(open.dir, PublishKitText.thumbPath(EXPORT_NAME))
        val working = PublishThumb(open.dir, file, at, title, frame = previous?.frame, working = true)
        _state.value = _state.value.copy(publishThumb = working, message = null, notice = null)
        scope.launch {
            val still = joinPath(joinPath(open.dir, RecapFrames.FRAMES_DIR), "thumb-$at.jpg")
            val r = withContext(Dispatchers.Default) { frames.thumbnail(open, at, title, still) }
            if (session.open?.dir != open.dir || _state.value.publishThumb !== working) return@launch
            val saved = (r as? RecapFrames.Result.Ok)?.let { ok ->
                runCatching {
                    withContext(Dispatchers.Default) {
                        fs.createDirectories(exports)
                        fs.writeDurably("$file.tmp", ok.frame.bytes)
                        fs.atomicMove("$file.tmp", file)
                        val record = PublishThumbRecord(title, at, fingerprint, ok.frame.bytes.size.toLong())
                        fs.writeDurably(thumbRecordPath(file), CoreJson.encodeToString(PublishThumbRecord.serializer(), record).encodeToByteArray())
                    }
                    RecapFrames.Frame(at, file, ok.frame.bytes)
                }
            }
            _state.value = when {
                saved?.isSuccess == true -> _state.value.copy(publishThumb = working.copy(frame = saved.getOrThrow(), working = false))
                saved != null -> _state.value.copy(publishThumb = working.copy(working = false, failed = "Cannot save the thumbnail: ${saved.exceptionOrNull()?.message}"))
                else -> _state.value.copy(publishThumb = working.copy(working = false, failed = (r as RecapFrames.Result.Failed).reason))
            }
        }
    }

    /** Share sheet for the saved thumbnail; only the open project's own file. */
    fun sharePublishThumbnail() {
        val open = session.open ?: return
        val thumb = _state.value.publishThumb?.takeIf { it.projectDir == open.dir && it.frame != null && !it.working } ?: return
        if (!fs.exists(thumb.file)) return say("The thumbnail file is gone; make it again.", UiNotice(UiText.EXPORT_THUMB_GONE))
        result(share?.share(thumb.file, JPEG, shareTitle(UiText.EXPORT_SHARE_THUMB)) ?: PlatformResult.Unsupported(NO_SHARE))
    }

    /** The thumbnail saved in [open]'s exports with its record: stale when the title or the picture changed since. */
    private fun savedPublishThumb(open: OpenProject, kit: PublishKit, fingerprint: String?): PublishThumb? {
        val file = joinPath(open.dir, PublishKitText.thumbPath(EXPORT_NAME))
        val bytes = runCatching { fs.read(file) }.getOrNull() ?: return null
        val record = runCatching {
            CoreJson.decodeFromString(PublishThumbRecord.serializer(), fs.read(thumbRecordPath(file)).decodeToString())
        }.getOrNull()?.takeIf { it.bytes == bytes.size.toLong() }
        val atMs = record?.atMs ?: 0L
        val stale = record == null || record.title != kit.title.trim() || record.fingerprint != fingerprint
        return PublishThumb(open.dir, file, atMs, record?.title ?: kit.title.trim(), RecapFrames.Frame(atMs, file, bytes), stale = stale)
    }

    /** Updates the Publish Kit for the current Recap project. */
    fun setPublishKit(kit: PublishKit) {
        val open = session.open ?: return
        session.save(open.project.copy(recap = open.project.recap?.copy(publishKit = kit)))
        refresh()
    }

    /** Copies [text] to the clipboard; shows a message on success/failure. */
    fun copyPublishText(text: String, label: String) {
        val cb = clipboard ?: return say("Clipboard is not available here", UiNotice(UiText.CLIPBOARD_UNAVAILABLE))
        val field: Any = when (label) {
            "title" -> UiNotice(UiText.TITLE)
            "description" -> UiNotice(UiText.DESCRIPTION)
            "hashtags" -> UiNotice(UiText.V3_HASHTAGS)
            "chapters" -> UiNotice(UiText.V3_CHAPTERS)
            else -> label
        }
        when (cb.copyText(text)) {
            is io.github.alalkipgen.autoflow.platform.PlatformResult.Ok -> say("Copied $label", UiNotice(UiText.COPIED_FIELD, "field" to field))
            is io.github.alalkipgen.autoflow.platform.PlatformResult.Failed -> say("Cannot copy $label", UiNotice(UiText.COPY_FAILED_FIELD, "field" to field))
            is io.github.alalkipgen.autoflow.platform.PlatformResult.Unsupported -> say("Clipboard is not supported here", UiNotice(UiText.CLIPBOARD_UNSUPPORTED))
        }
    }

    /** Writes and shares the publish text file for the current Recap export. */
    suspend fun sharePublishFile(exportName: String) {
        val open = session.open ?: return
        val saved = open.project.recap?.publishKit ?: return
        val kit = PublishKitText.withChapters(saved, recapExport(open)?.chapters.orEmpty())
        val path = joinPath(open.dir, PublishKitText.path(exportName))
        try {
            fs.createDirectories(joinPath(open.dir, "exports"))
            fs.writeDurably(path, PublishKitText.file(kit).encodeToByteArray())
            result(share?.share(path, "text/plain", shareTitle(UiText.EXPORT_SHARE_KIT)) ?: io.github.alalkipgen.autoflow.platform.PlatformResult.Unsupported(NO_SHARE))
        } catch (e: Exception) {
            say("Cannot write publish file: ${e.message}", UiNotice(UiText.EXPORT_PUBLISH_FAILED, "detail" to e.message))
        }
    }

    /** Sets the [ExportQuality] for the current Recap project and refreshes the screen. */
    fun setRecapQuality(q: ExportQuality) {
        val open = session.open ?: return
        session.save(open.project.copy(recap = open.project.recap?.copy(quality = q)))
        refresh()
    }

    /** Queues a Preview (540p) or Export (1080p) render of the open project. */
    fun render(quality: Quality) {
        refresh()
        val q = queue ?: return
        val open = session.open ?: return
        if (!_state.value.canRender) return
        val font = frames.font()
        val fontsDir = RecapFrames.FONTS_DIR
        // The font, Pyidaungsu and a font for each caption character neither has, into `.cache/fonts` ([RecapFrames.installFont]).
        fun install(job: RenderJob): String? = frames.installFont(open, font, job.graph.overlays.joinToString("\n") { it.text })
        val name = if (quality == Quality.PREVIEW) PREVIEW_NAME else EXPORT_NAME
        if (isRecap(open.project)) {
            // Takes saved without their onset are measured (and saved) before the render.
            val measured = frames.withOnsets(open)
            // The movie's music & effects (a `voice-removal` task first, reused when made before);
            // where it cannot run now, the movie's own sound, and the step says why.
            val (removal, fallback) = movieRemoval(measured)
            val job = frames.job(measured, quality, font?.family, joinPath(EXPORTS_DIR, name), "${measured.project.name} · ${label(quality)}",
                movieSound = removal?.output)
                ?: return say("The recap script cannot be read.", UiNotice(UiText.EXPORT_SCRIPT_UNREADABLE))
            install(job)?.let { return say(it) }
            if (removal == null) return start(q, job, measured, quality, name, fallback)
            return removeThenStart(q, removal, job, measured, quality, name)
        }
        val song = session.songPath()?.let { relative(open.dir, it) }
        val job = ProjectRender.job(
            open.project, open.dir, quality, song, { videoFile(open, it) }, font?.family, fontsDir,
            outputName = joinPath(EXPORTS_DIR, name),
            title = "${open.project.name} · ${label(quality)}",
            timings = timings(),
            fit = lyricFit(), markAspect = markAspect(open), minCueMs = config.subtitles.minCueMs,
        )
        install(job)?.let { return say(it) }
        val timeline = CoreJson.encodeToJsonElement(RenderGraph.serializer(), job.graph)
        (session.save(open.project.copy(timeline = timeline)) as? CoreResult.Err)?.let { return say(it.error.message) }
        start(q, job, open, quality, name)
    }

    private fun start(q: RenderQueue, job: RenderJob, open: OpenProject, quality: Quality, name: String, removeFallback: UiNotice? = null) {
        val id = q.enqueue(job)
        val run = ExportRun(open.dir, quality, id, joinPath(joinPath(open.dir, EXPORTS_DIR), "$name.mp4"), RenderState.Queued,
            removeFallback = removeFallback)
        begin(run)
        watch(open.dir) {
            q.observe(id).transformWhile { emit(it); !it.finished }.collect { st ->
                follow(open.dir, id, st, preview = quality == Quality.PREVIEW && st.finished)
                if (st is RenderState.Done) learnPace(open)
            }
        }
    }

    /** Voice pace: the rendered project's current takes, from its own folder (each set of takes counts once). */
    private fun learnPace(open: OpenProject) {
        val store = voicePace ?: return
        val recap = open.project.recap ?: return
        val story = frames.story(open) ?: return
        runCatching { store.record(io.github.alalkipgen.autoflow.core.recap.VoicePace.samples(recap, story, frames.lexicon?.value ?: io.github.alalkipgen.autoflow.core.recap.Lexicon.EMPTY)) }
    }

    /** [run] is its project's new run; the screen shows it (without the last message) while that project is shown. */
    private fun begin(run: ExportRun) {
        runs.update { it + (run.projectDir to run) }
        _state.update { s -> if (s.projectDir == run.projectDir) s.copy(run = run, message = null, notice = null) else s }
    }

    /** The run [id] of project [dir] is now in [state] (nothing when a newer run of that project replaced it). */
    private fun follow(dir: String, id: String, state: RenderState, preview: Boolean = false) {
        val updated = runs.value[dir]?.takeIf { it.id == id }?.copy(state = state) ?: return
        runs.update { m -> if (m[dir]?.id == id) m + (dir to updated) else m }
        _state.update { s ->
            if (s.projectDir != dir) s
            else s.copy(run = updated, preview = if (preview) existingPreview(dir, updated) else s.preview)
        }
    }

    /** Follows project [dir]'s run in [block], in place of that project's earlier observer only. */
    private fun watch(dir: String, block: suspend CoroutineScope.() -> Unit) {
        watchers.remove(dir)?.cancel()
        watchers[dir] = scope.launch(block = block)
    }

    /**
     * The voice-removal task for the recap's movie when its sound plays as music & effects and removal can
     * run now (null otherwise), and, when it cannot, why the movie keeps its own sound.
     */
    private fun movieRemoval(open: OpenProject): Pair<io.github.alalkipgen.autoflow.media.render.MediaTaskJob?, UiNotice?> {
        val recap = open.project.recap ?: return null to null
        val movie = recap.movie ?: return null to null
        if (!recap.audio.removeVoices || recap.movieVolume <= 0 || !movie.hasAudio) return null to null
        val status = removals?.refresh() ?: io.github.alalkipgen.autoflow.ui.ondevice.VoiceRemovalStatus.Unavailable
        val task = if (status == io.github.alalkipgen.autoflow.ui.ondevice.VoiceRemovalStatus.Ready)
            removals?.task(movie.file, movie.sizeBytes, movie.durationMs, movie.audioLeadMs) else null
        return task to (if (task == null) removeFallback(status) else null)
    }

    /** Why the recap's movie keeps its own sound instead of its music & effects, from voice removal's [status]. */
    private fun removeFallback(status: io.github.alalkipgen.autoflow.ui.ondevice.VoiceRemovalStatus): UiNotice = when (status) {
        is io.github.alalkipgen.autoflow.ui.ondevice.VoiceRemovalStatus.LowMemory -> UiNotice(UiText.RECAP_REMOVE_LOW_MEMORY,
            "free" to io.github.alalkipgen.autoflow.ui.ondevice.sizeText(status.free),
            "need" to io.github.alalkipgen.autoflow.ui.ondevice.sizeText(io.github.alalkipgen.autoflow.core.ondevice.VoiceRemoval.MEMORY_BYTES))
        io.github.alalkipgen.autoflow.ui.ondevice.VoiceRemovalStatus.Unavailable -> UiNotice(UiText.RECAP_REMOVE_NO_ENGINE)
        else -> UiNotice(UiText.RECAP_REMOVE_NO_MODELS)
    }

    /**
     * The voice-removal [task] runs first on the queue (progress and Cancel on this step, a Jobs row), then the
     * recap [job] that reads its music & effects; a removal that fails or is cancelled stops there and says so.
     * The recap render starts when the removal is done whichever project is open then.
     */
    private fun removeThenStart(q: RenderQueue, task: io.github.alalkipgen.autoflow.media.render.MediaTaskJob, job: RenderJob,
        open: OpenProject, quality: Quality, name: String) {
        val id = q.enqueue(task.toRenderJob("${open.project.name} · ${UiText.RECAP_EXPORT_REMOVING.text(uiLanguage())}", open.dir))
        val run = ExportRun(open.dir, quality, id, joinPath(joinPath(open.dir, EXPORTS_DIR), "$name.mp4"), RenderState.Queued, removing = true)
        begin(run)
        watch(open.dir) {
            var end: RenderState = RenderState.Queued
            q.observe(id).transformWhile { emit(it); !it.finished }.collect { st ->
                end = st
                // Done is not shown: the recap render takes the step over at once (its file is not the removal's).
                if (st !is RenderState.Done) follow(open.dir, id, st)
            }
            if (end is RenderState.Done && runs.value[open.dir]?.id == id) start(q, job, open, quality, name)
        }
    }

    private fun isRecap(p: Project) = p.mode == Mode.MOVIE_RECAP && p.recap != null

    private fun recapStory(): RecapStory? =
        session.open?.project?.recap?.story?.let { (session.readJson(it, RecapStory.serializer()) as? CoreResult.Ok)?.value }

    private fun recapExport(open: OpenProject): RecapExport? {
        if (!isRecap(open.project)) return null
        val recap = open.project.recap!!
        val story = recapStory()
        // v2 rules: fit rows by block id with every clip and the chosen take — what the render plays.
        val lexicon = frames.lexicon?.value ?: io.github.alalkipgen.autoflow.core.recap.Lexicon.EMPTY
        val gate = RecapRulesV2.canRender(recap, story, lexicon)
        val rows = story?.takeIf { RecapRulesV2.isCurrent(recap, it) }?.let { RecapFit.rows(recap, it, lexicon, config.smartFit) }.orEmpty()
        return RecapExport(
            segments = rows.size,
            voiced = rows.count { it.takeMs != null },
            durationMs = RecapFit.totalMs(rows),
            movieFile = session.moviePath()?.substringAfterLast('/'),
            burnCaptions = recap.burnCaptions,
            looks = recap.looks.size,
            movieVolume = recap.movieVolume,
            removeVoices = recap.audio.removeVoices && recap.movieVolume > 0 && recap.movie?.hasAudio != false,
            blocker = gate.blockers.firstOrNull()?.text() ?: if (recap.movie == null) "Import the movie first (Movie Recap → 1 · Movie)." else null,
            quality = recap.quality,
            publishKit = recap.publishKit ?: PublishKit(),
            preflight = PreflightCheck.check(recap, story, lexicon, config.smartFit,
                story?.let { quality?.of(open.dir, recap, it, lexicon, config.smartFit, lastMix(open.dir)) } ?: PreflightCheck.Quality()),
            workflowBlocker = gate.blockers.firstOrNull(),
            chapters = if (rows.isEmpty() || story == null) emptyList()
            else PublishKitText.chaptersFromBlocks(rows.map { it.clipMs }, story.blocks.map { it.textMy }),
        )
    }

    /**
     * What a Music Video render of the open project will show, for the Preview page — the render's own
     * [ProjectRender.graph] (clips in shot order, pending cards, lyric overlays, song) with absolute files. Nothing is
     * rendered or saved. Null in a Movie Recap project or with no project open.
     */
    internal fun musicPreview(): MusicPreview? {
        val open = session.open ?: return null
        if (isRecap(open.project)) return null
        val files = mutableMapOf<ArtifactId, String>()
        val graph = ProjectRender.graph(open.project, Quality.PREVIEW, session.songPath(),
            { id -> videoFile(open, id)?.let { joinPath(open.dir, it) }?.also { files[id] = it } }, frames.font()?.family, timings(),
            lyricFit(), markAspect(open), config.subtitles.minCueMs)
        return MusicPreview(graph, files, session.songPath()?.takeIf { fs.exists(it) })
    }

    /**
     * The Music Video lyric fit saved in the project settings — lines on screen (0 = [BurnFit.auto] for the
     * ratio: landscape 1, else 2) and line length. Preview and Export use the same fit.
     */
    fun lyricFit(): BurnFit {
        val s = session.open?.project?.settings ?: return BurnFit(2, BurnLength.LONG)
        val out = RenderPresets.export(s.ratio)
        return BurnFit.saved(s.lyricLines, s.lyricLength, out.width, out.height)
    }

    /** Saves [fit] as the project's Music Video lyric fit. */
    fun setLyricFit(fit: BurnFit) {
        val open = session.open ?: return
        val settings = open.project.settings.copy(lyricLines = fit.lines.coerceIn(1, 2), lyricLength = fit.length.name)
        if (settings == open.project.settings) return
        (session.save(open.project.copy(settings = settings)) as? CoreResult.Err)?.let { say(it.error.message) }
    }

    private val _lyricLook = MutableStateFlow(0)
    /** Counts lyric style / position changes, so Style & Preview redraws with the saved look. */
    val lyricLook: StateFlow<Int> = _lyricLook.asStateFlow()

    /** The Music Video lyric style saved in the project (white with an outline until chosen). */
    override fun currentStyle(): io.github.alalkipgen.autoflow.core.recap.CaptionStyle =
        session.open?.project?.settings?.lyricStyle ?: io.github.alalkipgen.autoflow.core.recap.CaptionStyle()

    override fun setCaptionStyle(f: (io.github.alalkipgen.autoflow.core.recap.CaptionStyle) -> io.github.alalkipgen.autoflow.core.recap.CaptionStyle) =
        saveSettings { it.copy(lyricStyle = f(currentStyle())) }

    fun lyricPosition(): io.github.alalkipgen.autoflow.core.model.LyricPosition =
        session.open?.project?.settings?.lyricPosition ?: io.github.alalkipgen.autoflow.core.model.LyricPosition.BOTTOM

    /** Bottom / Middle / Top — always inside the safe area. */
    fun setLyricPosition(position: io.github.alalkipgen.autoflow.core.model.LyricPosition) = saveSettings { it.copy(lyricPosition = position) }

    /** The song's fade in / out, volume and the section dissolve, saved in the project. */
    fun songSound(): io.github.alalkipgen.autoflow.core.model.ProjectSettings =
        session.open?.project?.settings ?: io.github.alalkipgen.autoflow.core.model.ProjectSettings()
    fun setSongFadeIn(ms: Int) = saveSettings { it.copy(songFadeInMs = ms.coerceIn(0, MAX_FADE_MS)) }
    fun setSongFadeOut(ms: Int) = saveSettings { it.copy(songFadeOutMs = ms.coerceIn(0, MAX_FADE_MS)) }
    fun setSongVolume(volume: Double) = saveSettings { it.copy(songVolume = volume.coerceIn(0.0, 2.0)) }
    fun setSectionDissolve(on: Boolean) = saveSettings { it.copy(sectionDissolve = on) }

    /** The title / end card's text (trimmed; "" = none) and line karaoke, saved in the project. */
    fun setCards(title: String, end: String) = saveSettings { it.copy(titleCard = title.trim(), endCard = end.trim()) }
    fun setKaraoke(on: Boolean) = saveSettings { it.copy(karaoke = on) }
    fun setWordKaraoke(on: Boolean) = saveSettings { it.copy(wordKaraoke = on) }

    private fun saveSettings(f: (io.github.alalkipgen.autoflow.core.model.ProjectSettings) -> io.github.alalkipgen.autoflow.core.model.ProjectSettings) {
        val open = session.open ?: return
        val settings = f(open.project.settings)
        if (settings == open.project.settings) return
        (session.save(open.project.copy(settings = settings)) as? CoreResult.Err)?.let { say(it.error.message); return }
        _lyricLook.value++
    }

    // ── Watermark and Brand Kit, the Dubbing cards' actions saved in `settings.mvWatermark` ──────

    private val _brand = MutableStateFlow(MvBrandUi())
    /** What the watermark / Brand Kit cards last answered, for the open project. */
    val brand: StateFlow<MvBrandUi> = _brand.asStateFlow()
    override val brandSession: ProjectSession get() = session
    override val brandFs: FileSystem get() = fs
    override val brandLibrary get() = library
    override val brandPicker get() = picker
    override val brandScope: CoroutineScope get() = scope
    override fun brandLanguage() = uiLanguage()
    override fun watermark(open: OpenProject?): io.github.alalkipgen.autoflow.core.model.DubWatermark? = open?.project?.settings?.mvWatermark
    override fun writeMark(f: (io.github.alalkipgen.autoflow.core.model.DubWatermark?) -> io.github.alalkipgen.autoflow.core.model.DubWatermark?) =
        saveSettings { it.copy(mvWatermark = f(it.mvWatermark)) }
    override fun brandStyle(open: OpenProject) = open.project.settings.lyricStyle ?: io.github.alalkipgen.autoflow.core.recap.CaptionStyle()
    override fun writeKitStyle(style: io.github.alalkipgen.autoflow.core.recap.CaptionStyle?, mark: io.github.alalkipgen.autoflow.core.model.DubWatermark?) =
        saveSettings { it.copy(lyricStyle = style ?: it.lyricStyle, mvWatermark = mark ?: it.mvWatermark) }
    override fun markSaid(dir: String, notice: UiNotice?, ok: Boolean) =
        _brand.update { (if (it.dir == dir) it else MvBrandUi(dir)).copy(markNotice = notice, markOk = ok) }
    override fun kitSaid(dir: String, notice: UiNotice?, ok: Boolean) =
        _brand.update { (if (it.dir == dir) it else MvBrandUi(dir)).copy(kitNotice = notice, kitOk = ok) }

    /** The watermark image's height / width (1 until it can be read), so preview and export place it the same. */
    private fun markAspect(open: OpenProject): Float = watermarkBytes(open)?.let { b ->
        runCatching { io.github.alalkipgen.autoflow.ui.components.decodeImage(b) }.getOrNull()?.takeIf { it.width > 0 }?.let { it.height.toFloat() / it.width }
    } ?: 1f

    /** The saved line timings when they still match the lyrics, else null (per-shot lyrics). */
    private fun timings(): List<LyricLine>? =
        session.readLyricTimings()?.takeIf { LyricSync.matches(it, session.readLyrics()) }?.lines?.takeIf { it.isNotEmpty() }

    fun cancel() {
        val run = _state.value.run?.takeIf { !it.state.finished } ?: return
        queue?.cancel(run.id)
    }

    /** Plays the finished mp4 in another app. */
    fun open() {
        val file = finished() ?: return
        result(share?.open(file, MP4) ?: PlatformResult.Unsupported(NO_SHARE))
    }

    /** Share sheet for the finished mp4. */
    fun share() {
        val file = finished() ?: return
        result(share?.share(file, MP4, shareTitle(UiText.EXPORT_SHARE_VIDEO)) ?: PlatformResult.Unsupported(NO_SHARE))
    }

    /**
     * Copies the finished mp4 into the phone's gallery (Movies/AutoFlow) as `<project>-export-<n>.mp4`, so it shows
     * in the Gallery without Share…; the file in `exports/` stays. The name carries the render's finish count so a
     * newer render does not replace an older copy the user may already have sent.
     */
    fun saveToGallery() {
        val run = _state.value.run ?: return
        val file = finished() ?: return
        val fs = share ?: return say(NO_SHARE)
        if (_state.value.savingToGallery) return
        val name = galleryName(_state.value.projectName ?: "AutoFlow", run)
        _state.value = _state.value.copy(savingToGallery = true, message = null, notice = null)
        scope.launch {
            val r = fs.saveToGallery(file, MP4, name)
            _state.update { s ->
                // The answer is said in the project it was asked in; another project shown meanwhile only stops waiting.
                if (s.projectDir != run.projectDir) s.copy(savingToGallery = false)
                else when (r) {
                    is PlatformResult.Ok -> s.copy(savingToGallery = false, message = UiText.EXPORT_GALLERY_SAVED.en.replace("{path}", r.value), notice = UiNotice(UiText.EXPORT_GALLERY_SAVED, "path" to r.value), messageOk = true)
                    is PlatformResult.Failed -> s.copy(savingToGallery = false, message = r.reason, notice = UiNotice(UiText.RESULT_DETAIL, "detail" to r.reason), messageOk = false)
                    is PlatformResult.Unsupported -> s.copy(savingToGallery = false, message = r.reason, notice = UiNotice(UiText.RESULT_DETAIL, "detail" to r.reason), messageOk = false)
                }
            }
        }
    }

    private fun finished(): String? = (_state.value.run?.state as? RenderState.Done)?.output

    private fun result(r: PlatformResult<Unit>) {
        when (r) {
            is PlatformResult.Ok -> say(null)
            is PlatformResult.Failed -> say(r.reason)
            is PlatformResult.Unsupported -> say(r.reason)
        }
    }

    private fun say(message: String?, notice: UiNotice? = null) {
        val token = notice ?: when (message) {
            null -> null
            NO_SHARE -> UiNotice(UiText.EXPORT_NO_SHARE)
            NO_RECAP_JOB -> UiNotice(UiText.EXPORT_IMPORT_SCRIPT)
            else -> UiNotice(UiText.RESULT_DETAIL, "detail" to message)
        }
        _state.value = _state.value.copy(message = message, notice = token, messageOk = false)
    }

    private fun shareTitle(key: UiText): String = key.text(UiLanguage.fromCode(settings.state.value.uiLanguage))

    private fun videoFile(open: OpenProject, id: ArtifactId): String? {
        val artifact = (session.artifacts()?.get(id) as? CoreResult.Ok)?.value ?: return null
        val rel = joinPath(ArtifactStore.ARTIFACTS_DIR, artifact.file)
        return rel.takeIf { fs.exists(joinPath(open.dir, it)) }
    }

    private fun relative(dir: String, path: String): String = path.removePrefix(dir.trimEnd('/') + "/")

    companion object {
        const val EXPORTS_DIR = "exports"
        const val PREVIEW_NAME = "preview"
        const val EXPORT_NAME = "export"
        const val MP4 = "video/mp4"
        const val JPEG = "image/jpeg"
        /** Exact-frame thumbnails on the Export screen. */
        const val THUMBS = 6
        const val NO_RECAP_JOB = "Import the movie and write the script first."

        /** `exports/export.thumb.jpg` → `exports/export.thumb.json`. */
        internal fun thumbRecordPath(jpg: String): String = jpg.removeSuffix(".jpg") + ".json"
        const val NO_QUEUE = "Rendering is not available in this version on this computer yet (Android renders in the background)."
        const val NO_SHARE = "Opening and sharing files is not available here; the video is in the project's exports folder."

        /**
         * Gallery file name: the project name (letters, digits, Burmese kept; others → "-"), the kind and the render
         * id, e.g. `ဟယ်လို-export-job3.mp4`. MediaStore adds " (1)" itself if the name is taken.
         */
        fun galleryName(project: String, run: ExportRun): String {
            val safe = project.map { if (it.isLetterOrDigit() || it.code in 0x1000..0x109F) it else '-' }.joinToString("")
                .trim('-').ifEmpty { "AutoFlow" }.take(60)
            val kind = if (run.quality == Quality.PREVIEW) PREVIEW_NAME else EXPORT_NAME
            val id = run.id.filter { it.isLetterOrDigit() }.takeLast(12)
            return "$safe-$kind-$id.mp4"
        }

        fun label(quality: Quality, language: UiLanguage = UiLanguage.ENGLISH): String =
            (if (quality == Quality.PREVIEW) UiText.PREVIEW_BUTTON else UiText.EXPORT_LABEL).text(language)

        /** Display label for an [ExportQuality] chip. */
        fun label(exportQuality: ExportQuality, language: UiLanguage = UiLanguage.ENGLISH): String = exportQuality.uiLabel(language)
    }
}
