package io.github.alalkipgen.autoflow.ui.subtitles

import io.github.alalkipgen.autoflow.core.config.ToolsConfig
import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.core.io.joinPath
import io.github.alalkipgen.autoflow.core.model.ArtifactId
import io.github.alalkipgen.autoflow.core.model.SourceVideo
import io.github.alalkipgen.autoflow.core.model.SubtitlesTool
import io.github.alalkipgen.autoflow.core.recap.CaptionPlace
import io.github.alalkipgen.autoflow.core.recap.CaptionSize
import io.github.alalkipgen.autoflow.core.recap.CaptionStyle
import io.github.alalkipgen.autoflow.core.subtitles.ExportBlock
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleChecks
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleDoc
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleExport
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleOps
import io.github.alalkipgen.autoflow.core.subtitles.TextChoice
import io.github.alalkipgen.autoflow.media.probe.MediaProbe
import io.github.alalkipgen.autoflow.media.render.BurnLook
import io.github.alalkipgen.autoflow.media.render.BurnSize
import io.github.alalkipgen.autoflow.media.render.BurnFit
import io.github.alalkipgen.autoflow.media.render.FontInfo
import io.github.alalkipgen.autoflow.media.render.MediaTaskJob
import io.github.alalkipgen.autoflow.media.render.RenderState
import io.github.alalkipgen.autoflow.media.render.SubtitleBurn
import io.github.alalkipgen.autoflow.media.render.Overlay
import io.github.alalkipgen.autoflow.media.tool.ToolExec
import io.github.alalkipgen.autoflow.platform.FileShare
import io.github.alalkipgen.autoflow.platform.PlatformResult
import io.github.alalkipgen.autoflow.ui.dubbing.CaptionStyleEditor
import io.github.alalkipgen.autoflow.ui.dubbing.CaptionStyles
import io.github.alalkipgen.autoflow.ui.export.RecapFrames
import io.github.alalkipgen.autoflow.ui.i18n.UiNotice
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.media.MediaTaskRun
import io.github.alalkipgen.autoflow.ui.media.MediaTasks
import io.github.alalkipgen.autoflow.ui.media.MediaTools
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import io.github.alalkipgen.autoflow.ui.recap.CaptionLookPreset
import io.github.alalkipgen.autoflow.ui.recap.matchingCaptionPreset
import io.github.alalkipgen.autoflow.ui.shell.SUBTITLES_SCREEN
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The video part of the export dialog: the caption style, the last started burn ([output]) and why one did not start. */
data class SubtitleBurnUi(val style: CaptionStyle = CaptionStyle(), val output: String? = null,
    val notice: UiNotice? = null, val ok: Boolean = false, val checking: Boolean = false, val frame: BurnFrame? = null,
    /** Lines on screen and line length; null = [BurnFit.auto] by the video's frame. */
    val fit: BurnFit? = null,
    /** Where the captions sit (Position, the arrows, a drag on the preview); saved as `subtitles.burnPlace`. */
    val place: CaptionPlace = CaptionPlace())

/** A checked frame: line index [line] at [atMs], PNG [bytes]. */
class BurnFrame(val line: Int, val atMs: Long, val bytes: ByteArray)

