package io.github.alalkipgen.autoflow.media.render

import io.github.alalkipgen.autoflow.core.dubbing.DubMarks
import io.github.alalkipgen.autoflow.core.lyrics.LyricLine
import io.github.alalkipgen.autoflow.core.model.ArtifactId
import io.github.alalkipgen.autoflow.core.model.Project
import io.github.alalkipgen.autoflow.core.recap.CaptionStyle
import io.github.alalkipgen.autoflow.core.recap.Layer
import io.github.alalkipgen.autoflow.core.recap.LayerParams
import io.github.alalkipgen.autoflow.core.recap.LayerType
import io.github.alalkipgen.autoflow.core.recap.SrtCue

/**
 * Project → [RenderGraph] / [RenderJob] for the Export screen (PLAN Q-09 b): one clip per shot in number order (the
 * accepted video, cut or held to the shot length; else a "#NN — pending" card), the song from 0:00 replacing the
 * clips' sound, each shot's `lyricsMy` at the bottom for that shot's time, and the ratio preset. Shots are joined
 * with cuts only, so the lyrics stay on their shots. No font = no lyric overlays (libass must not fall back to a
 * system font for Burmese, specs/render-graph.md). With synced line timings (PLAN Q-11, D-30) each line shows at its
 * own time instead. Lyrics are fitted like burned subtitles (P10-3, D-91): at most [BurnFit.lines] lines of the fitting
 * length on screen; a longer lyric is shown in parts one after another inside its own time, never mid-syllable.
 */
object ProjectRender {
    /**
     * [videoFile] gives the file of an accepted video (absolute, or relative to the project folder) or null when it
     * is missing on disk; [songFile] likewise for the song; [font] is the font family for lyrics and cards.
     * [timings] (song time) replace the per-shot lyrics: one overlay per line, cut at the video's end.
     * [fit] = lines on screen (null = [BurnFit.auto] for the frame); [maxChars] = the longest line for its length.
     * [markAspect] = the watermark image's height / width (P10-10, so a bottom logo sits inside the safe area).
     */
    fun graph(
        project: Project,
        quality: Quality,
        songFile: String?,
        videoFile: (ArtifactId) -> String?,
        font: String?,
        timings: List<LyricLine>? = null,
        fit: BurnFit? = null,
        maxChars: Int = DEFAULT_SHORT_CHARS,
        markAspect: Float = 1f,
    ): RenderGraph {
        val output = RenderPresets.of(project.settings.ratio, quality)
        val shots = project.shots.filter { it.durationMs > 0 }.sortedBy { it.number }
        val clips = shots.map { shot ->
            val video = shot.acceptedVideo?.takeIf { videoFile(it) != null }
            Clip(video, trimOutMs = shot.durationMs, label = if (video == null) pendingLabel(shot.number) else "")
        }
        // P10-9 (D-120): the project's lyric style and place; the preview draws these same overlays.
        val style = project.settings.lyricStyle ?: CaptionStyle()
        val size = kotlin.math.round(lyricSizePx(output) * style.effectiveSizeFactor).toInt()
        val lines = (fit ?: BurnFit.auto(output.width, output.height)).lines
        val total = shots.sumOf { it.durationMs }
        val cues = when {
            font == null -> emptyList()
            !timings.isNullOrEmpty() -> timings.mapNotNull { line ->
                val end = minOf(line.endMs, total)
                if (line.text.isBlank() || line.startMs < 0 || end <= line.startMs) null else SrtCue(line.startMs, end, clean(line.text))
            }
            else -> {
                var start = 0L
                shots.mapNotNull { shot ->
                    val from = start
                    start += shot.durationMs
                    if (shot.lyricsMy.isBlank()) null else SrtCue(from, from + shot.durationMs, clean(shot.lyricsMy))
                }
            }
        }
        val overlays = if (font == null) emptyList()
            else SubtitleBurn.parts(cues, SafeArea.width(output), size, maxChars, lines).map {
                Overlay(it.text, it.startMs, it.endMs, font, size, color = style.effectiveColour, anim = Anim.FADE,
                    centerY = SafeArea.lyricCenterY(project.settings.lyricPosition, output, it.text.lines().size, size, style.box),
                    box = style.box, strokeWidth = style.strokeWidth, strokeColour = style.strokeColour)
            }
        // P10-10 (D-121): the watermark / logo over the whole video, inside the safe area (a project path, as Recap's).
        val layers = listOfNotNull(project.settings.mvWatermark?.let { m ->
            Layer(id = "watermark", type = LayerType.IMAGE, rect = SafeArea.markRect(m.anchor, m.widthPercent, output, markAspect),
                fromMs = 0, toMs = null, params = LayerParams(image = m.file, opacity = DubMarks.OPACITY))
        })
        return RenderGraph(clips = clips, audio = songFile?.let { AudioTrack(it) }, overlays = overlays, output = output, layers = layers)
    }

    /** The queued render: [graph] plus the accepted-video files it uses (keyed by artifact id). */
    fun job(
        project: Project,
        projectDir: String,
        quality: Quality,
        songFile: String?,
        videoFile: (ArtifactId) -> String?,
        font: String?,
        fontsDir: String,
        outputName: String,
        title: String,
        timings: List<LyricLine>? = null,
        fit: BurnFit? = null,
        maxChars: Int = DEFAULT_SHORT_CHARS,
        markAspect: Float = 1f,
    ): RenderJob {
        val found = mutableMapOf<ArtifactId, String>()
        val graph = graph(project, quality, songFile, { id -> videoFile(id)?.also { found[id] = it } }, font, timings, fit, maxChars, markAspect)
        val files = graph.clips.mapNotNull { it.artifact }.distinct().mapNotNull { id -> found[id]?.let { id.value to it } }.toMap()
        return RenderJob(
            title = title,
            graph = graph,
            workDir = projectDir,
            files = files,
            songPath = songFile,
            fontsDir = fontsDir,
            outputName = outputName,
            placeholderFont = font,
        )
    }

    fun pendingLabel(number: Int) = "#${number.toString().padStart(2, '0')} — pending"

    /** Lyric em size: 1/15 of the short side (72 px at 1080, 36 px at 540). */
    fun lyricSizePx(output: Output): Int = minOf(output.width, output.height) / 15

    /** Rough characters per lyric line before breaking at a space: narrow (9:16, 4:5) 22, square 28, wide 40. */
    fun lineChars(output: Output): Int = when {
        output.width * 10 < output.height * 9 -> 22
        output.width * 10 <= output.height * 11 -> 28
        else -> 40
    }

    /** `subtitles.shortCharsPerLine`'s default: the longest Short lyric line before the frame width limits it. */
    const val DEFAULT_SHORT_CHARS = 30

    /** The lyric's own lines, trimmed, blank lines dropped (their breaks are where parts are split first). */
    fun clean(text: String): String = text.lines().map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n")
}
