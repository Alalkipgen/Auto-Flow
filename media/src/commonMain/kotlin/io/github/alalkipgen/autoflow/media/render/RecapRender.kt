package io.github.alalkipgen.autoflow.media.render

import io.github.alalkipgen.autoflow.core.config.ToolsConfig
import io.github.alalkipgen.autoflow.core.model.Ratio
import io.github.alalkipgen.autoflow.core.recap.BlockTake
import io.github.alalkipgen.autoflow.core.recap.CaptionStyle
import io.github.alalkipgen.autoflow.core.recap.FitRow
import io.github.alalkipgen.autoflow.core.recap.Layer
import io.github.alalkipgen.autoflow.core.recap.LayerParams
import io.github.alalkipgen.autoflow.core.recap.LayerType
import io.github.alalkipgen.autoflow.core.recap.Lexicon
import io.github.alalkipgen.autoflow.core.recap.Look
import io.github.alalkipgen.autoflow.core.recap.Recap
import io.github.alalkipgen.autoflow.core.recap.RecapBlock
import io.github.alalkipgen.autoflow.core.recap.RecapFit
import io.github.alalkipgen.autoflow.core.recap.RecapRulesV2
import io.github.alalkipgen.autoflow.core.recap.RecapScript
import io.github.alalkipgen.autoflow.core.recap.RecapStory
import io.github.alalkipgen.autoflow.core.recap.RecapV2
import io.github.alalkipgen.autoflow.core.recap.RecapVisuals
import io.github.alalkipgen.autoflow.core.recap.SmartFitConfig
import io.github.alalkipgen.autoflow.core.recap.SpokenText
import io.github.alalkipgen.autoflow.core.recap.Srt
import io.github.alalkipgen.autoflow.core.recap.SrtCue
import io.github.alalkipgen.autoflow.core.recap.VoiceTake
import io.github.alalkipgen.autoflow.core.recap.toV2
import io.github.alalkipgen.autoflow.core.text.WordSpan
import io.github.alalkipgen.autoflow.core.text.WordTimes
import io.github.alalkipgen.autoflow.core.text.WordTiming

/**
 * Movie Recap → [RenderGraph] / [RenderJob], from the v2 project data
 *: per story block, every clip in order (length from [RecapFit]: the block, or the take + 0.4 s running on
 * past its last clip), the block's current take — the chosen one, else the newest, not stale — 0.2 s into the block,
 * the movie's sound at `movieVolume`, the looks, every `recap.layers` layer plus the Brand Kit watermark, and the
 * captions (each voiced block's text over its take in chunks of the Recap caption fit's lines, or at the owner's
 * chunk edges `captions.chunkEdits`; burned in when `captions.burn` and a font is set; always as `.srt` — the same
 * cues), and the sound settings (`recap.audio`): voice polish, background music [bgmFile] with ducking, loudness;
 * with `audio.removeVoices` the caller passes the movie's music & effects as `movieSound`, read at each clip's times.
 * A film moment (`RecapBlock.film`) is never voiced or captioned: its clips play the film's own track at full level
 * ([Clip.film]) and the music goes down under them.
 * The v1 overloads convert with [toV2] (lossless) and use the same code.
 */
object RecapRender {
    /** A block's take resolved to its file (relative to the project folder or absolute). */
    data class Voiced(val take: BlockTake, val file: String)

