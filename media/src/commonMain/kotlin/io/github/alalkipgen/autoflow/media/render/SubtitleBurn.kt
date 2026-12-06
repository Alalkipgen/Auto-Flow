package io.github.alalkipgen.autoflow.media.render

import io.github.alalkipgen.autoflow.core.model.Ratio
import io.github.alalkipgen.autoflow.core.recap.CaptionSize
import io.github.alalkipgen.autoflow.core.recap.CaptionPlace
import io.github.alalkipgen.autoflow.core.recap.CaptionStyle
import io.github.alalkipgen.autoflow.core.recap.SrtCue
import io.github.alalkipgen.autoflow.core.text.CaptionWidth
import kotlin.math.roundToInt

/** How burned subtitles look (docs/specs/subtitles.md, Export): a thin outline, a see-through box, or a thick outline. */
enum class BurnLook { CLEAN, BOXED, OUTLINE }

/** Text height as a share of the video's short side (the height of a landscape video; Movie Recap's sizes). */
enum class BurnSize(val share: Double) { SMALL(0.045), MEDIUM(0.055), LARGE(0.07) }

/**
 * How wide one burned line may be: [LONG] = the whole safe width ([SafeArea]), [SHORT] = subtitles.shortLineShare of
 * it (about two thirds), both after the box padding or outline, and never over the logo.
 */
enum class BurnLength {
    SHORT, LONG;

    /** This length's share of the safe width; [short] = subtitles.shortLineShare. */
    fun share(short: Double): Double = if (this == LONG) 1.0 else short.coerceIn(0.2, 1.0)
}

/**
 * How much text a burned caption shows at once (owner, 2026-11-21: three long lines covered the picture in a landscape
 * dub): at most [lines] lines of [length]; a longer cue is shown in parts one after another, each part's time its share
 * of the text ([CaptionChunks.split]), never re-timed outside the cue.
 */
data class BurnFit(val lines: Int, val length: BurnLength) {
    companion object {
        /** By the frame: landscape → one Short line (the picture stays clear); portrait or square → two Long lines. */
        fun auto(width: Int, height: Int): BurnFit = if (width > height) BurnFit(1, BurnLength.SHORT) else BurnFit(2, BurnLength.LONG)

        /**
         * A fit saved as [lines] (1 / 2, else unset) and [length] ("SHORT" / "LONG", else unset): each unset part from
         * [auto] for a [width] × [height] frame.
         */
        fun saved(lines: Int, length: String, width: Int, height: Int): BurnFit {
            val auto = auto(width, height)
            return BurnFit(lines.takeIf { it in 1..2 } ?: auto.lines, BurnLength.entries.firstOrNull { it.name == length } ?: auto.length)
        }
    }
}

/**
 * A subtitle burn as one direct ffmpeg command (no render graph, whose Output.fps is an Int and whose
 * sizes are presets): the .ass from [AssWriter] with PlayResX/Y = the source size, then
 * "-i src -vf ass=… -map 0:v:0 -map 0:a:0? -c:v libx264 -c:a copy" (AAC when the sound cannot be copied into mp4),
 * so the picture keeps its exact size and frame rate and the sound is untouched.
 */
object SubtitleBurn {
    /** Sound codecs an mp4 takes as they are. */
    private val MP4_SOUND = setOf("aac", "mp3", "ac3", "eac3", "alac")

    fun copiesSound(codec: String?): Boolean = codec?.lowercase() in MP4_SOUND

    /**
     * One overlay per cue at the cue's own times (never re-timed). A line wider than [share] of the safe width
     * ([BurnLength.share]) is broken like [CaptionChunks] (never inside a Burmese syllable); the .ass has no automatic
     * wrap. [maxLines] > 0 ([BurnFit.lines]): a cue with more lines is shown in parts of at most that many lines, one
     * after another inside the cue's time ([CaptionChunks.split]). [logo] = the watermark's rect (x, y, w, h in 0–1),
     * which the lines keep clear of.
     */
    fun overlays(cues: List<SrtCue>, width: Int, height: Int, font: String, look: BurnLook, size: BurnSize, share: Double,
        maxLines: Int = 0, logo: List<Float>? = null): List<Overlay> {
        val px = px(width, height, size.share)
        val stroke = if (look == BurnLook.OUTLINE) maxOf(3, px / 10) else 0
        val exact = exactPx(width, height, size.share)
        val edgeEm = AssWriter.edgeEm(look == BurnLook.BOXED, if (look == BurnLook.OUTLINE) exact / 10 else 0.0, exact)
        val maxEm = lineEm(width, height, exact, edgeEm, share, maxLines, null, null, logo)
        return parts(cues, maxEm, maxLines).map { c ->
            Overlay(c.text, c.startMs, c.endMs, font, px, box = look == BurnLook.BOXED, strokeWidth = stroke)
        }
    }

