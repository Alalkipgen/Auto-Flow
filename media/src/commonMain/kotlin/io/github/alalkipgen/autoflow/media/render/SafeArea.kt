package io.github.alalkipgen.autoflow.media.render

import io.github.alalkipgen.autoflow.core.dubbing.DubMarks
import io.github.alalkipgen.autoflow.core.model.LyricPosition
import io.github.alalkipgen.autoflow.core.recap.WatermarkAnchor

/**
 * The part of the frame that stays clear of the apps' buttons and captions. A tall frame (9:16) keeps
 * 12 % at the top, 20 % at the bottom and 6 % at each side clear; other frames keep the burn's own 8 % bottom margin
 * and 5 % elsewhere. Captions, lyrics and the logo are placed inside it ([CaptionLayout]), so they are never cut or covered.
 */
object SafeArea {
    data class Insets(val top: Float, val bottom: Float, val side: Float)

    val TALL = Insets(top = 0.12f, bottom = 0.20f, side = 0.06f)
    val OTHER = Insets(top = 0.05f, bottom = AssWriter.MARGIN_PERCENT / 100f, side = 0.05f)

    /** Taller than 16:10 portrait, e.g. 9:16. */
    fun tall(output: Output): Boolean = output.height * 10 >= output.width * 16

    fun of(output: Output): Insets = if (tall(output)) TALL else OTHER

    /**
     * The centre height (0–1) of a block of [lines] lines of [sizePx] at [position] inside the safe area — for blocks
     * placed against each other (the karaoke's next line, the cards). [lineEm] = the font's real line height in em
     * (`CaptionWidths.lineEm` / `FontInfo.assScale`: Pyidaungsu 1.72, Noto Sans Myanmar 2.18); [edge] = the box
     * padding or outline on each side ([CaptionLayout.edge]).
     */
    fun blockCenterY(position: LyricPosition, output: Output, lines: Int, sizePx: Int, lineEm: Float, edge: Int): Float {
        if (output.height <= 0) return 0.5f
        val insets = of(output)
        val half = blockHeight(output, lines, sizePx, lineEm, edge) / 2f
        return when (position) {
            LyricPosition.BOTTOM -> 1f - insets.bottom - half
            LyricPosition.MIDDLE -> 0.5f
            LyricPosition.TOP -> insets.top + half
        }
    }

    /** A block of [lines] lines of [sizePx] as a share of the frame's height (the padding or outline included). */
    fun blockHeight(output: Output, lines: Int, sizePx: Int, lineEm: Float, edge: Int): Float =
        if (output.height <= 0) 0f else (lines.coerceAtLeast(1) * sizePx * lineEm + 2 * edge) / output.height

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
}