    fun graph(
        recap: RecapV2,
        story: RecapStory,
        ratio: Ratio,
        quality: Quality,
        takeFile: (BlockTake) -> String?,
        font: String?,
        bgmFile: String? = null,
        lexicon: Lexicon = Lexicon.EMPTY,
        fit: SmartFitConfig = SmartFitConfig(),
        /** The movie's music & effects (voice removal) played as the movie's sound; null = the movie's own. */
        movieSound: String? = null,
        /** `config/tools.json` subtitles: the Short / Long ratio of the Recap caption fit. */
        subtitles: ToolsConfig.Subtitles = ToolsConfig.Subtitles(),
        /** Word karaoke: a take file's word timing for the text it says ([captionKaraoke]); null = off. */
        takeWords: ((String, String) -> WordTimes?)? = null,
    ): RenderGraph {
        val movie = requireNotNull(recap.movie) { "no movie" }
        val output = outputFor(recap, ratio, quality)
        val layout = layout(recap, story, takeFile, lexicon, fit)
        // Every clip of every block in order; Smart Fit: slowFactor on the clips (SLOW_VIDEO), speedFactor on
        // the voice (SPEED), the played length of a held last clip (FREEZE).
        // A film moment's clips play the film's own sound (no take, no caption: its block is never voiced here).
        val clips = layout.flatMap { p ->
            val film = story.blocks[p.row.segment].film
            p.clips.map { c -> Clip(artifact = null, source = movie.file, trimInMs = c.inMs, trimOutMs = c.outMs, slowFactor = p.row.videoSlow,
                sourceDurationMs = c.playMs, film = film) }
        }
        val cues = layout.mapNotNull { p ->
            p.voiced?.let { VoiceCue(it.file, p.startMs + p.row.leadMs, speedFactor = p.row.voiceSpeed, trimStartMs = it.take.leadMs) }
        }
        val overlays = if (font == null || !recap.burnCaptions) emptyList()
            else captions(layout, recap, story, output, subtitles, font, lexicon, takeWords).map { (c, steps) -> captionOverlay(recap, output, c, font, steps) }
        // Brand Kit watermark layer: position driven by watermarkAnchor.
        val watermarkLayers = recap.visual.watermarkFile?.let { wf ->
            listOf(
                Layer(
                    id = "watermark",
                    type = LayerType.IMAGE,
                    rect = recap.visual.watermarkRect(),
                    fromMs = 0,
                    toMs = null,
                    params = LayerParams(image = wf, opacity = 0.75f),
                )
            )
        }.orEmpty()

        return RenderGraph(
            clips = clips,
            overlays = overlays,
            output = output,
            voice = VoiceTrack(
                cues,
                clipsVolume = recap.movieVolume,
                polish = recap.audio.polish,
                music = bgmFile?.let { MusicBed(it, recap.audio.bgmVolume, recap.audio.duck) },
                loudnessLufs = recap.audio.loudnessLufs.takeIf { recap.audio.loudness },
                clipsSound = movieSound?.takeIf { recap.movieVolume > 0 },
            ),
            looks = recap.looks,
            // The project's own layers in their order, the watermark on top.
            layers = recap.layers + watermarkLayers,
            masks = recap.visual.masks,
            background = recap.visual.background,
            backgroundColour = recap.visual.backgroundColour,
            backgroundImageFile = recap.visual.backgroundImageFile,
        )
    }

    /** The exact same native-v2 layout as [graph], including every clip, current take, Fit and missing files. */
    fun timeline(
        recap: RecapV2,
        story: RecapStory,
        takeFile: (BlockTake) -> String?,
        output: Output,
        lexicon: Lexicon = Lexicon.EMPTY,
        fit: SmartFitConfig = SmartFitConfig(),
        subtitles: ToolsConfig.Subtitles = ToolsConfig.Subtitles(),
        /** The caption font's family: the lines are measured with its widths (null = Pyidaungsu's). */
        font: String? = null,
        takeWords: ((String, String) -> WordTimes?)? = null,
    ): RecapTimeline {
        val placed = layout(recap, story, takeFile, lexicon, fit)
        val duration = recap.movie?.durationMs ?: 0
        val clips = placed.flatMap { p ->
            var at = p.startMs
            p.clips.mapIndexed { ordinal, c ->
                RecapTimelineClip(story.blocks[p.row.segment].id, ordinal, at, at + c.durationMs,
                    c.inMs, p.row.videoSlow, duration, c.playMs, film = story.blocks[p.row.segment].film).also { at += c.durationMs }
            }
        }
        val voice = placed.mapNotNull { p ->
            p.voiced?.let { VoiceCue(it.file, p.startMs + p.row.leadMs, speedFactor = p.row.voiceSpeed, trimStartMs = it.take.leadMs) }
        }
        val captions = if (recap.burnCaptions) captions(placed, recap, story, output, subtitles, font, lexicon, takeWords) else emptyList()
        return RecapTimeline(clips, captions.map { it.first }, voice, captions.filter { it.second.isNotEmpty() }.toMap())
    }