    /**
     * Dubbing's burned subtitles in a caption style (Movie Recap's [CaptionStyle]): its colour, the dark box or
     * the outline ([CaptionStyle.strokeWidth] is pixels at 1080, scaled to the video's short side; 0 = the thin
     * automatic outline), at [share] of the video's short side. Cues are broken and split as in the [BurnLook] overlays;
     * [centerY] / [centerX] (0–1 of the frame) = centred there instead of the usual bottom place (on a blur band).
     * The default Dubbing style (white, Medium, boxed) gives the same overlays as [BurnLook.BOXED] at [BurnSize.MEDIUM].
     */
    fun overlays(cues: List<SrtCue>, width: Int, height: Int, font: String, style: CaptionStyle, share: Double,
        maxLines: Int = 0, centerY: Float? = null, centerX: Float? = null, logo: List<Float>? = null, place: CaptionPlace? = null): List<Overlay> {
        val px = px(width, height, share(style))
        val stroke = strokePx(style, width, height)
        val exact = exactPx(width, height, share(style))
        val edgeEm = AssWriter.edgeEm(style.box, if (style.box) 0.0 else style.strokeWidth * minOf(width, height) / 1080.0, exact)
        // [place] (moved by hand): Bottom / Middle / Top over the band's centre, then nudged; the lines fit where they land.
        val at = Overlay("", 0, 0, font, px, centerY = centerY, centerX = centerX).placed(place)
        val maxEm = lineEm(width, height, exact, edgeEm, share, maxLines, at.centerX, at.centerY, logo, at.position, at.nudgeX, at.nudgeY)
        return parts(cues, maxEm, maxLines).map { c ->
            at.copy(text = c.text, startMs = c.startMs, endMs = c.endMs, color = style.effectiveColour, box = style.box, strokeWidth = stroke,
                strokeColour = style.strokeColour)
        }
    }

    /** A caption style's outline in pixels on a [width] × [height] video: pixels at 1080 scaled to its short side; 0 = automatic or boxed. */
    fun strokePx(style: CaptionStyle, width: Int, height: Int): Int = if (style.box || style.strokeWidth <= 0) 0
        else maxOf(1, (style.strokeWidth * minOf(width, height).coerceAtLeast(1) / 1080.0).roundToInt())

    /**
     * A caption style's text height as a share of the video's short side: Small / Medium / Large = [BurnSize]'s (the
     * sizes Dubbing always had); a custom factor (XL = 1.4) × Medium.
     */
    fun share(style: CaptionStyle): Double = if (style.customSizeFactor != null) BurnSize.MEDIUM.share * style.effectiveSizeFactor
        else when (style.size) {
            CaptionSize.S -> BurnSize.SMALL.share
            CaptionSize.M -> BurnSize.MEDIUM.share
            CaptionSize.L -> BurnSize.LARGE.share
        }

    /** Text of [share] of the short side: a 9:16 video's text is as large as the same video turned landscape. */
    fun px(width: Int, height: Int, share: Double) = maxOf(12, exactPx(width, height, share).roundToInt())

    private fun exactPx(width: Int, height: Int, share: Double) = maxOf(12.0, minOf(width, height).coerceAtLeast(1) * share)

    /**
     * How wide a line of [px] text may be, in em: [share] of the safe width ([SafeArea.textWidthPx]) less the box
     * padding or outline ([edgeEm], em) on both sides, narrower where the logo [logo] is beside the caption's [maxLines]
     * lines (centred at [centerX], [centerY]; null = the bottom place). Callers pass the size before rounding, so a
     * 540p preview and a 720p or 1080p export get the same width and break the same lines.
     */
    fun lineEm(width: Int, height: Int, px: Double, edgeEm: Double, share: Double, maxLines: Int, centerX: Float?, centerY: Float?,
        logo: List<Float>?, position: Pos = Pos.BOTTOM, nudgeX: Float = 0f, nudgeY: Float = 0f): Double {
        val lines = maxLines.coerceAtLeast(1)
        val blockH = (px * (lines * SafeArea.LINE_EM_MAX + 2 * edgeEm) / height.coerceAtLeast(1)).toFloat()
        val top = maxOf(AssWriter.MARGIN_PERCENT / 100f, SafeArea.of(width, height).top)
        val cy = (centerY ?: when (position) {
            Pos.CENTER -> 0.5f
            Pos.TOP -> top + blockH / 2f
            Pos.BOTTOM -> AssWriter.bottomShare(width, height) - blockH / 2f
        }) + nudgeY
        val clear = SafeArea.clearWidthPx(width, height, (centerX ?: 0.5f) + nudgeX, cy - blockH / 2f, cy + blockH / 2f, logo)
        // Moved sideways: narrower by twice the move, so the lines still fit the safe width there.
        val room = (clear - 2 * kotlin.math.abs(nudgeX) * width).coerceAtLeast(clear / 2f)
        return room * share / px.coerceAtLeast(1.0) - 2 * edgeEm
    }

