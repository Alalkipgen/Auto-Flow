package io.github.alalkipgen.autoflow.ui.dubbing

import io.github.alalkipgen.autoflow.core.config.ToolsConfig
import io.github.alalkipgen.autoflow.core.dubbing.DubDuck
import io.github.alalkipgen.autoflow.core.dubbing.DubRules
import io.github.alalkipgen.autoflow.core.dubbing.DubExport
import io.github.alalkipgen.autoflow.core.dubbing.DubExportCheck
import io.github.alalkipgen.autoflow.core.dubbing.DubMarks
import io.github.alalkipgen.autoflow.core.dubbing.DubMasks
import io.github.alalkipgen.autoflow.core.dubbing.DubSize
import io.github.alalkipgen.autoflow.core.dubbing.DubSpan
import io.github.alalkipgen.autoflow.core.getOrNull
import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.core.io.joinPath
import io.github.alalkipgen.autoflow.core.model.DubMask
import io.github.alalkipgen.autoflow.core.model.DubMaskKind
import io.github.alalkipgen.autoflow.core.model.DubMusic
import io.github.alalkipgen.autoflow.core.model.DubOriginal
import io.github.alalkipgen.autoflow.core.model.DubWatermark
import io.github.alalkipgen.autoflow.core.model.DubbingTool
import io.github.alalkipgen.autoflow.core.hash.Sha256
import io.github.alalkipgen.autoflow.core.recap.CaptionSize
import io.github.alalkipgen.autoflow.core.recap.CaptionStyle
import io.github.alalkipgen.autoflow.core.recap.Lexicon
import io.github.alalkipgen.autoflow.core.recap.MaskStrength
import io.github.alalkipgen.autoflow.core.recap.SrtCue
import io.github.alalkipgen.autoflow.core.recap.WatermarkAnchor
import io.github.alalkipgen.autoflow.core.store.ArtifactStore
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleDoc
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleExport
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleOps
import io.github.alalkipgen.autoflow.core.subtitles.TextChoice
import io.github.alalkipgen.autoflow.core.text.WordSpan
import io.github.alalkipgen.autoflow.core.text.WordTiming
import io.github.alalkipgen.autoflow.media.audio.DubBgm
import io.github.alalkipgen.autoflow.media.audio.DubCue
import io.github.alalkipgen.autoflow.media.audio.DubMixer
import io.github.alalkipgen.autoflow.media.audio.DubSound
import io.github.alalkipgen.autoflow.media.audio.DubVoicePlan
import io.github.alalkipgen.autoflow.media.audio.TakeWords
import io.github.alalkipgen.autoflow.media.audio.VideoSound
import io.github.alalkipgen.autoflow.media.render.BurnSize
import io.github.alalkipgen.autoflow.media.render.BurnFit
import io.github.alalkipgen.autoflow.media.render.DubMark
import io.github.alalkipgen.autoflow.media.render.DubPicture
import io.github.alalkipgen.autoflow.ui.ondevice.VoiceRemovalStatus
import io.github.alalkipgen.autoflow.ui.subtitles.nameSuffix
import io.github.alalkipgen.autoflow.media.render.FontInfo
import io.github.alalkipgen.autoflow.media.render.MediaTaskJob
import io.github.alalkipgen.autoflow.media.render.RenderState
import io.github.alalkipgen.autoflow.media.render.SubtitleBurn
import io.github.alalkipgen.autoflow.media.render.Overlay
import io.github.alalkipgen.autoflow.platform.FilePicker
import io.github.alalkipgen.autoflow.platform.FileShare
import io.github.alalkipgen.autoflow.platform.PlatformResult
import io.github.alalkipgen.autoflow.ui.export.RecapFrames
import io.github.alalkipgen.autoflow.ui.i18n.UiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.UiNotice
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.library.LibraryModel
import io.github.alalkipgen.autoflow.ui.media.MediaTaskRun
import io.github.alalkipgen.autoflow.ui.media.MediaTasks
import io.github.alalkipgen.autoflow.ui.projects.OpenProject
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import io.github.alalkipgen.autoflow.ui.recap.RecapModel
import io.github.alalkipgen.autoflow.ui.shell.DUBBING_SCREEN
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** A Brand Kit image Style can use as the watermark: the kit's watermark, or its logo when [logo]. */
data class DubKitImage(val kitId: String, val name: String, val logo: Boolean)

/** A Library Brand Kit on Style: whether it has a caption style and an image ([logo] = only a logo) to set here. */
data class DubKit(val id: String, val name: String, val captions: Boolean, val image: Boolean, val logo: Boolean)

/** A line on the preview's scrubber: its number, its subtitle time and how it sounds now. */
data class DubTick(val n: Int, val startMs: Long, val endMs: Long, val kind: DubTickKind, val voiceEndMs: Long = startMs)
enum class DubTickKind { VOICED, NO_VOICE, TOO_LONG }

/** Export: the runs of the last start in order ([runs], of [total] tasks), the files it makes, and why it stopped. */
data class DubExportUi(val dir: String? = null, val wav: Boolean = false, val runs: List<String> = emptyList(), val total: Int = 0,
    val srt: String? = null, val voice: String? = null, val busy: Boolean = false, val notice: UiNotice? = null, val ok: Boolean = false,
    /** Style: what Save caption style… answered (saved to the Library, or why not). */
    val styleNotice: UiNotice? = null, val styleOk: Boolean = false,
    /** Style: the blur / colour box picked on the preview or in its card (index in `masks`), null = none. */
    val box: Int? = null,
    /** Style: what setting the watermark answered (set, or why not). */
    val markNotice: UiNotice? = null, val markOk: Boolean = false,
    /** Style: what setting the background music answered (set, or why not). */
    val soundNotice: UiNotice? = null, val soundOk: Boolean = false,
    /** Style: what applying or saving a Brand Kit answered. */
    val kitNotice: UiNotice? = null, val kitOk: Boolean = false,
    /** Remove the original voices could not run for this export, so the original plays lowered — and why. */
    val removeFallback: UiNotice? = null)

/**
 * The Export step (docs/specs/dubbing.md): pre-flight ([DubExport.check]), then the [DubMixer] tasks one after
 * another on the render queue — stems, the voice track, the video (picture copied, or the boxes and Burmese subtitles drawn) —
 * each a Jobs row; a step that fails or is cancelled stops the chain, and Export again reuses the finished files.
 * Also writes the Burmese `.srt` of the current version and, when asked, keeps the voice track as a `.wav` in exports.
 */