    /** v1 shape: [graph] of [Recap.toV2]. */
    fun graph(
        recap: Recap,
        script: RecapScript,
        ratio: Ratio,
        quality: Quality,
        takeFile: (VoiceTake) -> String?,
        font: String?,
        bgmFile: String? = null,
    ): RenderGraph {
        val (v2, story) = recap.toV2(script)
        return graph(v2, story, ratio, quality, v1Files(recap, takeFile), font, bgmFile)
    }

    /**
     * Captions on the lowest blur box: its centre in the output (0–1 of the height), or null for the usual
     * bottom place (no such box, turned off, or the box is cropped away by Fill frame).
     */
    fun captionY(recap: RecapV2, output: Output): Float? {
        val mask = recap.visual.captionMask ?: return null
        val movie = recap.movie ?: return null
        val y = RecapVisuals.outputY(
            mask.centerY, movie.width, movie.height, output.width, output.height,
            zoom = Look.ZOOM in recap.looks, fill = Look.FILL in recap.looks,
        )
        return y.takeIf { it in 0.05f..0.95f }
    }

    /**
     * Captions on a box are centred on it across too (a Custom box need not be in the middle), after Mirror /
     * Zoom / Fill like the box; null with no caption box, as [captionY]. A full-width strip's centre is the frame's
     * centre, as before.
     */
    fun captionX(recap: RecapV2, output: Output): Float? {
        captionY(recap, output) ?: return null
        val mask = recap.visual.captionMask ?: return null
        val movie = recap.movie ?: return null
        // Mirror flips the picture after the boxes are blurred: the box (and its caption) lands on the other side.
        val x = if (Look.MIRROR in recap.looks) 1f - mask.centerX else mask.centerX
        return RecapVisuals.outputX(
            x, movie.width, movie.height, output.width, output.height,
            zoom = Look.ZOOM in recap.looks, fill = Look.FILL in recap.looks,
        )
    }

    /**
     * One burned-in caption cue as the export draws it: size, colour, outline (its 1080p width scaled to the output) or
     * box, at its Caption Place — Bottom = on the caption box when there is one, else the safe area's bottom — moved by
     * the nudges; the block is kept inside the frame ([CaptionLayout.block]).
     */
    fun captionOverlay(recap: RecapV2, output: Output, cue: SrtCue, font: String, steps: List<KaraokeStep> = emptyList()): Overlay {
        val style = recap.captionStyle
        val place = style.place
        val bottom = (place?.anchor ?: io.github.alalkipgen.autoflow.core.model.LyricPosition.BOTTOM) ==
            io.github.alalkipgen.autoflow.core.model.LyricPosition.BOTTOM
        return Overlay(
            cue.text, cue.startMs, cue.endMs, font, captionSizePx(output, style),
            color = style.effectiveColour, position = CaptionLayout.pos(place),
            centerY = if (bottom) captionY(recap, output) else null, centerX = if (bottom) captionX(recap, output) else null,
            box = style.box, strokeWidth = SubtitleBurn.strokePx(style, output.width, output.height), strokeColour = style.strokeColour,
            nudgeX = (place?.dx ?: 0) / 100f, nudgeY = (place?.dy ?: 0) / 100f, karaoke = steps,
        )
    }

    /**
     * Where the export draws the captions, in the Recap preview's terms: [x] / [y] in 0–1 of the movie picture — the
     * centre of the caption block ([CaptionLayout.block] of [text]: its Caption Place, on the caption box or at the safe
     * area's bottom, kept inside the frame); [bottom] is always false now (the block is placed whole);
     * [emOfPicture] = the caption's em size over the movie-picture height. Null when the caption sits outside the
     * picture (on the bars or the background), where the preview cannot show it.
     */
    data class CaptionSpot(val x: Float, val y: Float, val bottom: Boolean, val emOfPicture: Float)

