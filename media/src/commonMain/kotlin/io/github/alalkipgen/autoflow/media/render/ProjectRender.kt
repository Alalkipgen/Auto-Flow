package io.github.alalkipgen.autoflow.media.render

import io.github.alalkipgen.autoflow.core.dubbing.DubMarks
import io.github.alalkipgen.autoflow.core.lyrics.CaptionLangs
import io.github.alalkipgen.autoflow.core.lyrics.LyricLine
import io.github.alalkipgen.autoflow.core.lyrics.LyricTranslations
import io.github.alalkipgen.autoflow.core.model.ArtifactId
import io.github.alalkipgen.autoflow.core.model.LyricPosition
import io.github.alalkipgen.autoflow.core.model.Project
import io.github.alalkipgen.autoflow.core.recap.CaptionPlace
import io.github.alalkipgen.autoflow.core.recap.CaptionStyle
import io.github.alalkipgen.autoflow.core.recap.Layer
import io.github.alalkipgen.autoflow.core.recap.LayerParams
import io.github.alalkipgen.autoflow.core.recap.LayerType
import io.github.alalkipgen.autoflow.core.recap.SrtCue
import io.github.alalkipgen.autoflow.core.text.CaptionWidths
import io.github.alalkipgen.autoflow.core.text.WordTiming

/**
 * Project → [RenderGraph] / [RenderJob] for the Export screen: one clip per shot in number order (the
 * accepted video, cut or held to the shot length; else a "#NN — pending" card), the song from 0:00 replacing the
 * clips' sound, each shot's `lyricsMy` at the bottom for that shot's time, and the ratio preset. Shots are joined
 * with cuts only, so the lyrics stay on their shots. No font = no lyric overlays (libass must not fall back to a
 * system font for Burmese, docs/ARCHITECTURE.md Rendering). With synced line timings each line shows at its
 * own time instead. Lyrics are fitted like burned subtitles: at most [BurnFit.lines] lines of the fitting
 * length on screen; a longer lyric is shown in parts one after another inside its own time, never mid-syllable.
 */
