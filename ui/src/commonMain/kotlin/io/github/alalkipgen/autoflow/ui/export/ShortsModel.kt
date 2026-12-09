package io.github.alalkipgen.autoflow.ui.export

import androidx.compose.runtime.staticCompositionLocalOf
import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.config.ToolsConfig
import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.core.io.joinPath
import io.github.alalkipgen.autoflow.core.model.DubbingTool
import io.github.alalkipgen.autoflow.core.model.Mode
import io.github.alalkipgen.autoflow.core.recap.CaptionStyle
import io.github.alalkipgen.autoflow.core.recap.Srt
import io.github.alalkipgen.autoflow.core.recap.SrtCue
import io.github.alalkipgen.autoflow.core.recap.Transcript
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleDoc
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleExport
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleOps
import io.github.alalkipgen.autoflow.core.subtitles.TextChoice
import io.github.alalkipgen.autoflow.core.watch.BeatLedger
import io.github.alalkipgen.autoflow.core.watch.Highlights
import io.github.alalkipgen.autoflow.core.watch.ShortPicks
import io.github.alalkipgen.autoflow.core.workflow.WorkflowRules
import io.github.alalkipgen.autoflow.media.render.BurnFit
import io.github.alalkipgen.autoflow.media.render.FontInfo
import io.github.alalkipgen.autoflow.media.render.MediaTaskJob
import io.github.alalkipgen.autoflow.media.render.ShortRender
import io.github.alalkipgen.autoflow.media.render.SubtitleBurn
import io.github.alalkipgen.autoflow.ui.i18n.UiNotice
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.media.MediaTaskRun
import io.github.alalkipgen.autoflow.ui.media.MediaTasks
import io.github.alalkipgen.autoflow.ui.projects.OpenProject
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import io.github.alalkipgen.autoflow.ui.shell.DUBBING_SCREEN
import io.github.alalkipgen.autoflow.ui.shell.RECAP_SCREEN
import io.github.alalkipgen.autoflow.ui.shell.SUBTITLES_SCREEN
import io.github.alalkipgen.autoflow.ui.recap.SceneTranscriber
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * What a project's Shorts are cut from: the long [file] (relative to the project), its lines ([cues]:
 * the speech for the picks and the captions), its scene [cuts], the AI [ideas] when the Watch beats are approved, and
 * the captions' look. [needsDub] = a Dubbing project with no finished dub yet (Shorts are cut from the dub, so they
 * speak Burmese).
 */
data class ShortsSource(
    val file: String,
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val cues: List<SrtCue>,
    val cuts: List<Long> = emptyList(),
    val ideas: List<Highlights.Highlight> = emptyList(),
    val style: CaptionStyle = DubbingTool.DEFAULT_CAPTIONS,
    /** The source tool's saved Caption Fit (lines, "SHORT" / "LONG"); 0 / "" = by the Short's 9:16 frame (two Long lines). */
    val fitLines: Int = 0,
    val fitLength: String = "",
    /** The captions are already in the picture (a dub exported with Burmese subtitles): none are added. */
    val captionsBurned: Boolean = false,
    val screen: String,
    val needsDub: Boolean = false,
)

data class ShortsUi(val captions: Boolean = true, val notice: UiNotice? = null, val dir: String? = null)

/**
 * Export → Shorts in Movie Recap, Subtitles and Dubbing: up to five rule picks
 * ([ShortPicks.find] — speech and scene cuts, no AI) plus, when Watch was used and its beats approved, the AI ideas
 * ([Highlights.find]) first; Make Short renders one as a 9:16 video ([ShortRender]: blurred fill, captions in the source
 * tool's caption style, Caption Fit and Caption Place) into the project's `shorts/` as a media task (Jobs, progress, Cancel). A Burmese caption needs a Burmese font
 * (Settings → Fonts or built in), copied into `.cache/fonts` as the other burns do; the clip's `.ass` goes to
 * `.cache/shorts/`. An output already on disk is the finished Short (the same clip gets the same name).
 */