    fun captionSpot(recap: RecapV2, output: Output, text: String = "က"): CaptionSpot? {
        val movie = recap.movie ?: return null
        val zoom = Look.ZOOM in recap.looks
        val fill = Look.FILL in recap.looks
        val block = CaptionLayout.block(captionOverlay(recap, output, SrtCue(0, 1, text), ""), output.width, output.height)
        val ox = block.centerX.toFloat() / output.width.coerceAtLeast(1)
        val oy = block.centerY.toFloat() / output.height.coerceAtLeast(1)
        val mx = RecapVisuals.movieX(ox, movie.width, movie.height, output.width, output.height, zoom, fill)
            .let { if (Look.MIRROR in recap.looks) 1f - it else it }
        val my = RecapVisuals.movieY(oy, movie.width, movie.height, output.width, output.height, zoom, fill)
        if (mx !in 0f..1f || my !in 0f..1f) return null
        val em = captionSizePx(output, recap.captionStyle) / RecapVisuals.pictureHeightPx(movie.width, movie.height, output.width, output.height, zoom, fill)
        return CaptionSpot(mx, my, bottom = false, emOfPicture = em)
    }

    fun captionY(recap: Recap, output: Output): Float? {
        val mask = recap.visual.captionMask ?: return null
        val movie = recap.movie ?: return null
        val y = RecapVisuals.outputY(
            mask.centerY, movie.width, movie.height, output.width, output.height,
            zoom = Look.ZOOM in recap.looks, fill = Look.FILL in recap.looks,
        )
        return y.takeIf { it in 0.05f..0.95f }
    }

    fun job(
        recap: RecapV2,
        story: RecapStory,
        ratio: Ratio,
        projectDir: String,
        quality: Quality,
        takeFile: (BlockTake) -> String?,
        font: String?,
        fontsDir: String,
        outputName: String,
        title: String,
        bgmFile: String? = null,
        lexicon: Lexicon = Lexicon.EMPTY,
        imageFile: (String) -> String? = { null },
        fit: SmartFitConfig = SmartFitConfig(),
        movieSound: String? = null,
        subtitles: ToolsConfig.Subtitles = ToolsConfig.Subtitles(),
        takeWords: ((String, String) -> WordTimes?)? = null,
    ): RenderJob {
        val graph = graph(recap, story, ratio, quality, takeFile, font, bgmFile, lexicon, fit, movieSound, subtitles, takeWords)
        return RenderJob(
            title = title,
            graph = graph,
            workDir = projectDir,
            // Layer images by artifact id (`im_…`) → their files; one that is not found fails the render.
            files = graph.layers.mapNotNull { it.params.image }.distinct().mapNotNull { id -> imageFile(id)?.let { id to it } }.toMap(),
            fontsDir = fontsDir,
            outputName = outputName,
            srt = Srt.write(captions(recap, story, takeFile, graph.output, lexicon, fit, subtitles, font)),
        )
    }

    /** v1 shape: [job] of [Recap.toV2]. */
    fun job(
        recap: Recap,
        script: RecapScript,
        ratio: Ratio,
        projectDir: String,
        quality: Quality,
        takeFile: (VoiceTake) -> String?,
        font: String?,
        fontsDir: String,
        outputName: String,
        title: String,
        bgmFile: String? = null,
    ): RenderJob {
        val (v2, story) = recap.toV2(script)
        return job(v2, story, ratio, projectDir, quality, v1Files(recap, takeFile), font, fontsDir, outputName, title, bgmFile)
    }

    /**
     * Captions in output time: each voiced block's text (`textMy`; captions never show the speak-as text) over its
     * take, cut by [CaptionChunks] into chunks of the Recap caption fit's lines ([captionFit]: 1 or 2) that fit the
     * caption's measured width ([captionLines]) — at the owner's chunk edges when `captions.chunkEdits` has valid ones
     * for the block (one more edge than chunks; otherwise automatic again) — one after the other, each part at least
     * `subtitles.minCueMs` when its take allows. The same cues are burned in and written to `.srt`.
     */
    fun captions(recap: RecapV2, story: RecapStory, takeFile: (BlockTake) -> String?, output: Output, lexicon: Lexicon = Lexicon.EMPTY,
        fit: SmartFitConfig = SmartFitConfig(), subtitles: ToolsConfig.Subtitles = ToolsConfig.Subtitles(), font: String? = null): List<SrtCue> =
        captions(layout(recap, story, takeFile, lexicon, fit), recap, story, output, subtitles, font, lexicon, null).map { it.first }

