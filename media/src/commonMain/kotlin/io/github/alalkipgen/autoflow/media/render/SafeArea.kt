package io.github.alalkipgen.autoflow.media.render

import io.github.alalkipgen.autoflow.core.model.LyricPosition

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

    /** A line's height as a share of the font size (libass draws about 1.2–1.3). */
    const val LINE_HEIGHT = 1.3f
}
