package io.github.alalkipgen.autoflow.ui.subtitles

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.github.alalkipgen.autoflow.media.render.CaptionLayout
import io.github.alalkipgen.autoflow.media.render.Overlay
import io.github.alalkipgen.autoflow.media.render.WordKaraoke
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.i18n.tr
import io.github.alalkipgen.autoflow.ui.theme.AutoFlowColors
import io.github.alalkipgen.autoflow.ui.theme.LocalUiFontFamily
import kotlin.math.roundToInt

/**
 * The burned caption at [positionMs] as the render will draw it — the burn's own [Overlay] (its line breaks, its parts
 * one after another, its size in pixels of the [videoWidth] × [videoHeight] frame), scaled to this box, in the block
 * the `.ass` uses ([CaptionLayout.block]: its Caption Place, kept inside the frame): the colour, one see-through box
 * (≈ 62 % black, padding em / 6) or the outline (em / 24 black, or the style's width and colour), the font's real line
 * height. The `.ass` never wraps by itself, so neither does this. The text is as wide as the block, so each line is
 * centred in the block and the laid-out text matches the drawn one. Word karaoke ([Overlay.karaoke]): the syllables
 * not heard yet at [positionMs] are dimmed, as the `.ass` steps draw them ([karaokeText]). [onNudge] (drag edit mode): a
 * 48 dp handle on the block moves it; on release the move is given in whole percent of the frame.
 */
@Composable
internal fun BoxScope.BurnedCaption(overlays: List<Overlay>, positionMs: Long, videoWidth: Int, videoHeight: Int, tag: String,
    all: Boolean = false, onNudge: ((Int, Int) -> Unit)? = null) {
    val active = overlays.filter { positionMs >= it.startMs && positionMs < it.endMs }
    // [all] draws every overlay shown at once (the karaoke's next line, a title card), as the render does.
    if (all) active.forEachIndexed { i, o -> BurnedOverlay(o, videoWidth, videoHeight, if (i == 0) tag else "$tag-$i", onNudge.takeIf { i == 0 }, positionMs = positionMs) }
    else active.lastOrNull()?.let { BurnedOverlay(it, videoWidth, videoHeight, tag, onNudge, positionMs = positionMs) }
    // Drag edit mode with no caption on screen now: the handle still shows where the captions go.
    if (active.isEmpty() && onNudge != null) overlays.firstOrNull()?.let { BurnedOverlay(it, videoWidth, videoHeight, tag, onNudge, ghost = true) }
}

@Composable
private fun BoxScope.BurnedOverlay(o: Overlay, videoWidth: Int, videoHeight: Int, tag: String, onNudge: ((Int, Int) -> Unit)?, ghost: Boolean = false,
    positionMs: Long = 0) {
    BoxWithConstraints(Modifier.matchParentSize()) {
        val density = LocalDensity.current
        val fw = videoWidth.takeIf { it > 0 } ?: 1920
        val fh = videoHeight.takeIf { it > 0 } ?: 1080
        val scale = constraints.maxHeight.toFloat() / fh
        val block = CaptionLayout.block(o, fw, fh)
        var drag by remember(o.text, o.nudgeX, o.nudgeY) { mutableStateOf(Offset.Zero) }
        val x = block.left * scale + drag.x
        val y = block.top * scale + drag.y
        val px = { v: Number -> with(density) { (v.toFloat() * scale).toDp() } }
        val style = TextStyle(color = overlayColour(o.color), fontSize = with(density) { (o.sizePx * scale).toSp() },
            lineHeight = with(density) { (block.lineHeightPx * scale).toFloat().toSp() },
            fontFamily = LocalUiFontFamily.current, textAlign = TextAlign.Center)
        Box(Modifier.offset { IntOffset(x.roundToInt(), y.roundToInt()) }.size(px(block.width), px(block.height))
            .then(if (o.box) Modifier.background(Color.Black.copy(alpha = 0.62f)) else Modifier)
            .then(if (ghost) Modifier.testTag("$tag-ghost") else Modifier.testTag(tag)), contentAlignment = Alignment.Center) {
            if (!ghost) {
                if (!o.box) {
                    val outline = CaptionLayout.edge(o.sizePx, false, o.strokeWidth) * scale
                    val edge = if (o.strokeWidth > 0) overlayColour(o.strokeColour) else Color.Black
                    // The outline is drawn on both sides of the glyph edge, as libass's Outline is outside it.
                    BasicText(o.text, Modifier.fillMaxWidth().clearAndSetSemantics {}, softWrap = false,
                        style = style.copy(color = edge, drawStyle = Stroke(width = outline * 2, join = StrokeJoin.Round)))
                }
                BasicText(karaokeText(o, positionMs), Modifier.fillMaxWidth().testTag("$tag-text"), style = style, softWrap = false)
            }
        }
        if (onNudge != null) CaptionDragHandle(o, block, scale, tag, drag, { drag = it }, onNudge)
    }
}

