package io.github.alalkipgen.autoflow.media.render

import io.github.alalkipgen.autoflow.core.text.CaptionWidths

/**
 * Overlays → the `.ass` file that the compiler's `ass=` filter draws (docs/ARCHITECTURE.md, Rendering):
 * `PlayResX/Y` = output size, one `Style` per font / size / colour, one `Dialogue` per overlay centred (`\an5\pos`)
 * on its Caption Place block ([CaptionLayout.block]: anchor, nudges, kept inside the frame — the preview places the
 * same block) and `\fad` for [Anim.FADE]. A boxed caption gets one see-through box drawn under the whole block
 * (an ASS drawing on layer 0), not libass's box per line, so it matches the preview's one box with the same padding.
 * No auto-wrap (`WrapStyle: 2`): line breaks come only from `\n` in the text. Word karaoke ([Overlay.karaoke]): a `\k`
 * step before each step's text, with the caption colour as PrimaryColour (lit) and [WordKaraoke.dim] as SecondaryColour.
 */
object AssWriter {
    const val FADE_MS = 300

    /**
     * [assScale] maps a font family to its [FontInfo.assScale]; unknown families use 1.0. [fallback] = the fonts of the
     * burn's fonts folder: a character neither the caption font nor Pyidaungsu has is drawn in one of them that has it.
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
                // The outline is measured on the em (as the preview), not on the larger libass Fontsize.
                val outline = if (s.box) 0 else CaptionLayout.edge(s.em, false, s.strokeWidth)
                val outlineColour = if (s.strokeWidth > 0) s.strokeColour else "&H00000000"
                append("Style: s${i + 1},${s.font.replace(',', ' ')},${s.size},${s.color},${s.dim ?: s.color},$outlineColour,&H80000000,0,0,0,0,100,100,0,0,1,$outline,0,2,0,0,0,1\n")
            }
            append("\n[Events]\n")
            append("Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text\n")
            overlays.sortedBy { it.startMs }.forEach { o ->
                val style = styles.indexOf(key(o, assScale)) + 1
                val block = CaptionLayout.block(o, w, h, assScale(o.font))
                val fade = if (o.anim == Anim.FADE) {
                    val ms = minOf(FADE_MS.toLong(), (o.endMs - o.startMs) / 2)
                    "\\fad($ms,$ms)"
                } else {
                    ""
                }
                val times = "${time(o.startMs)},${time(o.endMs)},s$style,,0,0,0,"
                if (o.box) {
                    val bw = block.width
                    val bh = block.height
                    append("Dialogue: 0,$times,{\\an7\\pos(${block.left},${block.top})\\bord0\\shad0\\1c&H000000&\\1a&H$BOX_ALPHA&$fade\\p1}")
                    append("m 0 0 l $bw 0 $bw $bh 0 $bh\n")
                }
                append("Dialogue: ${if (o.box) 1 else 0},$times,{\\an5\\pos(${block.centerX},${block.centerY})$fade}${withFallback(o, fallback, assScale, steps(o))}\n")
            }
        }
    }

    /**
     * [o]'s text, escaped, with every run of characters its built-in font lacks but Pyidaungsu has (Noto Sans
     * Myanmar has no Latin letters or digits) drawn in Pyidaungsu at the same em (`\fn` + `\fs`). libass on
     * Android has no fontconfig and no fallback of its own (it drew ☐), and the caption measure counts those
     * characters at Pyidaungsu's widths, so the render matches it on every platform. Pyidaungsu is installed beside
     * the caption font. A character neither has (Chinese, Japanese, emoji, ♪) is drawn in a font of [fonts] that has it
     * ([FontFallback.forChar], at that font's own size), its marks, joiners and variation selectors with it; with none,
     * it stays in the caption font for the system's fonts to draw.
     */
    internal fun withFallback(o: Overlay, fonts: FontFallback? = null, assScale: (String) -> Double?): String = withFallback(o, fonts, assScale, emptyMap())