/**
 * "Video with subtitles" (docs/specs/subtitles.md, Export): the saved version in the chosen language
 * burned into the source video as a [MediaTaskJob] — Jobs row, real progress, Cancel. Pre-flight: no lines / bad
 * times (as `.srt`), and a Burmese burn needs a Burmese font (Settings → Fonts or built in). The font is copied into
 * the project's `.cache/fonts` like the Recap export; the `.ass` goes to `.cache/burn/` (not an artifact). Output
 * `exports/<project>-<lang>-<version>-<look>-<size>-<lines>l-<length>[-at-<place>].mp4`: the same choice gives the same file, never
 * overwritten.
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
) : CaptionStyleEditor, CaptionPlaceEditor {
    private val _state = MutableStateFlow(SubtitleBurnUi())
    val state: StateFlow<SubtitleBurnUi> = _state.asStateFlow()

    /** The caption style the burn uses: the one saved in the project ([subtitlesBurnStyle]), else the last chosen here. */
    override fun currentStyle(): CaptionStyle = subtitlesBurnStyle(session.open?.project?.subtitles) ?: _state.value.style

    /** A caption style change (Dubbing's caption card): shown at once and saved in the project as `subtitles.burnStyle`. */
    override fun setCaptionStyle(f: (CaptionStyle) -> CaptionStyle) {
        val next = f(currentStyle())
        _state.value = _state.value.copy(style = next, notice = null, frame = null)
        save { it.copy(burnStyle = next, burnLook = "", burnSize = "") }
    }

    /** Clean / Boxed / Outline (the render package's look); keeps the size. */
    fun setLook(look: BurnLook) = setCaptionStyle {
        CaptionLookPreset.valueOf(look.name).style.copy(size = it.size, customSizeFactor = it.customSizeFactor)
    }
    fun setFit(fit: BurnFit) {
        _state.value = _state.value.copy(fit = fit, notice = null, frame = null)
        save { it.copy(burnLines = fit.lines.coerceIn(1, 2), burnLength = fit.length.name) }
    }

    /** Where the burn puts the captions: the open project's `subtitles.burnPlace` (none = the bottom of the safe area). */
    override fun currentPlace(): CaptionPlace = session.open?.project?.subtitles?.let { it.burnPlace ?: CaptionPlace() } ?: _state.value.place

    /** A position change: shown at once on the preview and saved in the project (nothing written for the default). */
    override fun setCaptionPlace(place: CaptionPlace) {
        _state.value = _state.value.copy(place = place, notice = null, frame = null)
        save { it.copy(burnPlace = place.takeUnless { p -> p.isDefault }) }
    }

    /** The open project's folder: the caption card's typed colour / size start fresh in another project. */
    fun projectKey(): String? = session.open?.dir

    /** The look the burn uses when it is Clean / Boxed / Outline at any size; null = a custom look. */
    fun look(): BurnLook? = burnLook(currentStyle())

    /** Small / Medium / Large; null = XL or a custom factor. */
    fun size(): BurnSize? = burnSize(currentStyle())

    /** The lines / line length the burn uses now: saved in the project, else the last chosen here, else by the video's frame. */
    fun fit(): BurnFit {
        val tool = session.open?.project?.subtitles
        val v = tool?.video
        val w = v?.width?.takeIf { it > 0 } ?: 1920
        val h = v?.height?.takeIf { it > 0 } ?: 1080
        if (tool != null && (tool.burnLines != 0 || tool.burnLength.isNotEmpty())) return BurnFit.saved(tool.burnLines, tool.burnLength, w, h)
        return _state.value.fit ?: BurnFit.auto(w, h)
    }

    /** Lines on screen for [choice]: Both shows each line's original and Burmese together, so twice the lines. */
    private fun lines(choice: TextChoice): Int = fit().lines * (if (choice == TextChoice.BOTH) 2 else 1)

    /** Saves a burn choice in the open project (kept when it is opened again). */
    private fun save(f: (io.github.alalkipgen.autoflow.core.model.SubtitlesTool) -> io.github.alalkipgen.autoflow.core.model.SubtitlesTool) {
        val open = session.open ?: return
        val tool = open.project.subtitles ?: return
        if (f(tool) == tool) return
        session.update(open.dir, open.project.id) { p -> p.copy(subtitles = p.subtitles?.let(f)) }
    }

    /**
     * The subtitles of [choice] exactly as Make video will burn them now (look, size, lines, line length;
     * [SubtitleBurn.overlays], the same call as the `.ass`), for the live preview before the render.
     */
    fun previewOverlays(doc: SubtitleDoc, choice: TextChoice): List<Overlay> {
        val video = session.open?.project?.subtitles?.video
        val fit = fit()
        return SubtitleBurn.overlays(burnCues(doc, choice), video?.width?.takeIf { it > 0 } ?: 1920,
            video?.height?.takeIf { it > 0 } ?: 1080, "", currentStyle(), fit.share(config.subtitles), maxLines = lines(choice),
            place = currentPlace())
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

    private fun done(): String? = (run()?.state as? RenderState.Done)?.output
    private fun unsupported(path: String) = PlatformResult.Unsupported("The file is in $path")
    private fun result(r: PlatformResult<Unit>) = when (r) {
        is PlatformResult.Ok -> say(null)
        is PlatformResult.Failed -> say(UiNotice(UiText.RESULT_DETAIL, "detail" to r.reason))
        is PlatformResult.Unsupported -> say(UiNotice(UiText.RESULT_DETAIL, "detail" to r.reason))
    }

    suspend fun start(doc: SubtitleDoc, version: ArtifactId?, choice: TextChoice) {
        if (run()?.state?.finished == false) return
        if (!tasks.available) return say(UiNotice(UiText.RESULT_DETAIL, "detail" to "This app cannot make videos here."))
        val p = prepare(doc, version, choice) ?: return
        val codec = if (!p.video.hasAudio) null else (audioCodec ?: ::probeAudio)(joinPath(p.dir, p.video.file), p.dir)
        val args = SubtitleBurn.args(p.video.file, p.ass, RecapFrames.FONTS_DIR, codec, config.burn.x264Preset, config.burn.crf)
        val task = MediaTaskJob(MediaTaskJob.SUBTITLE_BURN, args, "${SubtitleExport.EXPORTS_DIR}/${p.name}.mp4", p.video.durationMs)
        val started = tasks.start(task, p.dir, "${p.project} · ${UiText.SUB_EXPORT_VIDEO.en}", SUBTITLES_SCREEN) ?: return
        _state.value = _state.value.copy(output = started.output, notice = null)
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
        val r = runner.run(listOf(ffmpeg, "-hide_banner") + SubtitleBurn.frameArgs(p.video.file, p.ass, RecapFrames.FONTS_DIR, at, image), p.dir,
            FRAME_TIMEOUT_MS, false) {}
        val bytes = if (r is ToolExec.Done && r.exitCode == 0) runCatching { fs.read(joinPath(p.dir, image)) }.getOrNull() else null
        _state.value = _state.value.copy(checking = false, frame = bytes?.let { BurnFrame(line, at, it) })
        if (bytes == null) say(UiNotice(UiText.RESULT_DETAIL, "detail" to when (r) {
            is ToolExec.Done -> r.tail.lastOrNull { it.isNotBlank() } ?: "ffmpeg exit ${r.exitCode}"
            is ToolExec.CannotStart -> r.message
        }))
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
        val fit = fit()
        val style = currentStyle()
        val place = currentPlace()
        val name = SubtitleExport.fileName(open.project.name, choice, version?.value.orEmpty(), "mp4").removeSuffix(".mp4") +
            "-${styleName(style)}-${fit.nameSuffix()}${place.key()}"
        val ass = ".cache/burn/$name.ass"
        return try {
            fs.createDirectories(joinPath(open.dir, ".cache/burn"))
            fs.writeDurably(joinPath(open.dir, ass), SubtitleBurn.ass(burnCues(doc, choice), video.width.takeIf { it > 0 } ?: 1920,
                video.height.takeIf { it > 0 } ?: 1080, font?.family ?: "Sans", style, fit.share(config.subtitles),
                font?.let { FontInfo.parse(it.bytes)?.assScale }, maxLines = lines(choice), fallback = frames?.fallback(open), place = place).encodeToByteArray())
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

    /**
     * The cues as burned: Both keeps each line's original and Burmese apart ([SubtitleBurn.PAIR]) so each is fitted on
     * its own lines and they stay on screen together; otherwise the `.srt` cues.
     */
    private fun burnCues(doc: SubtitleDoc, choice: TextChoice) = if (choice != TextChoice.BOTH) SubtitleOps.toSrt(doc, choice)
        else SubtitleOps.sort(doc).cues.map { c ->
            io.github.alalkipgen.autoflow.core.recap.SrtCue(c.startMs, c.endMs,
                listOfNotNull(c.text, c.textMy?.takeIf { it.isNotBlank() }).joinToString(SubtitleBurn.PAIR.toString()))
        }

    /** `clean-medium` as before for a look at Small / Medium / Large; else `custom-<8 hex>` and `x1.4`. */
    private fun styleName(style: CaptionStyle): String =
        "${burnLook(style)?.name?.lowercase() ?: "custom${CaptionStyles.lookSuffix(style)}"}-${CaptionStyles.sizeName(style)}"

    private companion object { const val MP4 = "video/mp4"; const val FRAME_TIMEOUT_MS = 60_000L }
}

/** `subtitles.burnStyle`, else the old saved look / size as a caption style; null = nothing saved. */
internal fun subtitlesBurnStyle(tool: SubtitlesTool?): CaptionStyle? {
    tool ?: return null
    tool.burnStyle?.let { return it }
    if (tool.burnLook.isEmpty() && tool.burnSize.isEmpty()) return null
    val look = CaptionLookPreset.entries.firstOrNull { it.name == tool.burnLook } ?: CaptionLookPreset.CLEAN
    val size = when (tool.burnSize) { BurnSize.SMALL.name -> CaptionSize.S; BurnSize.LARGE.name -> CaptionSize.L; else -> CaptionSize.M }
    return look.style.copy(size = size)
}

/** Clean / Boxed / Outline when [style] is one of them at any size; null = a custom look. */
internal fun burnLook(style: CaptionStyle): BurnLook? =
    matchingCaptionPreset(style.copy(size = CaptionSize.M, customSizeFactor = null))?.let { BurnLook.valueOf(it.name) }

/** Small / Medium / Large; null = XL or a custom factor. */
internal fun burnSize(style: CaptionStyle): BurnSize? = if (style.customSizeFactor != null) null else when (style.size) {
    CaptionSize.S -> BurnSize.SMALL
    CaptionSize.M -> BurnSize.MEDIUM
    CaptionSize.L -> BurnSize.LARGE
}
