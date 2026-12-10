package io.github.alalkipgen.autoflow.media.render

import io.github.alalkipgen.autoflow.core.model.Ratio
import io.github.alalkipgen.autoflow.core.recap.CaptionSize
import io.github.alalkipgen.autoflow.core.recap.CaptionStyle
import io.github.alalkipgen.autoflow.core.recap.SrtCue
import io.github.alalkipgen.autoflow.core.text.WordSpan
import kotlin.math.roundToInt

/** How burned subtitles look (docs/specs/subtitles.md, Export): a thin outline, a see-through box, or a thick outline. */
enum class BurnLook { CLEAN, BOXED, OUTLINE }

/** Text height as a share of the video height (a tall 9:16 frame: of its short side, Medium = 1/18 as Recap's captions). */
enum class BurnSize(val share: Double) { SMALL(0.045), MEDIUM(0.055), LARGE(0.07) }

/**
 * How long one burned line may be (Caption Fit, [CaptionLayout.lines]): [LONG] = the frame's whole safe width,
 * [SHORT] = [CaptionLayout.SHORT_SHARE] of it; measured in pixels with the font's own widths.
 */
enum class BurnLength { SHORT, LONG }

/**
 * How much text a burned caption shows at once (owner, 2026-11-21: three long lines covered the picture in a landscape
 * dub): at most [lines] lines of [length]; a longer cue is shown in parts one after another, each part's time its share
 * of the text ([CaptionChunks.split]), never re-timed outside the cue.
 */
data class BurnFit(val lines: Int, val length: BurnLength) {
    companion object {
        /** By the frame: landscape → one Short line (the picture stays clear); portrait or square → two Long lines. */
        fun auto(width: Int, height: Int): BurnFit = if (width > height) BurnFit(1, BurnLength.SHORT) else BurnFit(2, BurnLength.LONG)

        /** A saved fit: [lines] 1 / 2 and [length] "SHORT" / "LONG"; anything else (0, "") = [auto] for the frame. */
        fun saved(lines: Int, length: String?, width: Int, height: Int): BurnFit {
            val auto = auto(width, height)
            return BurnFit(if (lines in 1..2) lines else auto.lines, BurnLength.entries.firstOrNull { it.name == length } ?: auto.length)
        }
    }
}

/**
 * A subtitle burn as one direct ffmpeg command (no render graph, whose `Output.fps` is an Int and whose
 * sizes are presets): the `.ass` from [AssWriter] with `PlayResX/Y` = the source size, then
 * `-i src -vf ass=… -map 0:v:0 -map 0:a:0? -c:v libx264 -c:a copy` (AAC when the sound cannot be copied into mp4),
 * so the picture keeps its exact size and frame rate and the sound is untouched.
 */
object SubtitleBurn {
    /** Sound codecs an mp4 takes as they are. */
    private val MP4_SOUND = setOf("aac", "mp3", "ac3", "eac3", "alac")

    fun copiesSound(codec: String?): Boolean = codec?.lowercase() in MP4_SOUND

    /**
     * One overlay per cue at the cue's own times (never re-timed). A line wider than the [length] allows
     * ([CaptionLayout.lines], measured) is broken like [CaptionChunks] (never inside a Burmese syllable); the `.ass`
     * has no automatic wrap. [maxLines] > 0 ([BurnFit.lines]): a cue with more lines is shown in parts of at most that
     * many lines, one after another inside the cue's time, each at least [minCueMs] when the cue allows.
     */
    fun overlays(cues: List<SrtCue>, width: Int, height: Int, font: String, look: BurnLook, size: BurnSize, length: BurnLength,
        maxLines: Int = 0, minCueMs: Long = 0): List<Overlay> {
        val px = px(width, height, size.share)
        val stroke = if (look == BurnLook.OUTLINE) maxOf(3, px / 10) else 0
        val box = look == BurnLook.BOXED
        val lines = CaptionLayout.lines(width, height, px, font, length, box, stroke, lines = maxLines.coerceAtLeast(1))
        return parts(cues, lines, maxLines, minCueMs).map { c ->
            Overlay(c.text, c.startMs, c.endMs, font, px, box = box, strokeWidth = stroke)
        }
    }

