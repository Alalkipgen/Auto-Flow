package io.github.alalkipgen.autoflow.media.render

import io.github.alalkipgen.autoflow.core.model.LyricPosition
import io.github.alalkipgen.autoflow.core.recap.CaptionPlace
import io.github.alalkipgen.autoflow.core.text.CaptionWidths
import kotlin.math.roundToInt

/**
 * Caption Fit and Caption Place in pixels, one set of numbers for the `.ass`, the preview and the line breaks.
 *
 * Fit: a Long line may use the frame's whole safe width ([SafeArea]), a Short line [SHORT_SHARE] of it; both lose the
 * box padding or outline on each side, and a bottom logo beside the captions narrows them so they never run under it.
 * Widths are measured with the font's own advances ([CaptionWidths]), so a line that fits here fits in libass.
 *
 * Place: a caption is a block — its lines ([CaptionWidths.lineEm] × the em apart, as libass draws them) plus the
 * padding or outline — anchored at the bottom, middle or top of the safe area (or centred on a blur band), moved by
 * the owner's nudges, then kept whole inside the frame. Every part of a long caption is placed on its own, so a
 * one-line part sits on the same bottom edge as a two-line one.
 */
object CaptionLayout {
    /** A Short line's share of the safe width (Long = all of it). */
    const val SHORT_SHARE = 0.65

    /** A logo beside the captions keeps this much of the frame's width clear between them. */
    const val LOGO_GAP = 0.01

    /**
     * Ink a glyph may draw past its advance, as a share of the em, on each side of a line (a medial ra hangs left of
     * its consonant; marks and outlines run a little past the last letter). The fit keeps this room inside the width.
     */
    const val OVERHANG = 0.08

    /** Captions are never narrowed below this share of the safe width, whatever the logo. */
    const val MIN_SHARE = 0.4

    /** Padding of the dark box on each side: a sixth of the em (at least 4 px). */
    fun boxPad(sizePx: Int): Int = maxOf(4, sizePx / 6)

    /**
     * The automatic thin outline: a 24th of the em (at least 1 px) — frame-relative, so the 540p preview is the 1080p
     * export scaled (a fixed 2 px floor made it twice as thick there, as thick as a chosen 3 px outline).
     */
    fun autoOutline(sizePx: Int): Int = maxOf(1, sizePx / 24)

    /** What the box or outline adds on each side of the text. */
    fun edge(sizePx: Int, box: Boolean, strokeWidth: Int): Int = when {
        box -> boxPad(sizePx)
        strokeWidth > 0 -> strokeWidth
        else -> autoOutline(sizePx)
    }

    fun insets(width: Int, height: Int): SafeArea.Insets = if (height * 10 >= width * 16) SafeArea.TALL else SafeArea.OTHER

    /** How long a caption line may be, in pixels, and how wide a line of text is. */
    class Lines(val maxPx: Double, val sizePx: Int, val widths: CaptionWidths) {
        fun px(line: String): Double = widths.em(line) * sizePx
        fun fits(line: String): Boolean = px(line) <= maxPx + 0.5
    }

    /**
     * The line measure for captions of [sizePx] in [font] on a [width] × [height] frame at [length]. [logos] (x, y, w, h
     * in 0–1) narrow a bottom caption block of up to [lines] lines that would reach them; [place] is where it sits.
     */
    fun lines(width: Int, height: Int, sizePx: Int, font: String, length: BurnLength, box: Boolean = false, strokeWidth: Int = 0,
        logos: List<List<Float>> = emptyList(), lines: Int = 2, place: CaptionPlace? = null): Lines {
        val widths = CaptionWidths.of(font)
        val insets = insets(width, height)
        val safe = width * (1.0 - 2 * insets.side)
        val edge = edge(sizePx, box, strokeWidth)
        var max = safe * (if (length == BurnLength.SHORT) SHORT_SHARE else 1.0) - 2 * edge - 2 * OVERHANG * sizePx
        if ((place?.anchor ?: LyricPosition.BOTTOM) == LyricPosition.BOTTOM && height > 0) {
            val bottom = 1.0 - insets.bottom + (place?.dy ?: 0) / 100.0
            val top = bottom - (lines.coerceAtLeast(1) * widths.lineEm * sizePx + 2 * edge) / height
            val centre = 0.5 + (place?.dx ?: 0) / 100.0
            logos.filter { it.size >= 4 && it[1] < bottom && it[1] + it[3] > top }.forEach { r ->
                // Room on the logo's side of the caption's centre, minus a small gap.
                val half = when {
                    r[0] >= centre -> r[0] - centre
                    r[0] + r[2] <= centre -> centre - (r[0] + r[2])
                    else -> return@forEach // a logo across the middle cannot be avoided by narrowing
                } - LOGO_GAP
                max = minOf(max, 2 * half * width - 2 * edge)
            }
        }
        return Lines(maxOf(max, safe * MIN_SHARE - 2 * edge, sizePx.toDouble()), sizePx, widths)
    }

    /** A placed caption: its block in output pixels (box or outline included) and the text's centre. */
    data class Block(val left: Int, val top: Int, val width: Int, val height: Int, val edge: Int, val lineHeightPx: Double) {
        val centerX: Int get() = left + width / 2
        val centerY: Int get() = top + height / 2
    }

    /**
     * Where [o] is drawn on a [width] × [height] frame. [lineEm] = the font's line height in em (`FontInfo.assScale`
     * when the font file is known; else the built-in measure's).
     */
    fun block(o: Overlay, width: Int, height: Int, lineEm: Double? = null): Block {
        val widths = CaptionWidths.of(o.font)
        val lines = o.text.split('\n')
        val textW = lines.maxOf { widths.em(it.trim()) } * o.sizePx
        val lineH = (lineEm ?: widths.lineEm.toDouble()) * o.sizePx
        val edge = edge(o.sizePx, o.box, o.strokeWidth)
        val bw = (textW + 2 * edge).roundToInt()
        val bh = (lines.size * lineH + 2 * edge).roundToInt()
        val insets = insets(width, height)
        val cx = (o.centerX?.toDouble() ?: 0.5) * width + o.nudgeX * width
        val cy = (o.centerY?.let { it * height.toDouble() } ?: when (o.position) {
            Pos.TOP -> height * insets.top + bh / 2.0
            Pos.CENTER -> height / 2.0
            Pos.BOTTOM -> height * (1.0 - insets.bottom) - bh / 2.0
        }) + o.nudgeY * height
        val left = clamp((cx - bw / 2.0).roundToInt(), width - bw)
        val top = clamp((cy - bh / 2.0).roundToInt(), height - bh)
        return Block(left, top, bw, bh, edge, lineH)
    }

    /** [v] inside 0 … [max]; a block larger than the frame is centred on it. */
    private fun clamp(v: Int, max: Int): Int = if (max < 0) max / 2 else v.coerceIn(0, max)

    /** A Caption Place as an overlay's position and nudges (fractions of the frame). */
    fun pos(place: CaptionPlace?): Pos = when (place?.anchor ?: LyricPosition.BOTTOM) {
        LyricPosition.BOTTOM -> Pos.BOTTOM
        LyricPosition.MIDDLE -> Pos.CENTER
        LyricPosition.TOP -> Pos.TOP
    }
}