object ProjectRender {
    /**
     * [videoFile] gives the file of an accepted video (absolute, or relative to the project folder) or null when it
     * is missing on disk; [songFile] likewise for the song; [font] is the font family for lyrics and cards.
     * [timings] (song time) replace the per-shot lyrics: one overlay per line, cut at the video's end.
     * [fit] = lines on screen and line length (null = [BurnFit.auto] for the frame), measured ([CaptionLayout.lines]).
     * [markAspect] = the watermark image's height / width (so a bottom logo sits inside the safe area, and the lyrics
     * beside it stay clear of it). [minCueMs] = the shortest part a long lyric is split into, when its time allows.
     */
    fun graph(
        project: Project,
        quality: Quality,
        songFile: String?,
        videoFile: (ArtifactId) -> String?,
        font: String?,
        timings: List<LyricLine>? = null,
        fit: BurnFit? = null,
        markAspect: Float = 1f,
        minCueMs: Long = 0,
    ): RenderGraph {
        val output = RenderPresets.of(project.settings.ratio, quality)
        val shots = project.shots.filter { it.durationMs > 0 }.sortedBy { it.number }
        val clips = dissolve(shots, project.settings.sectionDissolve, shots.map { shot ->
            val video = shot.acceptedVideo?.takeIf { videoFile(it) != null }
            Clip(video, trimOutMs = shot.durationMs, label = if (video == null) pendingLabel(shot.number) else "")
        })
        // The project's lyric style and place; the preview draws these same overlays.
        val style = project.settings.lyricStyle ?: CaptionStyle()
        val size = kotlin.math.round(lyricSizePx(output) * style.effectiveSizeFactor).toInt()
        // The captions' languages; two languages = room for each line's translation under it.
        val langs = project.settings.captionLangs
        val translated = LyricTranslations.map(project.lyricTranslations)
        val chosen = fit ?: BurnFit.auto(output.width, output.height)
        val lines = chosen.lines * (if (langs == CaptionLangs.BOTH) 2 else 1)
        val total = shots.sumOf { it.durationMs }
        val cues = when {
            font == null -> emptyList()
            !timings.isNullOrEmpty() -> timings.mapNotNull { line ->
                val end = minOf(line.endMs, total)
                if (line.text.isBlank() || line.startMs < 0 || end <= line.startMs) null
                    else SrtCue(line.startMs, end, LyricTranslations.caption(clean(line.text), langs, translated))
            }
            else -> {
                var start = 0L
                shots.mapNotNull { shot ->
                    val from = start
                    start += shot.durationMs
                    if (shot.lyricsMy.isBlank()) null
                    else SrtCue(from, from + shot.durationMs, LyricTranslations.caption(clean(shot.lyricsMy), langs, translated))
                }
            }
        }
        val position = project.settings.lyricPosition
        // Caption Place: the lyric position is the anchor; the style keeps the owner's nudges.
        val place = CaptionPlace(position, style.place?.dx ?: 0, style.place?.dy ?: 0)
        val stroke = SubtitleBurn.strokePx(style, output.width, output.height)
        val lineEm = CaptionWidths.of(font).lineEm
        val logo = project.settings.mvWatermark?.let { m -> SafeArea.markRect(m.anchor, m.widthPercent, output, markAspect) }
        fun overlay(c: SrtCue, px: Int, centerY: Float?, colour: String = style.effectiveColour, steps: List<KaraokeStep> = emptyList()) = Overlay(c.text,
            c.startMs, c.endMs, font!!, px, color = colour, position = CaptionLayout.pos(place), anim = Anim.FADE, centerY = centerY, box = style.box,
            strokeWidth = stroke, strokeColour = style.strokeColour, nudgeX = place.dx / 100f, nudgeY = if (centerY == null) place.dy / 100f else 0f,
            karaoke = steps)
        val fitLines = CaptionLayout.lines(output.width, output.height, size, font.orEmpty(), chosen.length, style.box, stroke,
            listOfNotNull(logo), lines, place)
        // Word karaoke (synced timings, the sung lyrics only): each line's syllables spread over its time by their shape.
        val words = { c: SrtCue -> WordTiming.interpolate(c.text, c.startMs, c.endMs) }
            .takeIf { project.settings.wordKaraoke && !timings.isNullOrEmpty() && langs == CaptionLangs.ORIGINAL }
        val timed = if (font == null) emptyList() else SubtitleBurn.karaoke(cues, fitLines, lines, minCueMs, words)
        val parts = timed.map { it.first }
        // Line karaoke (synced timings only) — the next part, dimmed, waits under the part being sung.
        val karaoke = project.settings.karaoke && !timings.isNullOrEmpty()
        val edge = CaptionLayout.edge(size, style.box, stroke)
        val lyricOverlays = parts.flatMapIndexed { i, c ->
            val next = parts.getOrNull(i + 1)?.takeIf { karaoke && it.startMs - c.endMs <= KARAOKE_GAP_MS }
            val n = c.text.lines().size
            val steps = timed[i].second
            if (next == null) return@flatMapIndexed listOf(overlay(c, size, null, steps = steps))
            val m = next.text.lines().size
            // The two blocks stacked, each with its own padding or outline, placed as one at the lyric position.
            val own = SafeArea.blockHeight(output, n, size, lineEm, edge)
            val both = own + SafeArea.blockHeight(output, m, size, lineEm, edge)
            val top = when (position) {
                LyricPosition.BOTTOM -> 1f - SafeArea.of(output).bottom - both
                LyricPosition.MIDDLE -> 0.5f - both / 2f
                LyricPosition.TOP -> SafeArea.of(output).top
            } + place.dy / 100f
            listOf(overlay(c, size, top + own / 2f, steps = steps),
                overlay(c.copy(text = next.text), size, top + own + (both - own) / 2f, KARAOKE_DIM + style.effectiveColour.removePrefix("#")))
        }
        // The title card over the first seconds, the end card over the last, 1.4× the lyrics, centred
        // (at the top when the lyrics are in the middle).
        val cardMs = minOf(CARD_MS, total / 2)
        val cardSize = kotlin.math.round(size * CARD_SCALE).toInt()
        val cardCues = listOfNotNull(
            project.settings.titleCard.trim().takeIf { it.isNotEmpty() }?.let { SrtCue(0, cardMs, clean(it)) },
            project.settings.endCard.trim().takeIf { it.isNotEmpty() }?.let { SrtCue(total - cardMs, total, clean(it)) },
        ).takeIf { font != null && cardMs > 0 }.orEmpty()
        val cardLines = CaptionLayout.lines(output.width, output.height, cardSize, font.orEmpty(), BurnLength.LONG, style.box, stroke)
        val cards = SubtitleBurn.parts(cardCues, cardLines, CARD_LINES).map { c ->
            val n = c.text.lines().size
            overlay(c, cardSize, if (position == LyricPosition.MIDDLE)
                SafeArea.blockCenterY(LyricPosition.TOP, output, n, cardSize, lineEm, CaptionLayout.edge(cardSize, style.box, stroke)) else 0.5f)
                .copy(nudgeX = 0f)
        }
        val overlays = lyricOverlays + cards
        // The watermark / logo over the whole video, inside the safe area (a project path, as Recap's).
        val layers = listOfNotNull(project.settings.mvWatermark?.let { m ->
            Layer(id = "watermark", type = LayerType.IMAGE, rect = logo ?: SafeArea.markRect(m.anchor, m.widthPercent, output, markAspect),
                fromMs = 0, toMs = null, params = LayerParams(image = m.file, opacity = DubMarks.OPACITY))
        })
        // The song's fades (at most half the video each) and volume.
        val settings = project.settings
        val audio = songFile?.let {
            AudioTrack(it, fadeInMs = settings.songFadeInMs.coerceIn(0, (total / 2).toInt()),
                fadeOutMs = settings.songFadeOutMs.coerceIn(0, (total / 2).toInt()), volume = settings.songVolume.coerceIn(0.0, 4.0))
        }
        return RenderGraph(clips = clips, audio = audio, overlays = overlays, output = output, layers = layers)
    }