    /**
     * Dubbing's (and Subtitles') burned subtitles in a caption style (Movie Recap's [CaptionStyle]): its colour, the dark
     * box or the outline ([CaptionStyle.strokeWidth] is pixels at 1080, scaled to the video's short side; 0 = the thin
     * automatic outline), its size ([share]) and its Caption Place. Cues are broken and split as in the [BurnLook]
     * overlays; [centerY] (0–1 of the frame) = centred there instead of the usual bottom place (on a blur band) while
     * the place is Bottom. [logos] (x, y, w, h in 0–1) narrow bottom captions so they never run under a logo.
     * [words] (Word karaoke): a cue's syllable times over its text, output time; null = not lit by syllable.
     */
    fun overlays(cues: List<SrtCue>, width: Int, height: Int, font: String, style: CaptionStyle, length: BurnLength,
        maxLines: Int = 0, centerY: Float? = null, minCueMs: Long = 0, logos: List<List<Float>> = emptyList(),
        words: ((SrtCue) -> List<WordSpan>?)? = null): List<Overlay> {
        val px = px(width, height, share(style))
        val stroke = strokePx(style, width, height)
        val place = style.place
        val lines = CaptionLayout.lines(width, height, px, font, length, style.box, stroke, logos, maxLines.coerceAtLeast(1), place)
        val onBand = centerY?.takeIf { (place?.anchor ?: io.github.alalkipgen.autoflow.core.model.LyricPosition.BOTTOM) ==
            io.github.alalkipgen.autoflow.core.model.LyricPosition.BOTTOM }
        return karaoke(cues, lines, maxLines, minCueMs, words).map { (c, steps) ->
            Overlay(c.text, c.startMs, c.endMs, font, px, color = style.effectiveColour, position = CaptionLayout.pos(place), centerY = onBand,
                box = style.box, strokeWidth = stroke, strokeColour = style.strokeColour,
                nudgeX = (place?.dx ?: 0) / 100f, nudgeY = (place?.dy ?: 0) / 100f, karaoke = steps)
        }
    }

    /** [parts], each with its Word karaoke steps ([WordKaraoke.steps]) when [words] times its cue; else none. */
    fun karaoke(cues: List<SrtCue>, lines: CaptionLayout.Lines, maxLines: Int, minCueMs: Long, words: ((SrtCue) -> List<WordSpan>?)?): List<Pair<SrtCue, List<KaraokeStep>>> =
        if (words == null) parts(cues, lines, maxLines, minCueMs).map { it to emptyList() }
        else cues.flatMap { cue ->
            val parts = parts(listOf(cue), lines, maxLines, minCueMs)
            val steps = words(cue)?.let { WordKaraoke.steps(cue, parts, it) }
            parts.mapIndexed { i, p -> p to steps?.get(i).orEmpty() }
        }

    /** A caption style's outline in output pixels: 0 with the box or the automatic outline, else its 1080p width scaled to the short side. */
    fun strokePx(style: CaptionStyle, width: Int, height: Int): Int = if (style.box || style.strokeWidth <= 0) 0
        else maxOf(1, (style.strokeWidth * minOf(width, height).coerceAtLeast(1) / 1080.0).roundToInt())

    /**
     * A caption style's text height as a share of the video height: Small / Medium / Large = [BurnSize]'s (the
     * sizes Dubbing always had); a custom factor (XL = 1.4) × Medium.
     */
    fun share(style: CaptionStyle): Double = if (style.customSizeFactor != null) BurnSize.MEDIUM.share * style.effectiveSizeFactor
        else when (style.size) {
            CaptionSize.S -> BurnSize.SMALL.share
            CaptionSize.M -> BurnSize.MEDIUM.share
            CaptionSize.L -> BurnSize.LARGE.share
        }

