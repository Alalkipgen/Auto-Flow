package io.github.alalkipgen.autoflow.ui.subtitles

import io.github.alalkipgen.autoflow.core.config.ToolsConfig
import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.core.io.joinPath
import io.github.alalkipgen.autoflow.core.model.ArtifactId
import io.github.alalkipgen.autoflow.core.model.SourceVideo
import io.github.alalkipgen.autoflow.core.subtitles.ExportBlock
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleChecks
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleDoc
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleExport
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleOps
import io.github.alalkipgen.autoflow.core.subtitles.TextChoice
import io.github.alalkipgen.autoflow.core.getOrNull
import io.github.alalkipgen.autoflow.core.recap.SrtCue
import io.github.alalkipgen.autoflow.core.recap.Transcript
import io.github.alalkipgen.autoflow.core.text.WordSpan
import io.github.alalkipgen.autoflow.core.text.WordTiming
import io.github.alalkipgen.autoflow.media.probe.MediaProbe
import io.github.alalkipgen.autoflow.core.model.SubtitlesTool
import io.github.alalkipgen.autoflow.core.recap.CaptionPlace
import io.github.alalkipgen.autoflow.core.recap.CaptionSize
import io.github.alalkipgen.autoflow.core.recap.CaptionStyle
import io.github.alalkipgen.autoflow.media.render.BurnLook
import io.github.alalkipgen.autoflow.media.render.BurnSize
import io.github.alalkipgen.autoflow.media.render.BurnFit
import io.github.alalkipgen.autoflow.ui.dubbing.CaptionStyleEditor
import io.github.alalkipgen.autoflow.ui.dubbing.CaptionStyles
import io.github.alalkipgen.autoflow.ui.recap.CaptionLookPreset
import io.github.alalkipgen.autoflow.ui.recap.matchingCaptionPreset
import io.github.alalkipgen.autoflow.media.render.FontInfo
import io.github.alalkipgen.autoflow.media.render.MediaTaskJob
import io.github.alalkipgen.autoflow.media.render.RenderState
import io.github.alalkipgen.autoflow.media.render.SubtitleBurn
import io.github.alalkipgen.autoflow.media.render.Overlay
import io.github.alalkipgen.autoflow.media.tool.ToolExec
import io.github.alalkipgen.autoflow.platform.FileShare
import io.github.alalkipgen.autoflow.platform.PlatformResult
import io.github.alalkipgen.autoflow.ui.export.RecapFrames
import io.github.alalkipgen.autoflow.ui.i18n.UiNotice
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.media.MediaTaskRun
import io.github.alalkipgen.autoflow.ui.media.MediaTasks
import io.github.alalkipgen.autoflow.ui.media.MediaTools
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import io.github.alalkipgen.autoflow.ui.shell.SUBTITLES_SCREEN
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.coroutines.cancellation.CancellationException

/**
 * The video part of the export dialog: the last started burn ([output]) and why one did not start. The look, size,
 * Caption Place and Caption Fit are saved in the project (`subtitles.burnStyle`, `burnLines`, `burnLength`);
 * [revision] changes with them so the preview redraws.
 */
data class SubtitleBurnUi(val output: String? = null, val notice: UiNotice? = null, val ok: Boolean = false, val checking: Boolean = false,
    val frame: BurnFrame? = null, val revision: Int = 0)

/** A checked frame: line index [line] at [atMs], PNG [bytes]. */
class BurnFrame(val line: Int, val atMs: Long, val bytes: ByteArray)

/**
 * "Video with subtitles" (docs/specs/subtitles.md, Export): the saved version in the chosen language
 * burned into the source video as a [MediaTaskJob] — Jobs row, real progress, Cancel. Pre-flight: no lines / bad
 * times (as `.srt`), and a Burmese burn needs a Burmese font (Settings → Fonts or built in). The font is copied into
 * the project's `.cache/fonts` like the Recap export; the `.ass` goes to `.cache/burn/` (not an artifact). Output
 * `exports/<project>-<lang>-<version>-<look>-<size>-<lines>l-<length>.mp4`: the same choice gives the same file, never overwritten.
 */