    private fun captions(layout: List<Placed>, recap: RecapV2, story: RecapStory, output: Output, subtitles: ToolsConfig.Subtitles,
        font: String?, lexicon: Lexicon, takeWords: ((String, String) -> WordTimes?)?): List<Pair<SrtCue, List<KaraokeStep>>> {
        val captionFit = captionFit(recap, output)
        val lines = CaptionChunks.Fit.of(captionLines(recap, output, font))
        return layout.flatMap { p ->
            val voiced = p.voiced ?: return@flatMap emptyList()
            val block = story.blocks[p.row.segment]
            val text = block.textMy.trim()
            if (text.isEmpty()) return@flatMap emptyList()
            val at = p.startMs + p.row.leadMs
            // Take onset: the voice starts at `at` (its lead is cut) and speaks for its spoken length; the owner's chunk
            // edges are in the take file's time, so they move back by the lead. Edges past the spoken length stay invalid
            // and fall back to automatic timing.
            val take = voiced.take
            val edges = recap.captions.chunkEdits[block.id]?.map { (it - take.leadMs).coerceAtLeast(0) }
            val chunks = CaptionChunks.timed(text, take.spokenMs, edges, lines, captionFit.lines, subtitles.minCueMs)
                // SPEED changes the take's output time, not its persisted chunk edges. Match VoiceCue.atempo.
                .map { it.copy(startMs = at + (it.startMs / p.row.voiceSpeed).toLong(), endMs = at + (it.endMs / p.row.voiceSpeed).toLong()) }
            val steps = takeWords?.let { words ->
                val out = { t: Long -> at + (t / p.row.voiceSpeed).toLong() }
                val spans = captionKaraoke(text, lexicon, take, words.takeIf { block.speakMy.isNullOrBlank() }?.invoke(voiced.file, SpokenText.of(block, lexicon)))
                    .map { it.copy(startMs = out(it.startMs), endMs = out(it.endMs)) }
                WordKaraoke.steps(SrtCue(at, out(take.spokenMs), text), chunks, spans)
            }
            chunks.mapIndexed { i, c -> c to steps?.get(i).orEmpty() }
        }
    }

    /**
     * Word karaoke of a block's caption [text] in its take's time with the lead cut: the take's word timing ([times],
     * over the text it says) moved onto the caption; the syllables spread over the take when there is none, or when
     * the block speaks other words than it shows (`speakMy`).
     */
    private fun captionKaraoke(text: String, lexicon: Lexicon, take: BlockTake, times: WordTimes?): List<WordSpan> {
        val spans = times?.let { WordTiming.written(it, lexicon.applyMapped(text).trimmed()) }
            ?.map { it.copy(startMs = it.startMs - take.leadMs, endMs = it.endMs - take.leadMs) }
        return spans?.takeIf { it.isNotEmpty() } ?: WordTiming.interpolate(text, 0, take.spokenMs)
    }

    /**
     * How wide a Recap caption line may be on [output] (Caption Fit, measured): the fit's length of the safe width,
     * less the box padding or outline, and clear of a bottom watermark; at the caption's real size (custom factor
     * included) in [font]'s widths.
     */
    fun captionLines(recap: RecapV2, output: Output, font: String? = null): CaptionLayout.Lines {
        val style = recap.captionStyle
        val fit = captionFit(recap, output)
        val logos = listOfNotNull(recap.visual.watermarkFile?.let { recap.visual.watermarkRect() })
        return CaptionLayout.lines(output.width, output.height, captionSizePx(output, style), font.orEmpty(), fit.length, style.box,
            SubtitleBurn.strokePx(style, output.width, output.height), logos, fit.lines, style.place)
    }

    /** [text]'s caption chunks as the export cuts them (the chunk editor shows these). */
    fun captionChunks(text: String, recap: RecapV2, output: Output, font: String? = null): List<String> =
        CaptionChunks.chunks(text, CaptionChunks.Fit.of(captionLines(recap, output, font)), captionFit(recap, output).lines)

    /**
     * The Recap caption fit saved beside the caption style: lines on screen (1 or 2) and line length; when not chosen,
     * by the frame ([BurnFit.auto]: 16:9 one Short line, 9:16 and 1:1 two Long lines).
     */
    fun captionFit(recap: RecapV2, output: Output): BurnFit = BurnFit.saved(recap.captionLines, recap.captionLength, output.width, output.height)