    /**
     * The em in pixels for [share]: of the height, but in a tall frame (9:16) of the short side so Medium is 1/18 of it
     * (60 px at 1080 × 1920, as Movie Recap's captions; it was 106 px of the height and showed few words a line).
     */
    fun px(width: Int, height: Int, share: Double): Int =
        if (width > 0 && height * 10 >= width * 16) maxOf(12, (minOf(width, height) / 18.0 * share / BurnSize.MEDIUM.share).roundToInt())
        else maxOf(12, (height * share).roundToInt())

    /**
     * The shown cues (split into parts of [maxLines], each inside its cue's time) with every line fitting [lines]
     * (measured); never broken inside a Burmese syllable. Music Video lyrics use it too.
     */
    fun parts(cues: List<SrtCue>, lines: CaptionLayout.Lines, maxLines: Int, minCueMs: Long = 0): List<SrtCue> {
        val fit = CaptionChunks.Fit.of(lines)
        val shown = cues.filter { it.text.isNotBlank() && it.endMs > it.startMs }
        val parts = if (maxLines > 0) CaptionChunks.split(shown, fit, maxLines, minCueMs).filter { it.text.isNotBlank() && it.endMs > it.startMs } else shown
        return parts.map { c ->
            c.copy(text = c.text.trim().split('\n').flatMap { l -> if (!fit.fits(l.trim())) CaptionChunks.lines(l, fit) else listOf(l.trim()) }
                .joinToString("\n"))
        }
    }

    /**
     * The `.ass` text; [assScale] = the font's [FontInfo.assScale] (null = 1.0); [maxLines] as in [overlays];
     * [fallback] = the fonts of the burn's fonts folder, for the characters the caption font has not ([AssWriter.write]).
     */
    fun ass(cues: List<SrtCue>, width: Int, height: Int, font: String, look: BurnLook, size: BurnSize, length: BurnLength, assScale: Double?,
        maxLines: Int = 0, minCueMs: Long = 0, fallback: FontFallback? = null): String =
        AssWriter.write(overlays(cues, width, height, font, look, size, length, maxLines, minCueMs), Output(Ratio.R16_9, width, height, 0, Quality.EXPORT, ""),
            fallback) { assScale }

    /** The `.ass` of a caption style, as the styled [overlays]. */
    fun ass(cues: List<SrtCue>, width: Int, height: Int, font: String, style: CaptionStyle, length: BurnLength, assScale: Double?,
        maxLines: Int = 0, centerY: Float? = null, minCueMs: Long = 0, logos: List<List<Float>> = emptyList(), fallback: FontFallback? = null,
        words: ((SrtCue) -> List<WordSpan>?)? = null): String =
        AssWriter.write(overlays(cues, width, height, font, style, length, maxLines, centerY, minCueMs, logos, words),
            Output(Ratio.R16_9, width, height, 0, Quality.EXPORT, ""), fallback) { assScale }

    internal fun filter(ass: String, fontsDir: String) = "ass=filename=${RenderCompiler.filterPath(ass)}:fontsdir=${RenderCompiler.filterPath(fontsDir)}"

    /** The burn; paths are relative to the project folder (the task's work dir) or absolute. Output = [MediaTaskJob.PART]. */
    fun args(source: String, ass: String, fontsDir: String, audioCodec: String?, x264Preset: String, crf: Int): List<String> =
        listOf("-y", "-nostdin", "-i", source, "-vf", filter(ass, fontsDir), "-map", "0:v:0", "-map", "0:a:0?",
            "-c:v", "libx264", "-preset", x264Preset, "-crf", crf.toString(), "-pix_fmt", "yuv420p") +
            (if (audioCodec == null || copiesSound(audioCodec)) listOf("-c:a", "copy") else listOf("-c:a", "aac", "-b:a", "192k")) +
            listOf("-movflags", "+faststart", "-f", "mp4", MediaTaskJob.PART)

    /** "Check one frame": the frame at [atMs] with the subtitles, from the source (`-copyts` keeps the cue times). */
    fun frameArgs(source: String, ass: String, fontsDir: String, atMs: Long, image: String): List<String> =
        listOf("-y", "-nostdin", "-ss", RenderCompiler.sec(atMs), "-copyts", "-i", source, "-vf", filter(ass, fontsDir),
            "-frames:v", "1", "-update", "1", image)
}
