package io.github.alalkipgen.autoflow.media.render

import io.github.alalkipgen.autoflow.core.dubbing.DubMarks
import io.github.alalkipgen.autoflow.core.model.LyricPosition
import io.github.alalkipgen.autoflow.core.recap.WatermarkAnchor

/**
 * P10-9 (D-120): the part of the frame that stays clear of the apps' buttons and captions. A tall frame (9:16) keeps
 * 12 % at the top, 20 % at the bottom and 6 % at each side clear; other frames keep the burn's own 8 % bottom margin
 * and 5 % elsewhere. Lyrics (and later the logo) are placed inside it, so they are never cut or covered.
 */
object SafeArea {
    data class Insets(val top: Float, val bottom: Float, val side: Float)

    val TALL = Insets(top = 0.12f, bottom = 0.20f, side = 0.06f)
    val OTHER = Insets(top = 0.05f, bottom = AssWriter.MARGIN_PERCENT / 100f, side = 0.05f)

    /** Taller than 16:10 portrait, e.g. 9:16. */
    fun tall(output: Output): Boolean = output.height * 10 >= output.width * 16

    fun of(output: Output): Insets = if (tall(output)) TALL else OTHER

    /** The width lyrics may use: the frame minus both side insets. */
    fun width(output: Output): Int = (output.width * (1f - 2 * of(output).side)).toInt()

    /**
     * The centre height (0–1) for a block of [lines] lyric lines of [sizePx] at [position], inside the safe area; null =
     * the renderer's own bottom placement (only at BOTTOM in a frame that is not tall — older renders stay the same).
     */
    fun lyricCenterY(position: LyricPosition, output: Output, lines: Int, sizePx: Int, box: Boolean): Float? {
        if (output.height <= 0) return null
        val insets = of(output)
        val half = (lines.coerceAtLeast(1) * sizePx * LINE_HEIGHT + if (box) sizePx / 3f else 0f) / 2f / output.height
        return when (position) {
            LyricPosition.BOTTOM -> if (tall(output)) 1f - insets.bottom - half else null
            LyricPosition.MIDDLE -> 0.5f
            LyricPosition.TOP -> insets.top + half
        }
    }

    /**
     * P10-11b (D-124): like [lyricCenterY] but always a height — the bottom of a frame that is not tall uses the
     * burn's own bottom margin — for blocks placed against each other (the karaoke's next line, the cards).
     */
    fun blockCenterY(position: LyricPosition, output: Output, lines: Int, sizePx: Int, box: Boolean): Float =
        lyricCenterY(position, output, lines, sizePx, box)
            ?: (1f - of(output).bottom - blockHeight(output, lines, sizePx, box) / 2f)

    /** A block of [lines] lines of [sizePx] as a share of the frame's height (with the box's padding). */
    fun blockHeight(output: Output, lines: Int, sizePx: Int, box: Boolean): Float =
        if (output.height <= 0) 0f else (lines.coerceAtLeast(1) * sizePx * LINE_HEIGHT + if (box) sizePx / 3f else 0f) / output.height

    /**
     * P10-10 (D-121): the watermark's rect (x, y, w, h in 0–1) at [anchor], [widthPercent] of the frame's width, inside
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

    /** A line's height as a share of the font size (libass draws about 1.2–1.3). */
    const val LINE_HEIGHT = 1.3f
}