    /** As above, with [tags] (Word karaoke's `\k`, by text index) written before their characters (and before a font switch there). */
    internal fun withFallback(o: Overlay, fonts: FontFallback?, assScale: (String) -> Double?, tags: Map<Int, String>): String {
        val own = CaptionWidths.of(o.font)
        val fallback = CaptionWidths.PYIDAUNGSU
        val pyidaungsu = own !== fallback
        if (!pyidaungsu && fonts == null) return if (tags.isEmpty()) escape(o.text)
            else o.text.mapIndexed { i, c -> tags[i].orEmpty() + escape(c.toString()) }.joinToString("")
        val size = fontSize(o, assScale)
        val fbSize = maxOf(1, kotlin.math.round(o.sizePx * (assScale(CaptionWidths.FALLBACK_FAMILY) ?: fallback.lineEm.toDouble())).toInt())
        val out = StringBuilder()
        var i = 0
        var current: Run = Run.Own
        while (i < o.text.length) {
            tags[i]?.let(out::append)
            val cp = CaptionWidths.codePointAt(o.text, i)
            val n = if (cp > 0xFFFF) 2 else 1
            val c = o.text.substring(i, i + n)
            val attached = fonts != null && (FontFallback.isMark(cp) || !FontFallback.needsGlyph(cp))
            val next = when {
                // Spaces and line breaks stay in the caption font, as the measure counts them.
                c.isBlank() -> Run.Own
                current is Run.Other && attached -> current
                own.has(cp) -> Run.Own
                pyidaungsu && fallback.has(cp) -> Run.Pyidaungsu
                attached -> current
                else -> fonts?.forChar(o.font, cp)?.let { Run.Other(it) } ?: Run.Own
            }
            if (next != current) {
                out.append(
                    when (next) {
                        Run.Own -> "{\\fn${o.font.replace(',', ' ')}\\fs$size}"
                        Run.Pyidaungsu -> "{\\fn${CaptionWidths.FALLBACK_FAMILY}\\fs$fbSize}"
                        is Run.Other -> "{\\fn${assName(next.face.assName)}\\fs${maxOf(1, kotlin.math.round(o.sizePx * next.face.assScale).toInt())}}"
                    },
                )
                current = next
            }
            out.append(escape(c))
            i += n
        }
        return out.toString()
    }

    /**
     * [o]'s Word karaoke as `\k` tags by text offset, in centiseconds from the Dialogue's start (as its times are
     * written): an empty step for the time before the first one, then each step lasts until the next (the last one
     * until the end).
     */
    private fun steps(o: Overlay): Map<Int, String> {
        if (o.karaoke.isEmpty()) return emptyMap()
        val base = o.startMs / 10
        val at = o.karaoke.map { (it.atMs / 10 - base).coerceAtLeast(0) }
        val end = maxOf(o.endMs / 10 - base, at.last())
        return o.karaoke.mapIndexed { k, s ->
            val lead = if (k == 0 && at[0] > 0) "{\\k${at[0]}}" else ""
            s.textFrom to "$lead{\\k${(at.getOrNull(k + 1) ?: end) - at[k]}}"
        }.toMap()
    }

    /** The font a run of [withFallback] is drawn in. */
    private sealed interface Run {
        data object Own : Run
        data object Pyidaungsu : Run
        data class Other(val face: FontFallback.Face) : Run
    }

    /** A family name as `\fn` takes it: no comma, brace or backslash. */
    private fun assName(family: String): String = family.map { if (it == ',' || it == '{' || it == '}' || it == '\\') ' ' else it }.joinToString("")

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

    private fun fontSize(o: Overlay, assScale: (String) -> Double?): Int =
        maxOf(1, kotlin.math.round(o.sizePx * (assScale(o.font) ?: 1.0)).toInt())

    /** The style an overlay uses; the Style lines and each Dialogue's `sN` come from this one key. */
    private fun key(o: Overlay, assScale: (String) -> Double?) =
        StyleKey(o.font, fontSize(o, assScale), o.sizePx, assColor(o.color), o.box, o.strokeWidth, assColor(o.strokeColour),
            if (o.karaoke.isEmpty()) null else assColor(WordKaraoke.dim(o.color)))

    private data class StyleKey(val font: String, val size: Int, val em: Int, val color: String, val box: Boolean = false, val strokeWidth: Int = 0,
        val strokeColour: String = "&H00000000", val dim: String? = null)

    private fun pad(v: Long) = v.toString().padStart(2, '0')

    private fun hex2(v: Int) = v.toString(16).uppercase().padStart(2, '0')

    /** The bottom caption place of a frame that is not tall: this much of the height from the edge ([SafeArea.OTHER]). */
    const val MARGIN_PERCENT = 8

    /** The caption box's ASS alpha: black at about 38 % see-through (the preview's 62 % black). */
    private const val BOX_ALPHA = "60"
}
