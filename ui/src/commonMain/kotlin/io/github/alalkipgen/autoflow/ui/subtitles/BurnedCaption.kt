package io.github.alalkipgen.autoflow.ui.subtitles

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import io.github.alalkipgen.autoflow.media.render.AssWriter
import io.github.alalkipgen.autoflow.media.render.Overlay
import io.github.alalkipgen.autoflow.ui.theme.LocalUiFontFamily
import kotlin.math.roundToInt

/**
 * The burned caption at [positionMs] as the render will draw it — the burn's own [Overlay] (its line
 * breaks, its parts one after another, its size as a share of the [videoHeight]), scaled to this box: its colour
 * (white unless a caption style says otherwise), the see-through box (one per line, as libass draws it) or the outline,
 * with the export's padding and outline width ([AssWriter.edgePx]), at the export's place ([AssWriter.place]: the
 * safe area's bottom, or centred at the overlay's centre, the whole block inside the frame). The .ass never wraps by
 * itself, so neither does this.
 */
@Composable
internal fun BoxScope.BurnedCaption(overlays: List<Overlay>, positionMs: Long, videoHeight: Int, tag: String, all: Boolean = false) {
    // A drag on the preview ("Move on the preview") moves them at once, before it is saved.
    val active = overlays.filter { positionMs >= it.startMs && positionMs < it.endMs }.map { CaptionMove.moved(it) }
    // [all] draws every overlay shown at once (the karaoke's next line, a title card), as the render does.
    if (all) active.forEachIndexed { i, o -> BurnedOverlay(o, videoHeight, if (i == 0) tag else "$tag-$i") }
    else active.lastOrNull()?.let { BurnedOverlay(it, videoHeight, tag) }
}

@Composable
private fun BoxScope.BurnedOverlay(o: Overlay, videoHeight: Int, tag: String) {
    BoxWithConstraints(Modifier.matchParentSize()) {
        val density = LocalDensity.current
        val boxW = constraints.maxWidth
        val boxH = constraints.maxHeight
        val vh = videoHeight.takeIf { it > 0 } ?: 1080
        val scale = boxH.toFloat() / vh
        // The box keeps the video's shape, so its width in video pixels follows from the height.
        val vw = (boxW / scale.coerceAtLeast(0.0001f)).roundToInt()
        val style = TextStyle(color = overlayColour(o.color), fontSize = with(density) { (o.sizePx * scale).toSp() },
            fontFamily = LocalUiFontFamily.current, textAlign = TextAlign.Center)
        val edge = AssWriter.edgePx(o) * scale
        val pad = with(density) { edge.toDp() }
        var lines by remember(o.text, o.sizePx) { mutableStateOf<TextLayoutResult?>(null) }
        val place = Modifier.layout { m, _ ->
            val p = m.measure(Constraints())
            val at = AssWriter.place(o, vw, vh, p.width / scale, p.height / scale)
            // libass anchors the text itself; its padding or outline reaches past it.
            val y = when (at.an) {
                5 -> at.y * scale - p.height / 2f
                8 -> at.y * scale - edge
                else -> at.y * scale - p.height + edge
            }
            layout(boxW, boxH) { p.place((at.x * scale - p.width / 2f).roundToInt(), y.roundToInt()) }
        }
        Box(place.testTag(tag), contentAlignment = Alignment.Center) {
            if (o.box) {
                val fill = Color.Black.copy(alpha = 159 / 255f)
                BasicText(o.text, Modifier.drawBehind {
                    val l = lines ?: return@drawBehind
                    for (i in 0 until l.lineCount) {
                        drawRect(fill, Offset(l.getLineLeft(i), l.getLineTop(i)),
                            Size(l.getLineRight(i) - l.getLineLeft(i) + 2 * edge, l.getLineBottom(i) - l.getLineTop(i) + 2 * edge))
                    }
                }.padding(pad), style = style, softWrap = false, onTextLayout = { lines = it })
            } else {
                val outline = if (o.strokeWidth > 0) overlayColour(o.strokeColour) else Color.Black
                // The outline is drawn on both sides of the glyph edge, as libass's Outline is outside it.
                BasicText(o.text, Modifier.padding(pad).clearAndSetSemantics {}, softWrap = false,
                    style = style.copy(color = outline, drawStyle = Stroke(width = edge * 2, join = StrokeJoin.Round)))
                BasicText(o.text, Modifier.padding(pad), style = style, softWrap = false)
            }
        }
    }
}

/** An overlay's #RRGGBB / #AARRGGBB as libass reads it ([AssWriter.assColor]); anything else is white. */
internal fun overlayColour(hex: String): Color {
    val h = hex.removePrefix("#")
    val v = h.takeIf { (it.length == 6 || it.length == 8) && it.all { c -> c.isDigit() || c.lowercaseChar() in 'a'..'f' } }?.toLong(16) ?: return Color.White
    return if (h.length == 6) Color(0xFF000000 or v) else Color(v)
}
