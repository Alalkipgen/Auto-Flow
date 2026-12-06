package io.github.alalkipgen.autoflow.media.render

import io.github.alalkipgen.autoflow.core.dubbing.DubMarks
import io.github.alalkipgen.autoflow.core.model.LyricPosition
import io.github.alalkipgen.autoflow.core.recap.WatermarkAnchor

/**
 * The part of the frame that stays clear of the apps' buttons and captions. A tall frame (9:16) keeps
 * 12 % at the top, 20 % at the bottom and 6 % at each side clear; other frames keep the burn's own 8 % bottom margin
 * and 5 % elsewhere. Lyrics (and later the logo) are placed inside it, so they are never cut or covered.
 */
object SafeArea {
    data class Insets(val top: Float, val bottom: Float, val side: Float)

    val TALL = Insets(top = 0.12f, bottom = 0.20f, side = 0.06f)
    val OTHER = Insets(top = 0.05f, bottom = AssWriter.MARGIN_PERCENT / 100f, side = 0.05f)

    /** Taller than 16:10 portrait, e.g. 9:16. */
    fun tall(output: Output): Boolean = tall(output.width, output.height)

    fun tall(width: Int, height: Int): Boolean = height * 10 >= width * 16

    fun of(output: Output): Insets = of(output.width, output.height)

    fun of(width: Int, height: Int): Insets = if (tall(width, height)) TALL else OTHER

    /** The width lyrics and captions may use: the frame minus both side insets. */
    fun width(output: Output): Int = textWidthPx(output.width, output.height).toInt()

    fun textWidthPx(width: Int, height: Int): Float = width * (1f - 2 * of(width, height).side)

    /**
     * The width a caption centred at [centerX] (0–1) may use when its lines span [top]..[bottom] (0–1 of the height):
     * [textWidthPx], narrower where the [logo] rect (x, y, w, h in 0–1) is beside those lines — the caption then ends
     * a little before the logo on the side it is on. A logo under the caption's centre, or none, changes nothing.
     */
    fun clearWidthPx(width: Int, height: Int, centerX: Float, top: Float, bottom: Float, logo: List<Float>?): Float {
        val safe = textWidthPx(width, height)
        if (logo == null || logo.size < 4 || logo[2] <= 0f || logo[3] <= 0f) return safe
        if (logo[1] >= bottom || logo[1] + logo[3] <= top) return safe
        val cx = centerX * width
        val left = logo[0] * width
        val right = (logo[0] + logo[2]) * width
        val gap = width * LOGO_GAP
        val half = when {
            right <= cx -> cx - right - gap
            left >= cx -> left - cx - gap
            else -> return safe
        }
        return minOf(safe, 2 * half).coerceAtLeast(safe * MIN_CLEAR)
    }

    /**
     * The centre height (0–1) for a block of [lines] lyric lines of [sizePx] at [position], inside the safe area; null =
     * the renderer's own bottom placement (only at BOTTOM in a frame that is not tall).
     */
    fun lyricCenterY(position: LyricPosition, output: Output, lines: Int, sizePx: Int, box: Boolean, lineEm: Float = LINE_EM_MAX): Float? {
        if (output.height <= 0) return null
        if (position == LyricPosition.BOTTOM && !tall(output)) return null
        return centerY(position, output, blockHeight(output, lines, sizePx, box, lineEm))
    }

    /**
     * Like [lyricCenterY] but always a height — the bottom of a frame that is not tall uses the
     * burn's own bottom margin — for blocks placed against each other (the karaoke's next line, the cards).
     */
    fun blockCenterY(position: LyricPosition, output: Output, lines: Int, sizePx: Int, box: Boolean, lineEm: Float = LINE_EM_MAX): Float =
        centerY(position, output, blockHeight(output, lines, sizePx, box, lineEm))

    /** The centre of a block [height] tall (share of the frame) at [position], against the safe area's edge. */
    fun centerY(position: LyricPosition, output: Output, height: Float): Float = when (position) {
        LyricPosition.BOTTOM -> 1f - of(output).bottom - height / 2f
        LyricPosition.MIDDLE -> 0.5f
        LyricPosition.TOP -> of(output).top + height / 2f
    }

    /**
     * A block of [lines] lines of [sizePx] as a share of the frame's height: libass puts lines [lineEm] em apart (the
     * font's [FontInfo.assScale]), plus the box padding or the automatic outline above and below.
     */
    fun blockHeight(output: Output, lines: Int, sizePx: Int, box: Boolean, lineEm: Float = LINE_EM_MAX): Float =
        if (output.height <= 0) 0f
        else (lines.coerceAtLeast(1) * sizePx * lineEm + 2 * AssWriter.edgePx(sizePx, box, 0)) / output.height

    /**
     * The watermark's rect (x, y, w, h in 0–1) at [anchor], [widthPercent] of the frame's width, inside
     * the safe area. The image keeps its own aspect: [aspect] = its height / width (1 = square until it is known); the
     * export draws it from the rect's top-left corner, the preview the same.
     */
    fun markRect(anchor: WatermarkAnchor, widthPercent: Int, output: Output, aspect: Float = 1f): List<Float> {
        val insets = of(output)
        val w = DubMarks.width(widthPercent) / 100f
        val h = if (output.height > 0) w * output.width * aspect.coerceAtLeast(0f) / output.height else 0f
        val x = when (anchor) {
            WatermarkAnchor.TOP_LEFT, WatermarkAnchor.BOTTOM_LEFT -> insets.side
            WatermarkAnchor.TOP_RIGHT, WatermarkAnchor.BOTTOM_RIGHT -> 1f - insets.side - w
            WatermarkAnchor.CENTER -> (1f - w) / 2f
        }
        val y = when (anchor) {
            WatermarkAnchor.TOP_LEFT, WatermarkAnchor.TOP_RIGHT -> insets.top
            WatermarkAnchor.BOTTOM_LEFT, WatermarkAnchor.BOTTOM_RIGHT -> 1f - insets.bottom - h
            WatermarkAnchor.CENTER -> (1f - h) / 2f
        }
        return listOf(x.coerceIn(0f, 1f), y.coerceIn(0f, 1f), w, h)
    }

    /**
     * libass puts a font's lines its [FontInfo.assScale] em apart (Pyidaungsu 1.72, Noto Sans Myanmar 2.18); this is
     * the most a Burmese font takes, used when the font is not known.
     */
    const val LINE_EM_MAX = 2.2f

    /** The line spacing of the font [family]: the built-in fonts' own, any other font [LINE_EM_MAX]. */
    fun lineEm(family: String?): Float = when {
        family == null -> LINE_EM_MAX
        family.startsWith("Pyidaungsu", ignoreCase = true) -> 1.724f
        family.startsWith("Noto Sans Myanmar", ignoreCase = true) -> 2.184f
        else -> LINE_EM_MAX
    }

    /** False for a Burmese-only font (Noto Sans Myanmar has no Latin letters or digits; libass draws them from a fallback font). */
    fun hasLatin(family: String?): Boolean = family == null || !family.startsWith("Noto Sans Myanmar", ignoreCase = true)

    /** Space between a caption and the logo beside it, and the least width a logo leaves (shares of the frame). */
    private const val LOGO_GAP = 0.01f
    private const val MIN_CLEAR = 0.4f
}