class SubtitleBurnModel(
    private val session: ProjectSession,
    private val fs: FileSystem,
    private val tasks: MediaTasks,
    private val frames: RecapFrames? = null,
    private val media: MediaTools? = null,
    private val config: ToolsConfig = ToolsConfig(),
    private val share: FileShare? = null,
    private val audioCodec: (suspend (file: String, dir: String) -> String?)? = null,
) : CaptionStyleEditor {
    private val _state = MutableStateFlow(SubtitleBurnUi())
    private val starting = kotlinx.coroutines.sync.Mutex()
    val state: StateFlow<SubtitleBurnUi> = _state.asStateFlow()

    /** The burned captions' caption style (Movie Recap's / Dubbing's): the project's, else Clean, Medium, at the bottom. */
    fun style(): CaptionStyle = session.open?.project?.subtitles?.burnStyle ?: CaptionStyle()

    override fun currentStyle(): CaptionStyle = style()

    /** A new caption style, saved in the project; the checked frame is dropped (it showed the old look). */
    override fun setCaptionStyle(f: (CaptionStyle) -> CaptionStyle) = setTool { it.copy(burnStyle = f(it.burnStyle ?: CaptionStyle())) }

    /** The open project's settings (Word karaoke). */
    fun projectSettings(): io.github.alalkipgen.autoflow.core.model.ProjectSettings =
        session.open?.project?.settings ?: io.github.alalkipgen.autoflow.core.model.ProjectSettings()

    /** Word karaoke on or off (the project's switch, shared with the other tools). */
    fun setWordKaraoke(on: Boolean) {
        val open = session.open ?: return
        if (run()?.state?.finished == false || open.project.settings.wordKaraoke == on) return
        session.update(open.dir, open.project.id) { p -> p.copy(settings = p.settings.copy(wordKaraoke = on)) }
        _state.value = _state.value.copy(notice = null, frame = null, revision = _state.value.revision + 1)
    }

    /**
     * Word karaoke, when the project has it on and the subtitles are what is said ([wordKaraokeShown]): a line's
     * syllables over its time — the on-device transcriber's word timing while the line is as it was heard, else spread
     * by their shape. Null = off.
     */
    private fun words(doc: SubtitleDoc, choice: TextChoice): ((SrtCue) -> List<WordSpan>?)? {
        if (session.open?.project?.settings?.wordKaraoke != true || !wordKaraokeShown(doc, choice)) return null
        val heard = doc.source.takeIf { it.startsWith("tx:") }?.let { session.readJson(ArtifactId(it.removePrefix("tx:")), Transcript.serializer()).getOrNull() }
            ?.lines.orEmpty().filter { it.words.isNotEmpty() }.associate { SrtCue(it.startMs, it.endMs, it.text) to it.words }
        return { c -> heard[c] ?: WordTiming.interpolate(c.text, c.startMs, c.endMs) }
    }

    /** Word karaoke is offered only for the language that is spoken: the original text (Burmese when the video is Burmese); never for a translation. */
    fun wordKaraokeShown(doc: SubtitleDoc, choice: TextChoice): Boolean =
        choice == TextChoice.ORIGINAL || choice == TextChoice.BURMESE && doc.lang?.startsWith("my") == true

    /** Clean / Boxed / Outline (the look presets); the size and place stay. */
    fun setLook(look: BurnLook) {
        val preset = when (look) { BurnLook.CLEAN -> CaptionLookPreset.CLEAN; BurnLook.BOXED -> CaptionLookPreset.BOXED; BurnLook.OUTLINE -> CaptionLookPreset.OUTLINE }
        setCaptionStyle { preset.style.copy(size = it.size, customSizeFactor = it.customSizeFactor, place = it.place) }
    }

    /** The look preset the style matches (for the render package), null = a custom look. */
    fun look(): BurnLook? = when (matchingCaptionPreset(style().copy(size = CaptionSize.M, customSizeFactor = null, place = null))) {
        CaptionLookPreset.CLEAN -> BurnLook.CLEAN
        CaptionLookPreset.BOXED -> BurnLook.BOXED
        CaptionLookPreset.OUTLINE -> BurnLook.OUTLINE
        null -> null
    }

    /** Small / Medium / Large, null = a custom size factor. */
    fun size(): BurnSize? = style().takeIf { it.customSizeFactor == null }?.size?.let {
        when (it) { CaptionSize.S -> BurnSize.SMALL; CaptionSize.M -> BurnSize.MEDIUM; CaptionSize.L -> BurnSize.LARGE }
    }

    /** The open project's folder (the choices' text fields start again in another project). */
    fun projectKey(): String? = session.open?.dir

    /** Choices can change: no burn of this card is running. */
    fun idle(): Boolean = run()?.state?.finished != false

    /** Lines on screen and line length (Caption Fit), saved in the project. */
    fun setFit(fit: BurnFit) = setTool { it.copy(burnLines = fit.lines, burnLength = fit.length.name) }

    /** The lines / line length the burn uses now: the project's choice, else by the video's frame. */
    fun fit(): BurnFit = session.open?.project?.subtitles.let { t ->
        BurnFit.saved(t?.burnLines ?: 0, t?.burnLength, t?.video?.width?.takeIf { it > 0 } ?: 1920, t?.video?.height?.takeIf { it > 0 } ?: 1080)
    }

    private fun setTool(f: (SubtitlesTool) -> SubtitlesTool) {
        val open = session.open ?: return
        val tool = open.project.subtitles ?: return
        if (run()?.state?.finished == false) return
        if (f(tool) == tool) return
        session.update(open.dir, open.project.id) { p -> p.copy(subtitles = p.subtitles?.let(f)) }
        _state.value = _state.value.copy(notice = null, frame = null, revision = _state.value.revision + 1)
    }

    /** Both languages: each line's original and its Burmese on top of each other (two stacked lines each, as Music Video). */
    private fun lines(choice: TextChoice, fit: BurnFit) = fit.lines * (if (choice == TextChoice.BOTH) 2 else 1)

    /**
     * The subtitles of [choice] exactly as Make video will burn them now (look, size, lines, line length;
     * [SubtitleBurn.overlays], the same call as the `.ass`), for the live preview before the render; with Word karaoke
     * when it is on and shown and [karaoke] (it reads the transcript: off the main thread).
     */
    fun previewOverlays(doc: SubtitleDoc, choice: TextChoice, karaoke: Boolean = true): List<Overlay> {
        val video = session.open?.project?.subtitles?.video
        val fit = fit()
        return SubtitleBurn.overlays(SubtitleOps.toSrt(doc, choice), video?.width?.takeIf { it > 0 } ?: 1920,
            video?.height?.takeIf { it > 0 } ?: 1080, frames?.fontFamily().orEmpty(), style(), fit.length, maxLines = lines(choice, fit),
            minCueMs = config.subtitles.minCueMs, words = if (karaoke) words(doc, choice) else null)
    }

    val runs: StateFlow<List<MediaTaskRun>> get() = tasks.runs

    /** The run writing the last started output, if any (it stays after it ends, so the card shows how). */
    fun run(): MediaTaskRun? = _state.value.output?.let(tasks::forOutput)

    fun cancel() { run()?.let { tasks.cancel(it.id) } }

    fun clearFrame() { _state.value = _state.value.copy(frame = null) }

    val sharesFiles: Boolean get() = share?.sharesFiles ?: false

    /** After Done: play, share, Save to Gallery (phone) or Open folder (desktop) — the finished file only. */
    fun open() = done()?.let { result(share?.open(it, MP4) ?: unsupported(it)) }
    fun share(title: String) = done()?.let { result(share?.share(it, MP4, title) ?: unsupported(it)) }
    fun openFolder() = done()?.let { result(share?.openFolder(it.substringBeforeLast('/')) ?: unsupported(it)) }
    suspend fun saveToGallery() {
        val path = done() ?: return
        when (val r = share?.saveToGallery(path, MP4, path.substringAfterLast('/')) ?: unsupported(path)) {
            is PlatformResult.Ok -> say(UiNotice(UiText.EXPORT_GALLERY_SAVED, "path" to r.value), ok = true)
            is PlatformResult.Failed -> say(UiNotice(UiText.RESULT_DETAIL, "detail" to r.reason))
            is PlatformResult.Unsupported -> say(UiNotice(UiText.RESULT_DETAIL, "detail" to r.reason))
        }
    }

    /** Sync check: the warning recorded beside the finished video at [output], or null. */
    fun syncWarning(output: String): UiNotice? = io.github.alalkipgen.autoflow.ui.export.SyncWarnings.read(fs, output)

    private fun done(): String? = (run()?.state as? RenderState.Done)?.output
    private fun unsupported(path: String) = PlatformResult.Unsupported("The file is in $path")
    private fun result(r: PlatformResult<Unit>) = when (r) {
        is PlatformResult.Ok -> say(null)
        is PlatformResult.Failed -> say(UiNotice(UiText.RESULT_DETAIL, "detail" to r.reason))
        is PlatformResult.Unsupported -> say(UiNotice(UiText.RESULT_DETAIL, "detail" to r.reason))
    }

    suspend fun start(doc: SubtitleDoc, version: ArtifactId?, choice: TextChoice) {
        // A second tap while the first is still reading the sound track would queue the same video twice.
        if (!starting.tryLock()) return
        try {
            if (run()?.state?.finished == false) return
            if (!tasks.available) return say(UiNotice(UiText.RESULT_DETAIL, "detail" to "This app cannot make videos here."))
            val p = prepare(doc, version, choice) ?: return
            val codec = if (!p.video.hasAudio) null else (audioCodec ?: ::probeAudio)(joinPath(p.dir, p.video.file), p.dir)
            val args = SubtitleBurn.args(p.video.file, p.ass, RecapFrames.FONTS_DIR, codec, config.burn.x264Preset, config.burn.crf)
            val task = MediaTaskJob(MediaTaskJob.SUBTITLE_BURN, args, "${SubtitleExport.EXPORTS_DIR}/${p.name}.mp4", p.video.durationMs)
            val started = tasks.start(task, p.dir, "${p.project} · ${UiText.SUB_EXPORT_VIDEO.en}", SUBTITLES_SCREEN) ?: return
            _state.value = _state.value.copy(output = started.output, notice = null)
        } finally {
            starting.unlock()
        }
    }

    /**
     * Check one frame: line [line]'s middle frame from the source with the same `.ass` and fonts as Make video
     * (`-ss -copyts`, Exact frame), written to `.cache/burn/` and shown before the long render.
     */
    suspend fun checkFrame(doc: SubtitleDoc, version: ArtifactId?, choice: TextChoice, line: Int) {
        val cue = doc.cues.getOrNull(line) ?: return
        if (_state.value.checking) return
        val runner = media?.runner
        val ffmpeg = media?.ffmpeg()
        if (runner == null || ffmpeg == null) return say(UiNotice(UiText.RESULT_DETAIL, "detail" to "ffmpeg is not available here."))
        val p = prepare(doc, version, choice) ?: return
        val at = (cue.startMs + cue.endMs) / 2
        val image = ".cache/burn/${p.name}-$at.png"
        _state.value = _state.value.copy(checking = true, frame = null, notice = null)
        var bytes: ByteArray? = null
        var failure: String? = null
        // Checking always ends, also on a cancel or an error, so Check one frame can be tapped again.
        try {
            val r = runner.run(listOf(ffmpeg, "-hide_banner") + SubtitleBurn.frameArgs(p.video.file, p.ass, RecapFrames.FONTS_DIR, at, image), p.dir,
                FRAME_TIMEOUT_MS, false) {}
            bytes = if (r is ToolExec.Done && r.exitCode == 0) runCatching { fs.read(joinPath(p.dir, image)) }.getOrNull() else null
            if (bytes == null) failure = when (r) {
                is ToolExec.Done -> r.tail.lastOrNull { it.isNotBlank() } ?: "ffmpeg exit ${r.exitCode}"
                is ToolExec.CannotStart -> r.message
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failure = e.message ?: e::class.simpleName ?: "error"
        } finally {
            _state.value = _state.value.copy(checking = false, frame = bytes?.let { BurnFrame(line, at, it) })
        }
        failure?.let { say(UiNotice(UiText.RESULT_DETAIL, "detail" to it)) }
    }

    private class Prepared(val dir: String, val project: String, val video: SourceVideo, val name: String, val ass: String)

    /** Pre-flight, the font into `.cache/fonts`, and the `.ass` of this choice in `.cache/burn/`; null = [say] why. */
    private fun prepare(doc: SubtitleDoc, version: ArtifactId?, choice: TextChoice): Prepared? {
        val open = session.open ?: return null
        val video = open.project.subtitles?.video ?: return null
        SubtitleChecks.exportBlocks(doc).firstOrNull()?.let { b ->
            say(UiNotice(if (b == ExportBlock.NO_LINES) UiText.SUB_EXPORT_NO_LINES else UiText.SUB_EXPORT_BAD_TIMES)); return null
        }
        val burmese = choice == TextChoice.BURMESE && doc.cues.any { !it.textMy.isNullOrBlank() }
        val font = frames?.font()
        if (font == null && burmese) { say(UiNotice(UiText.SUB_BURN_NO_FONT)); return null }
        val cues = SubtitleOps.toSrt(doc, choice)
        frames?.installFont(open, font, cues.joinToString("\n") { it.text })?.let { say(UiNotice(UiText.RESULT_DETAIL, "detail" to it)); return null }
        val style = style()
        val fit = fit()
        // The look's name (clean / boxed / outline, else a hash of the look), the size, the fit and the place, so another
        // choice makes another file.
        val look = matchingCaptionPreset(style.copy(size = CaptionSize.M, customSizeFactor = null, place = null))?.name?.lowercase()
            ?: CaptionStyles.lookSuffix(style.copy(place = null)).removePrefix("-")
        val place = style.place?.takeIf { it != CaptionPlace.DEFAULT }?.let { "-${it.anchor.name.lowercase()}${it.dx}x${it.dy}" }.orEmpty()
        val words = words(doc, choice)
        val name = SubtitleExport.fileName(open.project.name, choice, version?.value.orEmpty(), "mp4").removeSuffix(".mp4") +
            "-$look-${CaptionStyles.sizeName(style)}-${fit.nameSuffix()}$place${if (words != null) "-karaoke" else ""}"
        val ass = ".cache/burn/$name.ass"
        return try {
            fs.createDirectories(joinPath(open.dir, ".cache/burn"))
            fs.writeDurably(joinPath(open.dir, ass), SubtitleBurn.ass(cues, video.width.takeIf { it > 0 } ?: 1920,
                video.height.takeIf { it > 0 } ?: 1080, font?.family ?: "Sans", style, fit.length,
                font?.let { FontInfo.parse(it.bytes)?.assScale }, maxLines = lines(choice, fit), minCueMs = config.subtitles.minCueMs,
                fallback = frames?.fallback(open), words = words).encodeToByteArray())
            Prepared(open.dir, open.project.name, video, name, ass)
        } catch (e: Exception) {
            say(UiNotice(UiText.RESULT_DETAIL, "detail" to (e.message ?: e::class.simpleName.orEmpty()))); null
        }
    }

    /** The source's sound codec; unknown → null, which copies (an mp4 source from a phone has AAC). */
    private suspend fun probeAudio(file: String, dir: String): String? {
        val runner = media?.runner ?: return null
        val probe = media.ffprobe() ?: return null
        return (MediaProbe(runner, probe).probe(file, dir) as? MediaProbe.Result.Ok)?.info?.audioCodec
    }

    private fun say(notice: UiNotice?, ok: Boolean = false) { _state.value = _state.value.copy(notice = notice, ok = ok) }

    private companion object { const val MP4 = "video/mp4"; const val FRAME_TIMEOUT_MS = 60_000L }
}