class DubExportModel(
    private val session: ProjectSession,
    private val fs: FileSystem,
    private val tasks: MediaTasks,
    private val scope: CoroutineScope,
    private val frames: RecapFrames? = null,
    private val config: ToolsConfig = ToolsConfig(),
    private val share: FileShare? = null,
    private val lexicon: () -> Lexicon = { Lexicon.EMPTY },
    /** The owner's UI language: the Jobs title of each step is written in it, not always in English. */
    private val uiLanguage: () -> UiLanguage = { UiLanguage.ENGLISH },
    /** Save caption style… keeps the style in the Library, shared with Movie Recap. */
    private val library: LibraryModel? = null,
    /** Set watermark… chooses the image. */
    private val picker: FilePicker? = null,
    /** On-device voice removal for Remove the original voices (null = not in this build). */
    val removals: io.github.alalkipgen.autoflow.ui.ondevice.VoiceRemovals? = null,
    /** Where Export reads the takes and writes its files before the tasks run (never the main thread of a long dub). */
    private val background: kotlin.coroutines.CoroutineContext = Dispatchers.Default,
) : CaptionStyleEditor, BrandEditor {
    private val _state = MutableStateFlow(DubExportUi())
    val state: StateFlow<DubExportUi> = _state.asStateFlow()
    val runs: StateFlow<List<MediaTaskRun>> get() = tasks.runs
    val sharesFiles: Boolean get() = share?.sharesFiles ?: false

    /** The project's dub settings as the mix reads them: each speaker's own voice, else the project voice. */
    private fun mixTool(open: OpenProject?): DubbingTool? = open?.project?.dubbing

    fun check(open: OpenProject?, doc: SubtitleDoc): DubExportCheck? = open?.project?.subtitles?.video?.let {
        DubExport.check(mixTool(open), doc, it.durationMs, config.dubbing.minGapMs, config.dubbing.maxVoiceSpeed, lexicon(), config.voiceSpeedLimits)
    }

    /** The lines that have something to say (as [check] counts them): "All 40 lines have a voice" on the checklist. */
    fun spokenLines(doc: SubtitleDoc): Int = lexicon().let { lex -> doc.cues.count { io.github.alalkipgen.autoflow.core.dubbing.DubRules.sayText(it, lex).isNotEmpty() } }

    /** Burmese subtitles on the video: saved in the project (`burnSubtitles`). */
    fun setBurn(on: Boolean) {
        val open = session.open ?: return
        if (_state.value.busy) return
        session.update(open.dir, open.project.id) { p -> p.copy(dubbing = (p.dubbing ?: DubbingTool()).copy(burnSubtitles = on)) }
    }

    fun setWav(on: Boolean) = edit { it.copy(wav = on) }

    /** Word karaoke on or off (the project's switch, shared with the other tools). */
    fun setWordKaraoke(on: Boolean) {
        val open = session.open ?: return
        if (_state.value.busy) return
        session.update(open.dir, open.project.id) { p -> p.copy(settings = p.settings.copy(wordKaraoke = on)) }
    }

    /** How the burned subtitles look: saved in the project (`captionStyle`); the default = boxed white Medium. */
    fun style(open: OpenProject? = session.open): CaptionStyle = open?.project?.dubbing?.captionStyle ?: DubbingTool.DEFAULT_CAPTIONS

    override fun currentStyle(): CaptionStyle = style()

    /** A new caption style for the open project (saved); none while an export runs. */
    override fun setCaptionStyle(f: (CaptionStyle) -> CaptionStyle) {
        val open = session.open ?: return
        if (_state.value.busy) return
        session.update(open.dir, open.project.id) { p ->
            val tool = p.dubbing ?: DubbingTool()
            p.copy(dubbing = tool.copy(captionStyle = f(tool.captionStyle)))
        }
    }

    // setSize / setCustomColour / setCustomSize: CaptionStyleEditor (shared with the Music Video lyrics).

    /**
     * Save caption style…: the open project's caption style into the Library as a caption preset, the same
     * kind Movie Recap saves, so either tool can use it. The answer shows on Style.
     */
    fun saveCaptionStyle(name: String) {
        val dir = session.open?.dir ?: return
        val lib = library ?: return styleSaid(dir, UiNotice(UiText.LIBRARY_UNAVAILABLE), false)
        lib.saveCaptionPreset(name)
        val answer = lib.state.value
        styleSaid(dir, answer.notice ?: UiNotice(UiText.LIBRARY_UNAVAILABLE), answer.messageOk)
    }

    private fun styleSaid(dir: String, notice: UiNotice, ok: Boolean) =
        _state.update { (if (it.dir == dir) it else DubExportUi(dir)).copy(styleNotice = notice, styleOk = ok) }

    /** A change to the open project's Dubbing choices (saved); none while an export runs. */
    private fun setTool(f: (DubbingTool) -> DubbingTool) {
        val open = session.open ?: return
        if (_state.value.busy) return
        session.update(open.dir, open.project.id) { p -> p.copy(dubbing = f(p.dubbing ?: DubbingTool())) }
    }

    /** The blur / colour boxes over the video, saved in the project. */
    fun masks(open: OpenProject? = session.open): List<DubMask> = open?.project?.dubbing?.masks.orEmpty()

    private fun setMasks(f: (List<DubMask>) -> List<DubMask>) = setTool { it.copy(masks = f(it.masks)) }

    /** A strip / logo corner on or off; [DubMaskKind.CUSTOM] adds one more box (and picks it). */
    fun toggleBox(kind: DubMaskKind) {
        setMasks { DubMasks.toggle(it, kind) }
        val added = masks().indexOfLast { it.kind == kind }.takeIf { it >= 0 }
        select(if (kind == DubMaskKind.CUSTOM) added else _state.value.box?.takeIf { it < masks().size })
    }

    fun removeBox(index: Int) {
        setMasks { DubMasks.remove(it, index) }
        select(null)
    }

    fun moveBox(index: Int, dx: Float, dy: Float) = setMasks { DubMasks.move(it, index, dx, dy) }
    fun resizeBox(index: Int, dw: Float, dh: Float) = setMasks { DubMasks.resize(it, index, dw, dh) }

    /** Box [index] at [rect] (a drag / pinch on the preview), kept inside the picture. */
    fun setBoxRect(index: Int, rect: List<Float>) = setMasks { DubMasks.setRect(it, index, rect) }

    /** Box [index] blurred (null) or filled with `#RRGGBB` [fill]. */
    fun fillBox(index: Int, fill: String?) = setMasks { DubMasks.fill(it, index, fill) }

    fun setBlurStrength(strength: MaskStrength) = setTool { it.copy(blurStrength = strength) }

    /** The Burmese subtitles on the lowest box in the lower half (the old subtitles' band), or in their usual place. */
    fun setCaptionsOnBox(on: Boolean) = setTool { it.copy(captionsOnBox = on) }

    /** The box picked on the preview / in the card (null = none); kept per project, not saved. */
    fun select(index: Int?) {
        val dir = session.open?.dir ?: return
        _state.update { (if (it.dir == dir) it else DubExportUi(dir)).copy(box = index) }
    }

    // ── Watermark and Brand Kit: the actions are BrandEditor's, saved in `dubbing` ───────────

    override val brandSession: ProjectSession get() = session
    override val brandFs: FileSystem get() = fs
    override val brandLibrary: LibraryModel? get() = library
    override val brandPicker: FilePicker? get() = picker
    override val brandScope: CoroutineScope get() = scope
    override fun brandLanguage(): UiLanguage = uiLanguage()
    override fun brandBusy(): Boolean = _state.value.busy

    /** The watermark / logo on every frame, saved in the project; null = none. */
    override fun watermark(open: OpenProject?): DubWatermark? = open?.project?.dubbing?.watermark
    fun watermark(): DubWatermark? = watermark(session.open)
    override fun writeMark(f: (DubWatermark?) -> DubWatermark?) = setTool { it.copy(watermark = f(it.watermark)) }
    override fun brandStyle(open: OpenProject): CaptionStyle = style(open)
    override fun writeKitStyle(style: CaptionStyle?, mark: DubWatermark?) =
        setTool { t -> t.copy(captionStyle = style ?: t.captionStyle, watermark = mark ?: t.watermark) }
    override fun captionsOff(): Boolean = session.open?.project?.dubbing?.burnSubtitles != true

    override fun markSaid(dir: String, notice: UiNotice?, ok: Boolean) {
        _state.update { (if (it.dir == dir) it else DubExportUi(dir)).copy(markNotice = notice, markOk = ok) }
    }

    override fun kitSaid(dir: String, notice: UiNotice?, ok: Boolean) {
        _state.update { (if (it.dir == dir) it else DubExportUi(dir)).copy(kitNotice = notice, kitOk = ok) }
    }

    // ── Sound ──────────────────────────────────────────────────────────────────────────────

    /** Lower the original only while the Burmese voice speaks (back up between lines); Lower only. */
    fun setOriginalDuck(on: Boolean) = setTool { it.copy(original = it.original.copy(duck = on)) }

    /** The background music, saved in the project; null = none. */
    fun music(open: OpenProject? = session.open): DubMusic? = open?.project?.dubbing?.music

    /** The Library's music (Use … copies the file into the project). */
    fun libraryMusic(): List<io.github.alalkipgen.autoflow.core.library.MusicItem> = library?.state?.value?.library?.music.orEmpty()

    /** Add music…: an audio file chosen with the picker, copied into the project as `library/music-<hash>.<ext>`. */
    fun importMusic(): Job? {
        val dir = session.open?.dir ?: return null
        val p = picker ?: return soundSaid(dir, UiNotice(UiText.CHOOSE_FILES_UNAVAILABLE), false)
        if (_state.value.busy) return null
        return scope.launch {
            val from = when (val r = p.pickFiles(UiText.PICK_RECAP_MUSIC.text(uiLanguage()), RecapModel.AUDIO_EXTENSIONS)) {
                is PlatformResult.Ok -> r.value.firstOrNull() ?: return@launch
                is PlatformResult.Failed -> { soundSaid(dir, UiNotice(UiText.DUB_MUSIC_SAVE_FAILED, "detail" to r.reason), false); return@launch }
                is PlatformResult.Unsupported -> { soundSaid(dir, UiNotice(UiText.CHOOSE_FILES_UNAVAILABLE), false); return@launch }
            }
            val bytes = session.readFile(from)?.takeIf { it.isNotEmpty() }
            if (bytes == null) { soundSaid(dir, UiNotice(UiText.MUSIC_UNREADABLE), false); return@launch }
            setMusicFile(dir, bytes, audioExt(from), from.substringAfterLast('/').substringAfterLast('\\'))
        }
    }

    /** Use a Library music item as this dub's background music (its file is copied into the project). */
    fun useLibraryMusic(id: String) {
        val dir = session.open?.dir ?: return
        val lib = library ?: run { soundSaid(dir, UiNotice(UiText.LIBRARY_UNAVAILABLE), false); return }
        val item = libraryMusic().firstOrNull { it.id == id } ?: run { soundSaid(dir, UiNotice(UiText.V3_LIBRARY_NOT_FOUND), false); return }
        val bytes = runCatching { fs.read(lib.assetPath(item.file)) }.getOrNull()?.takeIf { it.isNotEmpty() }
            ?: run { soundSaid(dir, UiNotice(UiText.MUSIC_UNREADABLE), false); return }
        setMusicFile(dir, bytes, audioExt(item.file), item.name)
    }

    private fun setMusicFile(dir: String, bytes: ByteArray, ext: String, name: String) {
        if (session.open?.dir != dir || _state.value.busy) return
        val rel = DubDuck.musicFile(Sha256.hex(bytes), ext)
        val failed = runCatching { fs.createDirectories(joinPath(dir, "library")); fs.writeDurably(joinPath(dir, rel), bytes) }.exceptionOrNull()
        if (failed != null) { soundSaid(dir, UiNotice(UiText.DUB_MUSIC_SAVE_FAILED, "detail" to failed.message), false); return }
        setTool { t -> t.copy(music = DubMusic(rel, name, t.music?.volume ?: DEFAULT_MUSIC_VOLUME, t.music?.duck ?: true)) }
        soundSaid(dir, UiNotice(UiText.BGM_SET, "name" to name.ifBlank { rel.substringAfterLast('/') }), true)
    }

    fun removeMusic() = setTool { it.copy(music = null) }.also { session.open?.dir?.let { d -> soundSaid(d, null, false) } }

    fun setMusicVolume(volume: Double) = setTool { t -> t.copy(music = t.music?.copy(volume = volume.coerceIn(0.0, 1.0))) }

    fun setMusicDuck(on: Boolean) = setTool { t -> t.copy(music = t.music?.copy(duck = on)) }

    private fun soundSaid(dir: String, notice: UiNotice?, ok: Boolean): Job? {
        _state.update { (if (it.dir == dir) it else DubExportUi(dir)).copy(soundNotice = notice, soundOk = ok) }
        return null
    }

    private fun audioExt(path: String): String =
        path.substringAfterLast('.', "m4a").lowercase().takeIf { it in RecapModel.AUDIO_EXTENSIONS } ?: "m4a"

    /** The voice spans the ducking follows (merged as the export merges them); none when nothing ducks. */
    fun previewSpans(open: OpenProject?, doc: SubtitleDoc): List<DubSpan> {
        val tool = mixTool(open) ?: return emptyList()
        val video = open?.project?.subtitles?.video ?: return emptyList()
        return spans(tool, doc, video.durationMs)
    }

    private fun spans(tool: DubbingTool, doc: SubtitleDoc, videoMs: Long): List<DubSpan> {
        val ducks = tool.original.ducked || tool.music?.duck == true
        if (!ducks) return emptyList()
        return DubDuck.spans(tool, doc, videoMs, config.dubbing, lexicon(), config.voiceSpeedLimits)
    }

    /**
     * The coverage part of Preflight (null without a video) — lines of the original without a
     * dub line, voices running into each other, and where the ducked original comes back up — placed by each take's
     * AudioCheck when it is measured (`.cache/audio-check/`, nothing is asked here). Warn only.
     */
    fun coverage(open: OpenProject?, doc: SubtitleDoc): io.github.alalkipgen.autoflow.core.dubbing.DubCoverageReport? {
        val video = open?.project?.subtitles?.video ?: return null
        val cache = io.github.alalkipgen.autoflow.core.audio.AudioCheckCache(fs, open.dir)
        return io.github.alalkipgen.autoflow.core.dubbing.DubCoverage.check(mixTool(open), doc, video.durationMs, config.dubbing, lexicon(), config.voiceSpeedLimits) {
            cache.get(it)?.metrics
        }
    }

    /** The current takes of [doc]'s voiced lines (what AudioCheck measures for [coverage]). */
    fun coverageTakes(open: OpenProject?, doc: SubtitleDoc): List<io.github.alalkipgen.autoflow.core.model.ArtifactId> {
        val tool = mixTool(open) ?: return emptyList()
        val lex = lexicon()
        return doc.cues.mapNotNull { c -> DubRules.currentTake(tool, c, lex)?.au }
    }

    /** The movie's own sound at [atMs] in the preview, 0–1: constant, or ducked in [spans] as the export does. */
    fun previewOriginalAt(open: OpenProject?, spans: List<DubSpan>, atMs: Long): Float {
        val o = open?.project?.dubbing?.original ?: return DubOriginal().volume.toFloat()
        if (o.mode == DubOriginal.MUTE) return 0f
        if (!o.ducked) return previewOriginal(open)
        return DubDuck.level(atMs, spans, o.volume, config.dubbing.betweenVolume, config.dubbing.duckRampMs).toFloat()
    }

    /** The background music's file (absolute) for the preview, null = none or gone. */
    fun previewMusicFile(open: OpenProject?): String? = open?.project?.dubbing?.music?.let { joinPath(open.dir, it.file) }?.takeIf { fs.exists(it) }

    /** The music's level at [atMs] in the preview, as the export mixes it. */
    fun previewMusicAt(open: OpenProject?, spans: List<DubSpan>, atMs: Long): Float {
        val m = open?.project?.dubbing?.music ?: return 0f
        if (!m.duck) return m.volume.toFloat()
        return DubDuck.level(atMs, spans, m.volume * DubDuck.MUSIC_UNDER_VOICE, m.volume, config.dubbing.duckRampMs).toFloat()
    }

    // ── Video size ─────────────────────────────────────────────────────────────────────────

    /** The export's short side (`DubSize`: 0 = the video's own size, 1080, 720), saved in the project. */
    fun videoSize(open: OpenProject? = session.open): Int = open?.project?.dubbing?.size ?: DubSize.ORIGINAL

    fun setVideoSize(shortSide: Int) = setTool { it.copy(size = shortSide.takeIf { s -> s in DubSize.CHOICES } ?: DubSize.ORIGINAL) }

    /** The export's width × height for the chosen size, null = the video's own size (also when the choice is not smaller). */
    fun outSize(open: OpenProject? = session.open): Pair<Int, Int>? {
        val video = open?.project?.subtitles?.video ?: return null
        return DubSize.of(video.width, video.height, videoSize(open))
    }

    /** Burned subtitles' lines on screen and line length (Caption Fit), saved in the project. */
    fun setFit(fit: BurnFit) = setTool { it.copy(burnLines = fit.lines, burnLength = fit.length.name) }

    /** The lines / line length the burn uses now: the project's choice, else by the video's frame. */
    fun fit(open: OpenProject? = session.open): BurnFit = open?.project?.subtitles?.video.let { v ->
        BurnFit.saved(open?.project?.dubbing?.burnLines ?: 0, open?.project?.dubbing?.burnLength, v?.width?.takeIf { it > 0 } ?: 1920,
            v?.height?.takeIf { it > 0 } ?: 1080)
    }

    /** The watermark's place on the video (x, y, w, h in 0–1, as the export overlays it), so bottom captions keep clear of it. */
    private fun logos(open: OpenProject): List<List<Float>> {
        val video = open.project.subtitles?.video ?: return emptyList()
        val mark = open.project.dubbing?.watermark ?: return emptyList()
        val w = io.github.alalkipgen.autoflow.core.dubbing.DubMarks.width(mark.widthPercent) / 100f
        // The image's own aspect is read only by ffmpeg; a square logo is the tallest it can reasonably be.
        val h = if (video.height > 0) w * video.width / video.height else w
        val (x, y) = io.github.alalkipgen.autoflow.core.dubbing.DubMarks.origin(mark.anchor, w, h)
        return listOf(listOf(x, y, w, h))
    }

    /**
     * The dub's voice before Export — every line that has a current take, where the mix puts it
     * ([DubExport.voiced]: from the line's voice start, lead skipped, at its speed, cut at its slot), as absolute paths.
     */
    fun previewVoice(open: OpenProject?, doc: SubtitleDoc): List<DubCue> {
        val video = open?.project?.subtitles?.video ?: return emptyList()
        val store = session.artifacts()?.takeIf { session.open?.dir == open.dir } ?: return emptyList()
        val dir = joinPath(open.dir, ArtifactStore.ARTIFACTS_DIR)
        return DubExport.voiced(mixTool(open), doc, video.durationMs, config.dubbing.minGapMs, config.dubbing.maxVoiceSpeed, lexicon(), config.voiceSpeedLimits)
            .mapNotNull { l -> store.get(l.au).getOrNull()?.let { DubCue(joinPath(dir, it.file), l.atMs, l.leadMs, l.slotMs, l.speed) } }
            .filter { fs.exists(it.file) }
    }

    /**
     * One scrubber tick per line of the dub script (its start), with how the line sounds now —
     * [DubTickKind.NO_VOICE] without a current take, [DubTickKind.TOO_LONG] when the take does not fit even at the top speed.
     * Read only (the same [DubRules] / [DubFit] the Voice step shows).
     */
    fun previewTicks(open: OpenProject?, doc: SubtitleDoc): List<DubTick> {
        val tool = mixTool(open)
        val lex = lexicon()
        val places = io.github.alalkipgen.autoflow.core.dubbing.DubRules.places(tool, doc, open?.project?.subtitles?.video?.durationMs ?: 0,
            config.dubbing.minGapMs, lex, config.dubbing.maxVoiceSpeed, config.voiceSpeedLimits)
        val slots = places.map { it.slotMs }
        return doc.cues.mapIndexed { i, c ->
            val take = io.github.alalkipgen.autoflow.core.dubbing.DubRules.currentTake(tool, c, lex)
            val fit = take?.let { io.github.alalkipgen.autoflow.core.dubbing.DubFit.of(it.ms, c.endMs - c.startMs, slots[i],
                io.github.alalkipgen.autoflow.core.dubbing.DubRules.speedLimit(tool, c, config.dubbing.maxVoiceSpeed, config.voiceSpeedLimits)) }
            val kind = when {
                take == null || fit == null -> DubTickKind.NO_VOICE
                fit.kind == io.github.alalkipgen.autoflow.core.dubbing.DubFitKind.TOO_LONG -> DubTickKind.TOO_LONG
                else -> DubTickKind.VOICED
            }
            // Where the voice stops in the mix: its length at its speed, cut at the line's slot (as the mixer cuts it).
            val voiceEnd = if (take == null || fit == null) c.startMs else places[i].startMs + minOf((take.ms / fit.speed).toLong(), slots[i])
            DubTick(i + 1, c.startMs, c.endMs, kind, voiceEnd)
        }
    }

    /**
     * The Burmese subtitles exactly as the burn draws them now (the caption style, lines and line length); with Word
     * karaoke when the project has it on and [karaoke] (it reads the takes: off the main thread).
     */
    fun previewCaptions(open: OpenProject?, doc: SubtitleDoc, karaoke: Boolean = true): List<Overlay> {
        val video = open?.project?.subtitles?.video ?: return emptyList()
        val fit = fit(open)
        return SubtitleBurn.overlays(SubtitleOps.toSrt(doc, TextChoice.BURMESE), video.width.takeIf { it > 0 } ?: 1920,
            video.height.takeIf { it > 0 } ?: 1080, frames?.fontFamily(open.dir).orEmpty(), style(open), fit.length, maxLines = fit.lines,
            centerY = DubMasks.captionY(open.project.dubbing), minCueMs = config.subtitles.minCueMs, logos = logos(open), words = if (karaoke) words(open, doc) else null)
    }

    /**
     * Word karaoke, when the project has it on: each voiced line's subtitle syllables in video time — its take's word
     * timing ([TakeWords]) moved onto the subtitle while the line says its subtitle, else spread over its voice; where
     * the mix plays it (from its voice start, lead cut, at its speed, cut at its slot). Null = off.
     */
    private fun words(open: OpenProject, doc: SubtitleDoc): ((SrtCue) -> List<WordSpan>?)? {
        if (!open.project.settings.wordKaraoke) return null
        val video = open.project.subtitles?.video ?: return null
        val store = session.artifacts()?.takeIf { session.open?.dir == open.dir } ?: return null
        val tool = mixTool(open)
        val lex = lexicon()
        val cues = doc.cues.associateBy { it.id }
        val spans = DubExport.voiced(tool, doc, video.durationMs, config.dubbing.minGapMs, config.dubbing.maxVoiceSpeed, lex, config.voiceSpeedLimits)
            .mapNotNull { l ->
                val c = cues[l.id] ?: return@mapNotNull null
                val text = c.textMy?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val take = DubRules.currentTake(tool, c, lex) ?: return@mapNotNull null
                val out = { t: Long -> l.atMs + (t / l.speed).toLong() }
                val end = minOf(out(take.ms), l.atMs + l.slotMs)
                val file = store.get(l.au).getOrNull()?.file?.let { joinPath(joinPath(open.dir, ArtifactStore.ARTIFACTS_DIR), it) }
                val heard = file?.takeIf { DubRules.spoken(c) == text.trim() }?.let { TakeWords.load(fs, it, DubRules.sayText(c, lex)) }
                    ?.let { WordTiming.written(it, lex.applyMapped(text).trimmed()) }.orEmpty()
                    .map { it.copy(startMs = out(it.startMs - take.leadMs).coerceAtMost(end), endMs = out(it.endMs - take.leadMs).coerceAtMost(end)) }
                SrtCue(c.startMs, c.endMs, text) to heard.ifEmpty { WordTiming.interpolate(text, l.atMs, end) }
            }.toMap()
        return { spans[it] }
    }

    /**
     * The movie's own sound in the mix, 0–1 (0 = muted), as chosen on Voice. Remove previews as Lower at
     * `dubbing.originalVolume`: the voices are removed only in the export.
     */
    fun previewOriginal(open: OpenProject?): Float = open?.project?.dubbing?.original?.let {
        when (it.mode) {
            DubOriginal.MUTE -> 0f
            DubOriginal.REMOVE -> config.dubbing.originalVolume.toFloat()
            else -> it.volume.toFloat()
        }
    } ?: DubOriginal().volume.toFloat()

    /** A choice for the open project (another project's state starts fresh); none while an export runs. */
    private fun edit(f: (DubExportUi) -> DubExportUi) {
        val dir = session.open?.dir ?: return
        if (_state.value.busy) return
        _state.update { cur -> f(if (cur.dir == dir) cur else DubExportUi(dir)).copy(notice = null, styleNotice = null) }
    }

    /** The run of the step going now, or the last one (it stays after it ends, so the card shows how). */
    fun current(): MediaTaskRun? = _state.value.runs.lastOrNull()?.let(tasks::run)

    /**
     * With two or more voices in the mix, each voice's gain so the voices sound equally loud
     * (`DubLevels`, from each take's BS.1770 loudness and peak, read from its wav). One voice = no gains, as before.
     */
    private fun levels(tool: DubbingTool, doc: SubtitleDoc, lines: List<io.github.alalkipgen.autoflow.core.dubbing.DubMixLine>,
        store: ArtifactStore): Map<String, Double> {
        val cues = doc.cues.associateBy { it.id }
        val voices = lines.mapNotNull { l -> cues[l.id]?.let { DubRules.lockFor(tool, it) }?.let { l to it } }
        if (voices.map { it.second }.distinct().size < 2) return emptyMap()
        return io.github.alalkipgen.autoflow.core.dubbing.DubLevels.gains(voices.map { (l, v) ->
            val wav = store.readBytes(l.au).getOrNull()?.let { io.github.alalkipgen.autoflow.media.audio.PcmWav.parse(it) }
            io.github.alalkipgen.autoflow.core.dubbing.DubLevel(l.id, v, wav?.let { io.github.alalkipgen.autoflow.media.audio.Loudness.integrated(it) },
                wav?.let { io.github.alalkipgen.autoflow.media.audio.Loudness.peak(it) })
        }, tool.lock)
    }

    /** Sync check: the warning recorded beside the finished video at [output], or null. */
    fun syncWarning(output: String): UiNotice? = io.github.alalkipgen.autoflow.ui.export.SyncWarnings.read(fs, output)

    /** The finished video of the last start for the open project, else null. */
    fun done(): String? = _state.value.takeIf { it.dir == session.open?.dir && it.runs.size == it.total }?.let { (current()?.state as? RenderState.Done)?.output }

    fun cancel() { current()?.let { tasks.cancel(it.id) } }

    /** What [start] runs, worked out off the main thread: the tasks in order, the files around them and why Remove fell back. */
    private class Prepared(val all: List<MediaTaskJob>, val plan: DubVoicePlan, val parts: Set<String>, val srt: String, val keep: String?, val fallback: UiNotice?)

    /**
     * Export: the quick checks here, then everything that grows with the length of the dub — each take's file and
     * level, the voice windows, the subtitles to burn, the `.srt` — on [background], and the tasks one after another.
     */
    fun start(doc: SubtitleDoc): Job? {
        if (_state.value.busy) return null
        val open = session.open ?: return null
        val video = open.project.subtitles?.video ?: return null
        val tool = mixTool(open) ?: return null
        if (!tasks.available) return say(open.dir, UiNotice(UiText.V3_DUB_CANNOT_MAKE)) // In the owner's language
        val lines = DubExport.lines(tool, doc, video.durationMs, config.dubbing.minGapMs, config.dubbing.maxVoiceSpeed, lexicon(), config.voiceSpeedLimits)
            ?: return say(open.dir, UiNotice(UiText.DUB_EXPORT_NOT_READY))
        val store = session.artifacts() ?: return null
        val font = if (tool.burnSubtitles) frames?.font() ?: return say(open.dir, UiNotice(UiText.DUB_BURN_NO_FONT)) else null
        // The watermark's image and the background music must still be in the project.
        if (tool.watermark?.let { fs.exists(joinPath(open.dir, it.file)) } == false) return say(open.dir, UiNotice(UiText.DUB_WATERMARK_MISSING))
        if (tool.music?.let { fs.exists(joinPath(open.dir, it.file)) } == false) return say(open.dir, UiNotice(UiText.DUB_MUSIC_MISSING))
        val wav = _state.value.takeIf { it.dir == open.dir }?.wav == true
        _state.value = DubExportUi(open.dir, wav, busy = true)
        return scope.launch {
            try {
                val ready = withContext(background) { prepare(open, doc, video, tool, lines, store, font, wav) } ?: return@launch
                _state.update { if (it.dir == open.dir) it.copy(total = ready.all.size, srt = ready.srt, voice = ready.keep, removeFallback = ready.fallback) else it }
                // A window's stems are not needed once its voice is made.
                val stems = ready.plan.windows.associate { w -> w.voice.output to w.stems.map { it.output } }
                var made = true
                for (t in ready.all) {
                    // The Jobs / notification title in the owner's language (was always `.en`).
                    val title = "${open.project.name} · ${stepText(t.kind).text(uiLanguage())}"
                    val run = tasks.start(t, open.dir, title, DUBBING_SCREEN)
                    if (run == null) { made = false; break }
                    _state.update { if (it.dir == open.dir) it.copy(runs = it.runs + run.id) else it }
                    val end = tasks.runs.first { l -> l.firstOrNull { it.id == run.id }?.state?.finished == true }.first { it.id == run.id }.state
                    if (end !is RenderState.Done) { made = false; break }
                    stems[t.output]?.let { withContext(background) { it.forEach { s -> runCatching { fs.deleteFile(MediaTaskJob.absolute(open.dir, s)) } } } }
                }
                if (made) withContext(background) { cleanParts(open.dir, ready.parts, unfinished = true) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val why = UiNotice(UiText.RESULT_DETAIL, "detail" to (e.message ?: e::class.simpleName.orEmpty()))
                _state.update { if (it.dir == open.dir) it.copy(notice = why, ok = false) else it }
            } finally {
                // Stopped or failed too: Export comes back, and only for this project.
                _state.update { if (it.dir == open.dir) it.copy(busy = false) else it }
            }
        }
    }

    /**
     * The export's tasks for [lines]: a window whose voice is already made is left out (its stems were deleted), the
     * concat list is written, and parts no longer in the plan are deleted. Null = [say] why.
     */
    private fun prepare(open: OpenProject, doc: SubtitleDoc, video: io.github.alalkipgen.autoflow.core.model.SourceVideo, tool: DubbingTool,
        lines: List<io.github.alalkipgen.autoflow.core.dubbing.DubMixLine>, store: ArtifactStore,
        font: RecapFrames.LyricFont?, wav: Boolean): Prepared? {
        val gains = levels(tool, doc, lines, store)
        val cues = lines.map { l ->
            val file = store.get(l.au).getOrNull()?.file ?: return say(open.dir, UiNotice(UiText.DUB_EXPORT_NO_VOICE, "n" to 1)).let { null }
            DubCue("${ArtifactStore.ARTIFACTS_DIR}/$file", l.atMs, l.leadMs, l.slotMs, l.speed, gains[l.id] ?: 0.0)
        }
        val base = SubtitleExport.fileName(open.project.name, TextChoice.BURMESE, open.project.subtitles?.current?.value.orEmpty(), "srt").removeSuffix(".srt")
        val plan = DubMixer.voicePlan(cues, video.durationMs, config.dubbing.stemGroup)
        // the kept .wav is the windows written once more into exports, so the video's name never depends on it
        val keep = if (!wav) null else MediaTaskJob(DubMixer.VOICE, DubMixer.wavArgs(plan.list),
            "${SubtitleExport.EXPORTS_DIR}/$base-voice-${plan.list.substringAfterLast('-').take(8)}.wav", video.durationMs)
        val ass = if (font != null) burnAss(open, doc, base, font) ?: return null else null
        val mark = tool.watermark?.let { w -> DubMark(w.file, DubMarks.widthPx(w.widthPercent, video.width.takeIf { it > 0 } ?: 1280), w.anchor) }
        // The boxes, the watermark, then the subtitles; nothing drawn = the picture copied as before.
        // A smaller size scales the finished picture last (never larger than the video).
        val picture = DubPicture(tool.masks, DubMasks.sigma(tool.blurStrength, video.height.takeIf { it > 0 } ?: 1080), ass, RecapFrames.FONTS_DIR, mark,
            DubSize.of(video.width, video.height, tool.size))
        val ext = if (picture.drawn) "mp4" else VideoSound.videoExt(video.file.substringAfterLast('.', "mp4"))
        // The original (ducked in the voice spans when asked) and the background music.
        val mute = tool.original.mode == DubOriginal.MUTE
        val music = tool.music?.let { m -> DubBgm(m.file, m.volume, if (m.duck) m.volume * DubDuck.MUSIC_UNDER_VOICE else null) }
        // Remove = the music & effects of a `voice-removal` task (run first, reused when already made)
        // at full under the dub; where it cannot run now, Lower at `dubbing.originalVolume`, and the step says why.
        val removing = tool.original.mode == DubOriginal.REMOVE && video.hasAudio
        val status = if (removing) removals?.refresh() ?: VoiceRemovalStatus.Unavailable else null
        val removal = if (status == VoiceRemovalStatus.Ready) removals?.task(video.file, video.sizeBytes, video.durationMs, video.audioLeadMs) else null
        val fallback = if (removing && removal == null) removeFallback(status) else null
        val volume = when {
            mute -> 0.0
            fallback != null -> config.dubbing.originalVolume
            else -> tool.original.volume
        }
        val sound = DubSound(volume, if (tool.original.ducked) config.dubbing.betweenVolume else null,
            spans(tool, doc, video.durationMs), config.dubbing.duckRampMs, music, originalFile = removal?.output)
        // The sound mixed once into its own .m4a, kept with the voice windows (another look reuses it), then the picture.
        val mix = DubMixer.audioArgs(video.file, plan.list, video.durationMs, sound, video.hasAudio, config.tts.m4aBitrate, video.audioLeadMs)
        val audio = MediaTaskJob(DubMixer.AUDIO, mix, "${DubMixer.PARTS_DIR}/audio-${DubMixer.key(mix)}.m4a", video.durationMs)
        // A long drawn picture in 10-minute pieces (a stop loses one at most), joined without encoding again.
        val assKey = ass?.let { DubMixer.key(listOf(fs.read(joinPath(open.dir, it)).decodeToString())) }.orEmpty()
        val pictures = DubMixer.picturePlan(video.file, video.durationMs, picture, config.burn.x264Preset, config.burn.crf, assKey,
            config.dubbing.pictureSegmentMs, video.audioLeadMs)
        val args = pictures?.let { DubMixer.joinArgs(it.list, audio.output, video.durationMs) }
            ?: DubMixer.pictureArgs(video.file, audio.output, video.durationMs, ext, picture, config.burn.x264Preset, config.burn.crf,
                video.audioLeadMs)
        // Drift probes compare the dub's sound with the original's own, so only while the original is heard as it is.
        val heard = video.hasAudio && volume > 0 && removal == null
        val export = MediaTaskJob(DubMixer.EXPORT, args, "${SubtitleExport.EXPORTS_DIR}/$base-dub-${DubMixer.key(args).take(8)}.$ext", video.durationMs,
            syncSource = video.file.takeIf { heard }, syncLeadMs = if (heard) video.audioLeadMs else 0)
        val srt = writeSrt(open, doc, "$base.srt") ?: return null
        if (!writeList(open, plan.list, plan.listText)) return null
        if (pictures != null && !writeList(open, pictures.list, pictures.listText)) return null
        // The pieces go once the video is made; the voice and the sound stay for another look. A window's stems stay
        // only while its voice is not made (a stop between the two left them behind before).
        val stems = plan.windows.flatMap { w -> w.stems.map { it.output } }.toSet()
        val toMake = plan.windows.filterNot { fs.exists(MediaTaskJob.absolute(open.dir, it.voice.output)) }
        val parts = plan.files - stems + audio.output
        cleanParts(open.dir, parts + toMake.flatMap { w -> w.stems.map { it.output } } + pictures?.files.orEmpty(), unfinished = false)
        val voice = toMake.flatMap { it.tasks }
        val pieces = if (fs.exists(MediaTaskJob.absolute(open.dir, export.output))) emptyList()
            else pictures?.pieces.orEmpty().filterNot { fs.exists(MediaTaskJob.absolute(open.dir, it.output)) }
        // The disk the stages still to make need, against the space free where the project is.
        fun made(t: MediaTaskJob) = fs.exists(MediaTaskJob.absolute(open.dir, t.output))
        val left = (listOfNotNull(removal) + voice + listOfNotNull(keep) + audio + pieces + export).filterNot(::made)
        val stemsMs = plan.windows.filterNot { made(it.voice) }.maxOfOrNull { w -> w.stems.sumOf { it.durationMs } } ?: 0L
        DubExportDisk.refusal(DubExportDisk.need(left, stemsMs, video.sizeBytes, video.durationMs), runCatching { fs.freeBytes(open.dir) }.getOrNull())
            ?.let { return say(open.dir, it).let { null } }
        return Prepared(listOfNotNull(removal) + voice + listOfNotNull(keep) + audio + pieces + export, plan, parts, srt,
            keep?.let { MediaTaskJob.absolute(open.dir, it.output) }, fallback)
    }

    /** A concat list of the voice windows or the picture's pieces (written once; its name comes from its text); false = [say] why. */
    private fun writeList(open: OpenProject, list: String, text: String): Boolean = try {
        val path = joinPath(open.dir, list)
        if (!fs.exists(path)) {
            fs.createDirectories(joinPath(open.dir, DubMixer.PARTS_DIR))
            fs.writeDurably("$path.part", text.encodeToByteArray())
            fs.atomicMove("$path.part", path)
        }
        true
    } catch (e: Exception) {
        say(open.dir, UiNotice(UiText.RESULT_DETAIL, "detail" to (e.message ?: e::class.simpleName.orEmpty()))); false
    }

    /**
     * Deletes the parts of project [dir] that are not among [files] (made for lines or a sound as they were before), so
     * the parts never add up over edits; files still being written (`.part`) only with [unfinished], once the export is done.
     */
    private fun cleanParts(dir: String, files: Set<String>, unfinished: Boolean) {
        val keep = files.map { it.substringAfterLast('/') }.toSet()
        val parts = joinPath(dir, DubMixer.PARTS_DIR)
        val names = runCatching { fs.list(parts) }.getOrDefault(emptyList())
        for (name in names) {
            if (name in keep || (!unfinished && ".part" in name)) continue
            runCatching { fs.deleteFile(joinPath(parts, name)) }
        }
    }

    /** Why Remove the original voices plays the original lowered instead, from voice removal's [status]. */
    private fun removeFallback(status: VoiceRemovalStatus?): UiNotice {
        val percent = "percent" to kotlin.math.round(config.dubbing.originalVolume * 100).toInt()
        return when (status) {
            is VoiceRemovalStatus.LowMemory -> UiNotice(UiText.DUB_REMOVE_LOW_MEMORY, "free" to io.github.alalkipgen.autoflow.ui.ondevice.sizeText(status.free),
                "need" to io.github.alalkipgen.autoflow.ui.ondevice.sizeText(io.github.alalkipgen.autoflow.core.ondevice.VoiceRemoval.MEMORY_BYTES), percent)
            null, VoiceRemovalStatus.Unavailable -> UiNotice(UiText.DUB_REMOVE_NO_ENGINE, percent)
            else -> UiNotice(UiText.DUB_REMOVE_NO_MODELS, percent)
        }
    }

    /** After Done: play, share, Save to Gallery (phone) or Open folder (desktop) — the finished file only. */
    fun open() = done()?.let { result(share?.open(it, mime(it)) ?: unsupported(it)) }
    fun share(title: String) = done()?.let { result(share?.share(it, mime(it), title) ?: unsupported(it)) }
    fun openFolder() = done()?.let { result(share?.openFolder(it.substringBeforeLast('/')) ?: unsupported(it)) }
    suspend fun saveToGallery() {
        val path = done() ?: return
        when (val r = share?.saveToGallery(path, mime(path), path.substringAfterLast('/')) ?: unsupported(path)) {
            is PlatformResult.Ok -> say(_state.value.dir.orEmpty(), UiNotice(UiText.EXPORT_GALLERY_SAVED, "path" to r.value), ok = true)
            else -> result(r)
        }
    }

    /**
     * The font into `.cache/fonts` and the Burmese `.ass` (as Subtitles' burn, in the caption style, lines and line
     * length — named by them, so another choice makes another video; the default style keeps its old name); null = [say] why.
     */
    private fun burnAss(open: OpenProject, doc: SubtitleDoc, base: String, font: RecapFrames.LyricFont): String? {
        val video = open.project.subtitles?.video ?: return null
        if (frames == null) return say(open.dir, UiNotice(UiText.DUB_BURN_NO_FONT)).let { null }
        val cues = SubtitleOps.toSrt(doc, TextChoice.BURMESE)
        frames.installFont(open, font, cues.joinToString("\n") { it.text })?.let { return say(open.dir, UiNotice(UiText.RESULT_DETAIL, "detail" to it)).let { null } }
        val style = style(open)
        val fit = fit(open)
        val centerY = DubMasks.captionY(open.project.dubbing)
        val words = words(open, doc)
        val ass = ".cache/burn/$base-dub-${CaptionStyles.sizeName(style)}-${fit.nameSuffix()}${CaptionStyles.lookSuffix(style)}" +
            "${centerY?.let { "-y${(it * 1000).roundToInt()}" }.orEmpty()}${if (words != null) "-karaoke" else ""}.ass"
        return try {
            fs.createDirectories(joinPath(open.dir, ".cache/burn"))
            fs.writeDurably(joinPath(open.dir, ass), SubtitleBurn.ass(cues, video.width.takeIf { it > 0 } ?: 1920,
                video.height.takeIf { it > 0 } ?: 1080, font.family, style, fit.length,
                FontInfo.parse(font.bytes)?.assScale, maxLines = fit.lines, centerY = centerY, minCueMs = config.subtitles.minCueMs,
                logos = logos(open), fallback = frames.fallback(open), words = words).encodeToByteArray())
            ass
        } catch (e: Exception) {
            say(open.dir, UiNotice(UiText.RESULT_DETAIL, "detail" to (e.message ?: e::class.simpleName.orEmpty()))); null
        }
    }

    /** The Burmese `.srt` of this version in exports (written once; versions never change). */
    private fun writeSrt(open: OpenProject, doc: SubtitleDoc, name: String): String? {
        val dir = joinPath(open.dir, SubtitleExport.EXPORTS_DIR)
        val path = joinPath(dir, name)
        return try {
            if (!fs.exists(path)) {
                fs.createDirectories(dir)
                fs.writeDurably("$path.part", SubtitleExport.srt(doc, TextChoice.BURMESE).encodeToByteArray())
                fs.atomicMove("$path.part", path)
            }
            path
        } catch (e: Exception) {
            say(open.dir, UiNotice(UiText.RESULT_DETAIL, "detail" to (e.message ?: e::class.simpleName.orEmpty()))); null
        }
    }

    private fun unsupported(path: String) = PlatformResult.Unsupported("The file is in $path")
    private fun result(r: PlatformResult<*>) = when (r) {
        is PlatformResult.Ok -> _state.update { it.copy(notice = null) }
        is PlatformResult.Failed -> _state.update { it.copy(notice = UiNotice(UiText.RESULT_DETAIL, "detail" to r.reason), ok = false) }
        is PlatformResult.Unsupported -> _state.update { it.copy(notice = UiNotice(UiText.RESULT_DETAIL, "detail" to r.reason), ok = false) }
    }

    private fun say(dir: String, notice: UiNotice, ok: Boolean = false): Job? {
        _state.update { if (it.dir == dir) it.copy(notice = notice, ok = ok) else DubExportUi(dir, notice = notice, ok = ok) }
        return null
    }

    /** mp4 or mkv (a dub that keeps a Matroska picture) by the file, so the gallery keeps the name. */
    private fun mime(path: String) = io.github.alalkipgen.autoflow.core.io.MediaTypes.mimeOf(path)

    private companion object {
        /** Movie Recap's Medium music volume (`RecapModel.BGM_VOLUMES`). */
        const val DEFAULT_MUSIC_VOLUME = 0.18
    }
}

/** Dubbing caption style helpers: the hex check, and the parts of the burn's name. */
internal object CaptionStyles {
    /** `#RRGGBB` (with or without `#`), else null. */
    fun hex(text: String?): String? = text?.trim()?.let { if (it.startsWith("#")) it else "#$it" }?.takeIf { it.matches(Regex("#[0-9A-Fa-f]{6}")) }?.uppercase()

    /** `small` / `medium` / `large` as before, or `x1.4` for a custom factor. */
    fun sizeName(style: CaptionStyle): String = style.customSizeFactor?.let { "x${(style.effectiveSizeFactor * 100).roundToInt() / 100.0}" } ?: when (style.size) {
        CaptionSize.S -> "small"
        CaptionSize.M -> "medium"
        CaptionSize.L -> "large"
    }

    /** Nothing for the default look (white on the box), else `-` and 8 hex of the look, so each look is its own video. */
    fun lookSuffix(style: CaptionStyle): String {
        val look = style.copy(size = CaptionSize.M, customSizeFactor = null)
        if (look == DubbingTool.DEFAULT_CAPTIONS || look == DubbingTool.DEFAULT_CAPTIONS.copy(place = io.github.alalkipgen.autoflow.core.recap.CaptionPlace.DEFAULT)) return ""
        // A Caption Place counts only once one is set, so a look without one keeps its old name.
        val place = look.place?.let { "|${it.anchor}|${it.dx}|${it.dy}" }.orEmpty()
        return "-" + Sha256.hex("${look.effectiveColour}|${look.box}|${look.strokeWidth}|${look.strokeColour}$place".encodeToByteArray()).take(8)
    }
}

/** What a step of the export does, for its Jobs title and the step's progress (removing the original voices first). */
internal fun stepText(kind: String): UiText = when (kind) {
    DubMixer.EXPORT -> UiText.DUB_EXPORT_MAKING
    DubMixer.AUDIO -> UiText.DUB_EXPORT_SOUND
    DubMixer.PICTURE -> UiText.DUB_EXPORT_PICTURE
    io.github.alalkipgen.autoflow.media.audio.VoiceRemovalJob.KIND -> UiText.DUB_EXPORT_REMOVING
    else -> UiText.DUB_EXPORT_MIXING
}
