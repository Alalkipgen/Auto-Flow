package io.github.alalkipgen.autoflow.media.render

/**
 * Overlays → the .ass file that the compiler's ass= filter draws (docs/ARCHITECTURE.md, Rendering):
 * PlayResX/Y = output size, one Style per font / size / colour, one Dialogue per overlay with \an + \pos
 * from [place] and \fad for [Anim.FADE]. No auto-wrap (WrapStyle: 2): line breaks come only from \n in the text.
 */
object AssWriter {
    const val FADE_MS = 300

    /**
     * [assScale] maps a font family to its [FontInfo.assScale]; unknown families use 1.0. [fallback] = the fonts in
     * the fonts folder: each letter the caption's font has not is drawn in one that has it, at that font's own size.
     */
    fun write(overlays: List<Overlay>, output: Output, fallback: FontFallback? = null, assScale: (String) -> Double?): String {
        val styles = overlays.map { key(it, assScale) }.distinct()
        val w = output.width
        val h = output.height
        return buildString {
            append("[Script Info]\n")
            append("; Written by Auto Flow from the render graph; edits are overwritten on the next render.\n")
            append("ScriptType: v4.00+\n")
            append("PlayResX: $w\nPlayResY: $h\n")
            append("WrapStyle: 2\nScaledBorderAndShadow: yes\n\n")
            append("[V4+ Styles]\n")
            append("Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, BackColour, Bold, Italic, ")
            append("Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding\n")
            styles.forEachIndexed { i, s ->
                if (s.box) {
                    // BorderStyle 3 = opaque box; libass fills it with OutlineColour, Outline = the padding.
                    append("Style: s${i + 1},${s.font.replace(',', ' ')},${s.size},${s.color},${s.color},$BOX_COLOUR,$BOX_COLOUR,0,0,0,0,100,100,0,0,3,${s.edge},0,2,0,0,0,1\n")
                } else {
                    val outlineColour = if (s.strokeWidth > 0) s.strokeColour else "&H00000000"
                    append("Style: s${i + 1},${s.font.replace(',', ' ')},${s.size},${s.color},${s.color},$outlineColour,&H80000000,0,0,0,0,100,100,0,0,1,${s.edge},0,2,0,0,0,1\n")
                }
            }
            append("\n[Events]\n")
            append("Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text\n")
            overlays.sortedBy { it.startMs }.forEach { o ->
                val style = styles.indexOf(key(o, assScale)) + 1
                val lineEm = (assScale(o.font) ?: 1.0).toFloat()
                val p = place(o, w, h, blockWidthPx(o), blockHeightPx(o, lineEm))
                val fade = if (o.anim == Anim.FADE) {
                    val ms = minOf(FADE_MS.toLong(), (o.endMs - o.startMs) / 2)
                    "\\fad($ms,$ms)"
                } else {
                    ""
                }
                val text = when {
                    fallback != null -> withFallback(o, fontSize(o, assScale), fallback)
                    SafeArea.hasLatin(o.font) -> escape(o.text)
                    else -> fallbackSized(o.text, o.sizePx, fontSize(o, assScale))
                }
                append("Dialogue: 0,${time(o.startMs)},${time(o.endMs)},s$style,,0,0,0,,{\\an${p.an}\\pos(${p.x.toInt()},${p.y.toInt()})$fade}$text\n")
            }
        }
    }

    /**
     * Where an overlay is drawn: ASS alignment [an] (2 = bottom centre, 5 = centre, 8 = top centre) at ([x], [y]) in
     * output pixels. The preview places its text with the same numbers.
     */
    data class Placement(val an: Int, val x: Float, val y: Float)