/**
 * Drag edit mode's 48 dp handle on [block] (output pixels × [scale] = this box) moved by [drag]; on release the move is
 * given to [onNudge] in whole percent of the frame and [onDrag] goes back to zero. Movie Recap's preview uses it over
 * its painted frame, the burn previews over [BurnedCaption].
 */
@Composable
internal fun BoxScope.CaptionDragHandle(o: Overlay, block: CaptionLayout.Block, scale: Float, tag: String, drag: Offset,
    onDrag: (Offset) -> Unit, onNudge: (Int, Int) -> Unit) {
    BoxWithConstraints(Modifier.matchParentSize()) {
        val density = LocalDensity.current
        val target = with(density) { 48.dp.toPx() }
        val w = constraints.maxWidth.toFloat()
        val h = constraints.maxHeight.toFloat()
        val hx = (block.left * scale + drag.x + block.width * scale / 2 - target / 2).coerceIn(0f, (w - target).coerceAtLeast(0f))
        val hy = (block.top * scale + drag.y + block.height * scale / 2 - target / 2).coerceIn(0f, (h - target).coerceAtLeast(0f))
        val nudge by rememberUpdatedState(onNudge)
        val moved by rememberUpdatedState(drag)
        val move by rememberUpdatedState(onDrag)
        val label = tr(UiText.CAPTION_PLACE_DRAG)
        Canvas(Modifier.offset { IntOffset(hx.roundToInt(), hy.roundToInt()) }.size(48.dp).testTag("$tag-move")
            .semantics { contentDescription = label; stateDescription = "${(o.nudgeX * 100).roundToInt()},${(o.nudgeY * 100).roundToInt()}" }
            .pointerInput(o.nudgeX, o.nudgeY, w, h) {
                detectDragGestures(onDragEnd = {
                    val dx = (moved.x / w * 100).roundToInt()
                    val dy = (moved.y / h * 100).roundToInt()
                    move(Offset.Zero)
                    if (dx != 0 || dy != 0) nudge(dx, dy)
                }, onDragCancel = { move(Offset.Zero) }) { change, amount -> change.consume(); move(moved + amount) }
            }) {
            val c = center
            drawCircle(AutoFlowColors.Card, 13.dp.toPx(), c)
            drawLine(Color.White, c - Offset(8.dp.toPx(), 0f), c + Offset(8.dp.toPx(), 0f), 2.dp.toPx())
            drawLine(Color.White, c - Offset(0f, 8.dp.toPx()), c + Offset(0f, 8.dp.toPx()), 2.dp.toPx())
        }
    }
}

/**
 * A preview's burned overlays: [plain] at once and, when [karaoke], the Word karaoke ones from [lit] once made off the
 * main thread (they read the takes' word timing or the transcript); a change of [keys] makes both again.
 */
@Composable
internal fun rememberBurned(vararg keys: Any?, karaoke: Boolean, plain: () -> List<Overlay>, lit: () -> List<Overlay>): List<Overlay> {
    val first = remember(*keys, karaoke) { plain() }
    var made by remember(*keys, karaoke) { mutableStateOf<List<Overlay>?>(null) }
    LaunchedEffect(*keys, karaoke) { if (karaoke) made = withContext(Dispatchers.Default) { runCatching(lit).getOrNull() } }
    return made ?: first
}

/** [o]'s text at [positionMs] with Word karaoke: the text from [WordKaraoke.litTo] on in [WordKaraoke.dim]; plain without steps. */
internal fun karaokeText(o: Overlay, positionMs: Long): AnnotatedString {
    val lit = WordKaraoke.litTo(o, positionMs)
    if (lit >= o.text.length) return AnnotatedString(o.text)
    return AnnotatedString(o.text, listOf(AnnotatedString.Range(SpanStyle(color = overlayColour(WordKaraoke.dim(o.color))), lit, o.text.length)))
}

/** An overlay's `#RRGGBB` / `#AARRGGBB` as libass reads it ([io.github.alalkipgen.autoflow.media.render.AssWriter.assColor]); anything else is white. */
internal fun overlayColour(hex: String): Color {
    val h = hex.removePrefix("#")
    val v = h.takeIf { (it.length == 6 || it.length == 8) && it.all { c -> c.isDigit() || c.lowercaseChar() in 'a'..'f' } }?.toLong(16) ?: return Color.White
    return if (h.length == 6) Color(0xFF000000 or v) else Color(v)
}