    /** A card's time (at most half the video), size (× the lyrics') and lines. */
    const val CARD_MS = 3_000L
    const val CARD_SCALE = 1.4
    const val CARD_LINES = 3

    /** The karaoke's next line shows only when it follows within this; its colour's alpha (≈ 55 %). */
    const val KARAOKE_GAP_MS = 5_000L
    const val KARAOKE_DIM = "#8C"

    /** The dissolve at a section change (at most half the new shot). */
    const val DISSOLVE_MS = 500L

    /**
     * When [on], a shot whose section differs from the one before starts with a [DISSOLVE_MS]
     * crossfade; the shot before is held that much longer, so the crossfade overlaps it and every shot (and its
     * lyrics) still starts at its own song time — the video's length does not change.
     */
    fun dissolve(shots: List<io.github.alalkipgen.autoflow.core.model.Shot>, on: Boolean, clips: List<Clip>): List<Clip> {
        if (!on) return clips
        val out = clips.toMutableList()
        for (i in 1 until shots.size) {
            val a = shots[i - 1].section
            val b = shots[i].section
            if (a == null || b == null || a == b) continue
            val ms = minOf(DISSOLVE_MS, shots[i].durationMs / 2)
            if (ms <= 0) continue
            out[i - 1] = out[i - 1].copy(trimOutMs = out[i - 1].trimOutMs + ms)
            out[i] = out[i].copy(transition = Transition.CROSSFADE, transitionMs = ms.toInt())
        }
        return out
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
        markAspect: Float = 1f,
        minCueMs: Long = 0,
    ): RenderJob {
        val found = mutableMapOf<ArtifactId, String>()
        val graph = graph(project, quality, songFile, { id -> videoFile(id)?.also { found[id] = it } }, font, timings, fit, markAspect, minCueMs)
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

    /** The lyric's own lines, trimmed, blank lines dropped (their breaks are where parts are split first). */
    fun clean(text: String): String = text.lines().map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n")
}