    /**
     * [o]'s place in a [w] × [h] frame for a block [blockW] × [blockH] pixels (text, box padding or outline): at its
     * centre when it has one (a centre x alone keeps the usual height), else at [Overlay.position] — the bottom above
     * the safe area's bottom inset ([bottomShare]). The whole block stays inside the frame, not just its centre.
     */
    fun place(o: Overlay, w: Int, h: Int, blockW: Float, blockH: Float): Placement {
        val halfW = minOf(blockW, w.toFloat()) / 2f
        val bh = minOf(blockH, h.toFloat())
        // A nudge ([Overlay.nudgeX] / [Overlay.nudgeY]) moves the anchor; the whole block still stays inside the frame.
        val x = (((o.centerX?.coerceIn(0f, 1f) ?: 0.5f) + o.nudgeX) * w).coerceIn(halfW, w - halfW)
        val centreY = o.centerY ?: if (o.position == Pos.CENTER) 0.5f else null
        if (centreY != null) {
            return Placement(5, x, ((centreY.coerceIn(0f, 1f) + o.nudgeY) * h).coerceIn(bh / 2f, h - bh / 2f))
        }
        return when (o.position) {
            Pos.TOP -> Placement(8, x, ((maxOf(MARGIN_PERCENT / 100f, SafeArea.of(w, h).top) + o.nudgeY) * h).coerceIn(0f, h - bh))
            else -> Placement(2, x, ((bottomShare(w, h) + o.nudgeY) * h).coerceIn(bh, h.toFloat()))
        }
    }

    /** The bottom place's baseline height as a share of the frame: above the safe area's bottom inset ([SafeArea]). */
    fun bottomShare(w: Int, h: Int): Float = 1f - SafeArea.of(w, h).bottom

    /** The widest line of [o] with its box padding or outline on both sides, in output pixels. */
    fun blockWidthPx(o: Overlay): Float =
        (io.github.alalkipgen.autoflow.core.text.CaptionWidth.widestLineEm(o.text) * o.sizePx + 2 * edgePx(o)).toFloat()

    /** [o]'s lines, [lineEm] em apart (libass: the font's [FontInfo.assScale]), with its padding or outline, in pixels. */
    fun blockHeightPx(o: Overlay, lineEm: Float): Float = o.text.split('\n').size * o.sizePx * lineEm + 2 * edgePx(o)

    /**
     * The box padding (box) or outline width around [sizePx] text, in output pixels — the export's and the preview's:
     * padding [BOX_PAD_EM] em (at least 4), the automatic outline [OUTLINE_EM] em (at least 2), else [strokeWidth].
     */
    fun edgePx(sizePx: Int, box: Boolean, strokeWidth: Int): Int =
        if (box) maxOf(4, kotlin.math.round(sizePx * BOX_PAD_EM).toInt())
        else if (strokeWidth > 0) strokeWidth else maxOf(2, kotlin.math.round(sizePx * OUTLINE_EM).toInt())

    fun edgePx(o: Overlay): Int = edgePx(o.sizePx, o.box, o.strokeWidth)

    /** [edgePx] in em of [sizePx] text, before rounding (for line widths); [strokePx] = a custom outline, 0 = automatic. */
    fun edgeEm(box: Boolean, strokePx: Double, sizePx: Double): Double =
        if (box) BOX_PAD_EM else if (strokePx > 0) strokePx / sizePx.coerceAtLeast(1.0) else OUTLINE_EM

    /** `H:MM:SS.cc`, centiseconds rounded down. */
    fun time(ms: Long): String {
        val cs = maxOf(0, ms) / 10
        val s = cs / 100
        return "${s / 3600}:${pad(s / 60 % 60)}:${pad(s % 60)}.${pad(cs % 100)}"
    }

    /** `#RRGGBB` / `#AARRGGBB` → `&HAABBGGRR` (ASS alpha 00 = opaque); anything else is white. */
    fun assColor(color: String): String {
        val hex = color.removePrefix("#").uppercase()
        if (!hex.all { it in "0123456789ABCDEF" } || (hex.length != 6 && hex.length != 8)) return "&H00FFFFFF"
        val alpha = if (hex.length == 8) 255 - hex.substring(0, 2).toInt(16) else 0
        val rgb = hex.takeLast(6)
        return "&H" + hex2(alpha) + rgb.substring(4, 6) + rgb.substring(2, 4) + rgb.substring(0, 2)
    }

    /**
     * User text → ASS text: `\n` → `\N`; `{` / `}` → libass escapes `\{` / `\}` (else they open an override block);
     * a backslash gets a word joiner after it so it never forms `\N`, `\n`, `\h` with the next letter.
     */
    fun escape(text: String): String = buildString {
        for (c in text.replace("\r\n", "\n")) {
            when (c) {
                '\n' -> append("\\N")
                '\\' -> append("\\\u2060")
                '{' -> append("\\{")
                '}' -> append("\\}")
                else -> append(c)
            }
        }
    }