    /**
     * The shown cues (split into parts of [maxLines], each inside its cue's time) with every line at most [maxEm]
     * wide; never broken inside a Burmese syllable. Music Video lyrics use it too. A cue of two texts joined by [PAIR]
     * (Subtitles Both: the original, then the Burmese) gives each text half the lines, fitted on its own, and shows them
     * together: when one needs more parts, the other stays on screen with the part it is on ([paired]).
     */
    fun parts(cues: List<SrtCue>, maxEm: Double, maxLines: Int): List<SrtCue> =
        cues.filter { it.text.isNotBlank() && it.endMs > it.startMs }.flatMap { c ->
            if (PAIR in c.text) paired(c, maxEm, maxLines) else fitted(c, maxEm, maxLines).map { (s, e, t) -> SrtCue(s, e, t) }
        }

    /** Two texts of one line shown together (Subtitles Both), on their own lines; see [parts]. */
    private fun paired(cue: SrtCue, maxEm: Double, maxLines: Int): List<SrtCue> {
        val each = if (maxLines > 0) (maxLines / 2).coerceAtLeast(1) else 0
        val texts = cue.text.split(PAIR).filter { it.isNotBlank() }.map { t -> fitted(cue.copy(text = t), maxEm, each).map { it.third } }
        val k = texts.maxOfOrNull { it.size } ?: return emptyList()
        if (k <= 1) return listOf(cue.copy(text = texts.mapNotNull { it.firstOrNull() }.joinToString("\n")))
        val longest = texts.first { it.size == k }
        val edges = CaptionChunks.edges(cue.startMs, cue.endMs, longest.map { t -> t.count { !it.isWhitespace() }.coerceAtLeast(1).toLong() })
        return (0 until k).map { j -> SrtCue(edges[j], edges[j + 1], texts.mapNotNull { it.getOrNull(j * it.size / k) }.joinToString("\n")) }
    }

    /** One text in parts of at most [maxLines] lines (0 = all at once), each line at most [maxEm] wide: (start, end, text). */
    private fun fitted(cue: SrtCue, maxEm: Double, maxLines: Int): List<Triple<Long, Long, String>> {
        val parts = if (maxLines > 0) CaptionChunks.split(listOf(cue), maxEm, maxLines).filter { it.text.isNotBlank() && it.endMs > it.startMs }
            else listOf(cue)
        return parts.map { c ->
            Triple(c.startMs, c.endMs, c.text.trim().split('\n').flatMap { l ->
                if (CaptionWidth.em(l.trim()) > maxEm) CaptionChunks.lines(l, maxEm) else listOf(l.trim())
            }.joinToString("\n"))
        }
    }

    /** Joins a line's original and its Burmese for Subtitles Both: [parts] fits each on its own and shows them together. */
    const val PAIR = '\u2029'

    /** The .ass text; [assScale] = the font's [FontInfo.assScale] (null = 1.0); [maxLines] as in [overlays]. */
    fun ass(cues: List<SrtCue>, width: Int, height: Int, font: String, look: BurnLook, size: BurnSize, share: Double, assScale: Double?,
        maxLines: Int = 0, logo: List<Float>? = null, fallback: FontFallback? = null): String =
        AssWriter.write(overlays(cues, width, height, font, look, size, share, maxLines, logo), Output(Ratio.R16_9, width, height, 0, Quality.EXPORT, ""),
            fallback) { assScale }

    /** The .ass of a caption style, as the styled [overlays]. */
    fun ass(cues: List<SrtCue>, width: Int, height: Int, font: String, style: CaptionStyle, share: Double, assScale: Double?,
        maxLines: Int = 0, centerY: Float? = null, centerX: Float? = null, logo: List<Float>? = null, fallback: FontFallback? = null,
        place: CaptionPlace? = null): String =
        AssWriter.write(overlays(cues, width, height, font, style, share, maxLines, centerY, centerX, logo, place),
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