class ShortsModel(
    private val session: ProjectSession,
    private val fs: FileSystem,
    private val tasks: MediaTasks?,
    private val frames: RecapFrames? = null,
    private val config: ToolsConfig = ToolsConfig(),
) {
    private val _state = MutableStateFlow(ShortsUi())
    val state: StateFlow<ShortsUi> = _state.asStateFlow()
    val available: Boolean get() = tasks?.available == true
    val project: StateFlow<OpenProject?> get() = session.state
    val runs: StateFlow<List<MediaTaskRun>> get() = tasks?.runs ?: MutableStateFlow(emptyList())

    fun setCaptions(on: Boolean) { _state.value = _state.value.copy(captions = on, notice = null) }

    /** The open project's long video and its times; null when it has none. */
    fun source(open: OpenProject? = session.open): ShortsSource? {
        open ?: return null
        val p = open.project
        return when (p.mode) {
            Mode.MOVIE_RECAP -> recap(open)
            Mode.SUBTITLES -> subtitles(open)
            Mode.DUBBING -> dubbing(open)
            else -> null
        }
    }

    /** Ideas first, then the rule picks of [source]. */
    fun picks(source: ShortsSource): List<ShortPicks.Pick> =
        ShortPicks.withIdeas(source.ideas, ShortPicks.find(source.durationMs, source.cues, source.cuts))

    /** Whether a Short of [pick] gets captions with the current choice. */
    fun captioned(source: ShortsSource, pick: ShortPicks.Pick): Boolean =
        _state.value.captions && !source.captionsBurned && ShortPicks.clipCues(source.cues, pick.startMs, pick.endMs).isNotEmpty()

    /** The output of [pick] with the current captions choice (absolute). */
    fun output(open: OpenProject, source: ShortsSource, pick: ShortPicks.Pick): String =
        MediaTaskJob.absolute(open.dir, ShortRender.output(source.file, pick.startMs, pick.endMs, captioned(source, pick)))

    fun run(open: OpenProject, source: ShortsSource, pick: ShortPicks.Pick, runs: List<MediaTaskRun>): MediaTaskRun? {
        val out = output(open, source, pick)
        return runs.lastOrNull { it.projectDir == open.dir && it.output == out }
    }

    /** The Short is already on disk (made now or before). */
    fun saved(open: OpenProject, source: ShortsSource, pick: ShortPicks.Pick): Boolean =
        runCatching { fs.exists(output(open, source, pick)) }.getOrDefault(false)

    fun cancel(run: MediaTaskRun) { tasks?.cancel(run.id) }

    /** Make Short: the `.ass` and font when captioned, then the media task; null = [say] why. */
    fun make(pick: ShortPicks.Pick): MediaTaskRun? {
        val open = session.open ?: return null
        val t = tasks?.takeIf { it.available } ?: return say(open.dir, UiNotice(UiText.RESULT_DETAIL, "detail" to "This app cannot make videos here."))
        val source = source(open)?.takeIf { !it.needsDub } ?: return null
        run(open, source, pick, t.runs.value)?.takeIf { !it.state.finished }?.let { return it }
        val ass = if (captioned(source, pick)) writeAss(open, source, pick) ?: return null else null
        val task = ShortRender.task(source.file, pick.startMs, pick.endMs, ass, RecapFrames.FONTS_DIR, config.burn.x264Preset, config.burn.crf)
        say(open.dir, null)
        return t.start(task, open.dir, "${open.project.name} · Short ${clock(pick.startMs)}–${clock(pick.endMs)}", source.screen)
    }

    private fun writeAss(open: OpenProject, source: ShortsSource, pick: ShortPicks.Pick): String? {
        val cues = ShortPicks.clipCues(source.cues, pick.startMs, pick.endMs)
        val burmese = cues.any { c -> c.text.any { it in '\u1000'..'\u109F' } }
        val font = frames?.font(open.dir)
        if (font == null && burmese) return say(open.dir, UiNotice(UiText.SUB_BURN_NO_FONT))
        frames?.installFont(open, font, cues.joinToString("\n") { it.text })?.let { return say(open.dir, UiNotice(UiText.RESULT_DETAIL, "detail" to it)) }
        val ass = ShortRender.assPath(source.file, pick.startMs, pick.endMs)
        // The source tool's Caption Fit and Caption Place, on the Short's 9:16 frame.
        val fit = BurnFit.saved(source.fitLines, source.fitLength, ShortRender.WIDTH, ShortRender.HEIGHT)
        return try {
            fs.createDirectories(joinPath(open.dir, ass.substringBeforeLast('/')))
            fs.writeDurably(joinPath(open.dir, ass), SubtitleBurn.ass(cues, ShortRender.WIDTH, ShortRender.HEIGHT, font?.family ?: "Sans", source.style,
                fit.length, font?.let { FontInfo.parse(it.bytes)?.assScale }, maxLines = fit.lines, minCueMs = config.subtitles.minCueMs,
                fallback = frames?.fallback(open)).encodeToByteArray())
            ass
        } catch (e: Exception) {
            say(open.dir, UiNotice(UiText.RESULT_DETAIL, "detail" to (e.message ?: e::class.simpleName.orEmpty())))
        }
    }

    private fun recap(open: OpenProject): ShortsSource? {
        val recap = open.project.recap ?: return null
        val movie = recap.movie ?: return null
        val transcript = recap.sources.transcript?.let { (session.readJson(it, Transcript.serializer()) as? CoreResult.Ok)?.value }
            ?.lines?.map { SrtCue(it.startMs, it.endMs, it.text) }.orEmpty()
        val cues = transcript.ifEmpty {
            recap.sources.subtitles?.let {
                runCatching { Srt.parse(fs.read(SceneTranscriber.subtitlesFile(open.dir)).decodeToString().removePrefix("\uFEFF")) }.getOrNull()
            }.orEmpty()
        }
        val ideas = recap.watch?.takeIf { it.approved && WorkflowRules.canUseLedger(recap).allowed }?.ledger
            ?.let { (session.readJson(it, BeatLedger.serializer()) as? CoreResult.Ok)?.value }?.let { Highlights.find(it.beats) }.orEmpty()
        return ShortsSource(movie.file, movie.durationMs, movie.width, movie.height, cues, recap.scenes.map { it.startMs }, ideas,
            recap.captionStyle, recap.captionLines, recap.captionLength, screen = RECAP_SCREEN)
    }

    private fun subtitles(open: OpenProject): ShortsSource? {
        val video = open.project.subtitles?.video ?: return null
        val doc = doc(open)
        val cues = doc?.let { SubtitleOps.toSrt(it, SubtitleExport.defaultChoice(it)) }.orEmpty()
        val tool = open.project.subtitles
        return ShortsSource(video.file, video.durationMs, video.width, video.height, cues, style = tool?.burnStyle ?: DubbingTool.DEFAULT_CAPTIONS,
            fitLines = tool?.burnLines ?: 0, fitLength = tool?.burnLength.orEmpty(), screen = SUBTITLES_SCREEN)
    }

    /** Dubbing: cut from the newest finished dub of the current script (so the Short speaks Burmese), with its Burmese lines. */
    private fun dubbing(open: OpenProject): ShortsSource? {
        val video = open.project.subtitles?.video ?: return null
        val tool = open.project.dubbing ?: return null
        val doc = doc(open)
        val cues = doc?.let { SubtitleOps.toSrt(it, TextChoice.BURMESE) }.orEmpty()
        val dub = dubFile(open)
        return ShortsSource(dub ?: video.file, video.durationMs, video.width, video.height, cues, style = tool.captionStyle,
            fitLines = tool.burnLines, fitLength = tool.burnLength, captionsBurned = tool.burnSubtitles, screen = DUBBING_SCREEN, needsDub = dub == null)
    }

    /** `exports/<base>-dub-<key>.<mp4|mkv>` of the current script version (relative); the last by name when there are several. */
    internal fun dubFile(open: OpenProject): String? {
        val base = SubtitleExport.fileName(open.project.name, TextChoice.BURMESE, open.project.subtitles?.current?.value.orEmpty(), "srt").removeSuffix(".srt")
        val names = runCatching { fs.list(joinPath(open.dir, SubtitleExport.EXPORTS_DIR)) }.getOrDefault(emptyList())
            .map { it.substringAfterLast('/').substringAfterLast('\\') }
        return names.filter { it.startsWith("$base-dub-") && ".part." !in it && (it.endsWith(".mp4") || it.endsWith(".mkv")) }
            .sorted().lastOrNull()?.let { "${SubtitleExport.EXPORTS_DIR}/$it" }
    }

    private fun doc(open: OpenProject): SubtitleDoc? = open.project.subtitles?.current
        ?.let { (session.readJson(it, SubtitleDoc.serializer()) as? CoreResult.Ok)?.value }

    private fun say(dir: String, notice: UiNotice?): Nothing? { _state.value = _state.value.copy(notice = notice, dir = dir); return null }

    companion object {
        fun clock(ms: Long): String = io.github.alalkipgen.autoflow.ui.recap.RecapModel.clock(ms)
    }
}

/** The Shorts export card's model; null where the app cannot make videos (tests without one). */
val LocalShorts = staticCompositionLocalOf<ShortsModel?> { null }