    /** Preview = 540p; Export = the project's quality (Auto = the movie's short side, at most 1080). */
    fun outputFor(recap: RecapV2, ratio: Ratio, quality: Quality): Output =
        if (quality == Quality.PREVIEW) RenderPresets.preview(ratio)
        else RenderPresets.exportAt(ratio, recap.quality.shortSidePx(recap.movie))

    fun outputFor(recap: Recap, ratio: Ratio, quality: Quality): Output =
        if (quality == Quality.PREVIEW) RenderPresets.preview(ratio)
        else RenderPresets.exportAt(ratio, recap.quality.shortSidePx(recap.movie))

    /** Caption em size: 1/18 of the short side (60 px at 1080), a little smaller than lyrics. */
    fun captionSizePx(output: Output): Int = minOf(output.width, output.height) / 18

    /** [captionSizePx] × the caption style's effective size factor (custom or preset). */
    fun captionSizePx(output: Output, style: CaptionStyle): Int = kotlin.math.round(captionSizePx(output) * style.effectiveSizeFactor).toInt()

    /** [startMs] in the output; [clips] = the movie ranges that play for the block (already fitted to [row]). */
    private data class Placed(val row: FitRow, val startMs: Long, val clips: List<Fitted>, val voiced: Voiced?)

    /** One movie range of the output, [inMs] until [outMs] of output time; [playMs]: a held clip plays only that much. */
    private data class Fitted(val inMs: Long, val outMs: Long, val playMs: Long? = null) {
        val durationMs: Long get() = outMs - inMs
    }

    /**
     * Fit rows with their output start, current take (a take whose file is missing counts as no voice) and the movie
     * ranges that fill [FitRow.clipMs]: every clip of the block in order; a run-on extends the last clip past its end
     * (the movie runs on; past the movie end the last frame holds); SLOW_VIDEO stretches each clip by 1 / slow; FREEZE
     * plays the last clip as it is and holds its last frame for the rest.
     */
    private fun layout(recap: RecapV2, story: RecapStory, takeFile: (BlockTake) -> String?, lexicon: Lexicon, fit: SmartFitConfig): List<Placed> {
        var at = 0L
        return RecapFit.rows(recap, story, lexicon, fit).map { row ->
            val block = story.blocks[row.segment]
            val voiced = RecapRulesV2.currentTake(recap, block, lexicon)?.let { t -> takeFile(t)?.let { Voiced(t, it) } }
            // A take that cannot be found plays as "No voice": the block alone.
            val r = if (voiced == null && row.takeMs != null) row.copy(takeMs = null, clipMs = row.sceneMs, voiceSpeed = 1f, videoSlow = 1f) else row
            Placed(r, at, fitted(block, r), voiced).also { at += r.clipMs }
        }
    }

    /** The block's clips as output ranges summing to [FitRow.clipMs] (see [layout]). */
    private fun fitted(block: RecapBlock, row: FitRow): List<Fitted> {
        val clips = block.clips.map { Fitted(it.inMs, it.outMs) }
        if (clips.isEmpty()) return emptyList()
        if (row.videoSlow in 0.01f..0.999f) {
            // Each clip's output is its length / slow; the rounding rest goes to the last one so the sum is exact.
            val outs = clips.map { (it.durationMs / row.videoSlow).toLong() }.toMutableList()
            outs[outs.lastIndex] += row.clipMs - outs.sum()
            return clips.mapIndexed { i, c -> Fitted(c.inMs, c.inMs + outs[i]) }
        }
        val extra = row.clipMs - block.durationMs
        if (extra <= 0) return clips
        val hold = row.freezeMs > 0
        return clips.dropLast(1) + clips.last().let { it.copy(outMs = it.outMs + extra, playMs = if (hold) it.durationMs else null) }
    }

    /** v1 takes are found by their audio id ([toV2] keeps it). */
    private fun v1Files(recap: Recap, takeFile: (VoiceTake) -> String?): (BlockTake) -> String? =
        { bt -> recap.takes.lastOrNull { it.audio == bt.audio }?.let(takeFile) }
}