    /**
     * [text] escaped, with each run of letters a Burmese-only font has not (Latin, digits, Chinese …) at
     * [FALLBACK_SCALE] × [sizePx] instead of the main [fontSize]: libass gives a fallback font the main font's Fontsize,
     * and Noto Sans Myanmar's (2.18 em) drew English almost twice as large as the Burmese around it.
     */
    internal fun fallbackSized(text: String, sizePx: Int, fontSize: Int): String {
        val small = maxOf(1, kotlin.math.round(sizePx * FALLBACK_SCALE).toInt())
        return buildString {
            var other = false
            for (c in text.replace("\r\n", "\n")) {
                val own = c in '\u1000'..'\u109F' || c.isWhitespace() || c in "\u200B\u200C\u200D\u2060"
                if (!own && !other) { append("{\\fs$small}"); other = true }
                if (own && other && !c.isWhitespace()) { append("{\\fs$fontSize}"); other = false }
                append(escape(c.toString()))
            }
        }
    }

    /**
     * [o]'s text escaped, each run of letters its font has not in the [fallback] font that has them (\fn) at that
     * font's size for the same em (\fs), then back to the caption's own font and [fontSize]. Letters no font has stay
     * as they are (libass may still find them through the system's fonts).
     */
    internal fun withFallback(o: Overlay, fontSize: Int, fallback: FontFallback): String = buildString {
        // What draws the current run: a fallback font, the caption's own font (null), or no font here (OTHER).
        var current: Any? = null
        val small = maxOf(1, kotlin.math.round(o.sizePx * FALLBACK_SCALE).toInt())
        for (cp in FontFallback.codePoints(o.text.replace("\r\n", "\n"))) {
            val ch = FontFallback.cpString(cp)
            val by: Any? = when {
                // A mark stays in its letter's run: a run cut inside a syllable is shaped apart (a dotted circle).
                !FontFallback.needsGlyph(cp) || FontFallback.isMark(cp) -> current
                fallback.has(o.font, cp) != false -> null
                else -> fallback.forChar(o.font, cp) ?: OTHER
            }
            if (by !== current) {
                when (by) {
                    null -> append("{\\fn${o.font.replace(',', ' ')}\\fs$fontSize}")
                    OTHER -> append("{\\fn${o.font.replace(',', ' ')}\\fs$small}")
                    is FontFallback.Face -> append("{\\fn${by.family.replace(',', ' ')}\\fs${maxOf(1, kotlin.math.round(o.sizePx * by.assScale).toInt())}}")
                }
                current = by
            }
            append(escape(ch))
        }
    }

    private fun fontSize(o: Overlay, assScale: (String) -> Double?): Int =
        maxOf(1, kotlin.math.round(o.sizePx * (assScale(o.font) ?: 1.0)).toInt())

    /** The style an overlay uses; the Style lines and each Dialogue's `sN` come from this one key. */
    private fun key(o: Overlay, assScale: (String) -> Double?) =
        StyleKey(o.font, fontSize(o, assScale), assColor(o.color), o.box, o.strokeWidth, assColor(o.strokeColour), edgePx(o))

    private data class StyleKey(val font: String, val size: Int, val color: String, val box: Boolean, val strokeWidth: Int,
        val strokeColour: String, val edge: Int)

    private fun pad(v: Long) = v.toString().padStart(2, '0')

    private fun hex2(v: Int) = v.toString(16).uppercase().padStart(2, '0')

    /** The usual top caption place, and the bottom one outside a tall frame: this much of the height from the edge. */
    const val MARGIN_PERCENT = 8

    /**
     * Box padding and automatic outline in em of the text. libass was once given them from its own font size
     * (Fontsize / 6 and / 24, Fontsize = em × [FontInfo.assScale]), so they grew with the font's metrics; these are
     * Pyidaungsu's values, so its captions look as before, and every font and the preview now get the same.
     */
    const val BOX_PAD_EM = 0.2873

    /** A fallback font's Fontsize per em ((ascent + descent) / em of DejaVu Sans, the usual one), so its letters are 1 em. */
    const val FALLBACK_SCALE = 1.164
    const val OUTLINE_EM = 0.0718

    /** A letter no font in the fonts folder has: the system's fallback font draws it, sized as [fallbackSized] does. */
    private val OTHER = Any()

    /** Black at about 40 % see-through for caption boxes. */
    private const val BOX_COLOUR = "&H60000000"
}
