package io.github.alalkipgen.autoflow.ui.recap

import io.github.alalkipgen.autoflow.ui.i18n.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import io.github.alalkipgen.autoflow.core.recap.*
import io.github.alalkipgen.autoflow.media.render.*
import io.github.alalkipgen.autoflow.ui.subtitles.karaokeText
import kotlin.math.*

/** Output-frame CPU/Compose proxy. Decoder, timeline and persistence stay outside this painter.
 * Geometry/order/timing follow the native compiler; Gaussian, YUV conversion and text rasterization are approximate.
 * [output] remains the compiler's logical resolution even when the interactive surface is reduced to [maxEdge]. */
internal class NativeFramePainter(private val measurer: TextMeasurer, private val family: FontFamily) {
    fun problem(recap: RecapV2, images: Map<String, ImageBitmap>): String? = problemNotice(recap, images)?.text(UiLanguage.ENGLISH)

    fun problemNotice(recap: RecapV2, images: Map<String, ImageBitmap>): UiNotice? {
        recap.layers.firstNotNullOfOrNull { l -> LayerEdits.problem(l)?.let { UiNotice(UiText.RESULT_DETAIL, "detail" to "${l.id}: $it") } }?.let { return it }
        val required = recap.layers.filter { it.type == LayerType.IMAGE || it.type == LayerType.BACKGROUND && it.params.mode == BackgroundMode.IMAGE }.mapNotNull { it.params.image } +
            listOfNotNull(recap.visual.watermarkFile, recap.visual.backgroundImageFile.takeIf { recap.visual.background == FrameBackground.IMAGE })
        return required.firstOrNull { it !in images }?.let { UiNotice(UiText.NATIVE_IMAGE_UNAVAILABLE, "file" to it) }
    }

    fun paint(source: ImageBitmap, recap: RecapV2, output: Output, timeMs: Long, cues: List<SrtCue>, images: Map<String, ImageBitmap>, maxEdge: Int = 640,
        karaoke: Map<SrtCue, List<KaraokeStep>> = emptyMap()): ImageBitmap {
        require(problem(recap, images) == null) { problem(recap, images).orEmpty() }
        val factor = minOf(1f, maxEdge.toFloat() / maxOf(output.width, output.height))
        val w = (output.width * factor).roundToInt().coerceAtLeast(1)
        val h = (output.height * factor).roundToInt().coerceAtLeast(1)
        val result = ImageBitmap(w, h)
        fun draw(block: DrawScope.() -> Unit) = CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(result), Size(w.toFloat(), h.toFloat()), block)
        // Legacy masks use MOVIE-PICTURE coordinates and are blurred before Mirror / Zoom / fitting.
        var movie = source
        if (recap.visual.masks.isNotEmpty()) {
            movie = ImageBitmap(source.width, source.height)
            CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(movie), Size(source.width.toFloat(), source.height.toFloat())) { drawImage(source) }
            recap.visual.masks.forEach { m ->
                val r = rect(m.rect, source.width, source.height)
                val sigma = m.strength.sigma * source.width.toFloat() / (recap.movie?.width ?: source.width).coerceAtLeast(1)
                val blurred = previewBlur(movie, r[0], r[1], r[2], r[3], sigma)
                CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(movie), Size(movie.width.toFloat(), movie.height.toFloat())) { drawImage(blurred, Offset(r[0].toFloat(), r[1].toFloat())) }
            }
        }
        val zoom = Look.ZOOM in recap.looks
        val mirror = Look.MIRROR in recap.looks
        val fill = Look.FILL in recap.looks
        // Cropping to an even source rectangle matches the 4:2:0 export within the documented pixel tolerance.
        val sw = (movie.width * if (zoom) .9f else 1f).toInt().let { if (zoom) (it / 2 * 2).coerceAtLeast(2) else it }
        val sh = (movie.height * if (zoom) .9f else 1f).toInt().let { if (zoom) (it / 2 * 2).coerceAtLeast(2) else it }
        val srcOffset = IntOffset((movie.width - sw) / 2 / 2 * 2, (movie.height - sh) / 2 / 2 * 2)
        fun DrawScope.picture(cover: Boolean) {
            val logicalScale = if (cover) maxOf(output.width.toFloat() / sw, output.height.toFloat() / sh) else minOf(output.width.toFloat() / sw, output.height.toFloat() / sh)
            val lw = (sw * logicalScale).roundToInt(); val lh = (sh * logicalScale).roundToInt()
            // ffmpeg's YUV420 crop/pad aligns the centre offset to a chroma sample, BEFORE proxy reduction.
            val lx = (output.width - lw) / 2; val ly = (output.height - lh) / 2
            val ax = if (cover) -((-lx) / 2 * 2) else lx / 2 * 2
            val ay = if (cover) -((-ly) / 2 * 2) else ly / 2 * 2
            val dw = (lw * size.width / output.width).roundToInt(); val dh = (lh * size.height / output.height).roundToInt()
            val dx = (ax * size.width / output.width).roundToInt(); val dy = (ay * size.height / output.height).roundToInt()
            scale(if (mirror) -1f else 1f, 1f, center) {
                drawImage(movie, srcOffset, IntSize(sw, sh), IntOffset(dx, dy), IntSize(dw, dh), filterQuality = FilterQuality.Medium)
            }
        }
        fun DrawScope.cover(image: ImageBitmap) {
            val scale = maxOf(size.width / image.width, size.height / image.height)
            val dw = (image.width * scale).roundToInt(); val dh = (image.height * scale).roundToInt()
            drawImage(image, dstOffset = IntOffset(((size.width - dw) / 2).roundToInt(), ((size.height - dh) / 2).roundToInt()), dstSize = IntSize(dw, dh), filterQuality = FilterQuality.Medium)
        }
        val bg = recap.layers.lastOrNull { it.type == LayerType.BACKGROUND && active(it, timeMs) }
        val visualImage = recap.visual.backgroundImageFile.takeIf { recap.visual.background == FrameBackground.IMAGE }
        val mode = bg?.params?.mode ?: when (recap.visual.background) {
            FrameBackground.BLUR -> BackgroundMode.BLUR
            // Like the render: Background image before a picture is chosen is plain black bars.
            FrameBackground.IMAGE -> if (visualImage != null) BackgroundMode.IMAGE else BackgroundMode.COLOUR
            else -> BackgroundMode.COLOUR
        }
        draw {
            drawRect(colour(bg?.params?.colour ?: if (recap.visual.background == FrameBackground.COLOUR) recap.visual.backgroundColour else "#000000"))
            if (!fill) when (mode) {
                BackgroundMode.COLOUR -> Unit
                BackgroundMode.IMAGE -> {
                    // problemNotice has already stopped a layer without a picture or a picture that is not loaded.
                    val file = if (bg != null) bg.params.image else visualImage
                    file?.let(images::get)?.let { image ->
                        cover(image)
                        if (bg == null) drawImage(previewBlur(result, 0, 0, w, h, 4 * factor))
                    }
                }
                BackgroundMode.BLUR -> {
                    // Export blurs a quarter-resolution cover (sigma=12 there), then scales it back up.
                    val bw = (w / 4 / 2 * 2).coerceAtLeast(2); val bh = (h / 4 / 2 * 2).coerceAtLeast(2)
                    val backing = ImageBitmap(bw, bh)
                    CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(backing), Size(bw.toFloat(), bh.toFloat())) { picture(true) }
                    drawImage(previewBlur(backing, 0, 0, bw, bh, 12 * factor), dstSize = IntSize(w, h))
                }
            }
            clipRect { picture(fill) }
        }
        if (Look.WARM in recap.looks) {
            // ffmpeg eq applies contrast to limited-range luma and saturation to chroma, after fitting.
            val matrix = FloatArray(20)
            val luma = floatArrayOf(.299f, .587f, .114f)
            for (i in 0..2) { for (j in 0..2) matrix[i * 5 + j] = (1.05f - 1.15f) * luma[j] + if (i == j) 1.15f else 0f; matrix[i * 5 + 4] = -112f * .05f * 255 / 219 }
            matrix[18] = 1f
            val copy = ImageBitmap(w, h)
            CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(copy), Size(w.toFloat(), h.toFloat())) { drawImage(result) }
            draw { drawImage(copy, colorFilter = ColorFilter.colorMatrix(ColorMatrix(matrix))) }
        }
        val watermark = recap.visual.watermarkFile?.let { Layer("watermark", LayerType.IMAGE, recap.visual.watermarkRect(), params = LayerParams(image = it, opacity = .75f)) }
        (recap.layers + listOfNotNull(watermark)).filter { active(it, timeMs) }.forEach { layer ->
            val p = layer.params
            val r = rect(layer.rect, w, h)
            when (layer.type) {
                LayerType.BACKGROUND -> Unit
                LayerType.BLUR -> {
                    val fade = if (p.feather > 0) (p.feather * h).toInt().coerceIn(1, (minOf(r[2], r[3]) / 2).coerceAtLeast(1)) else 0
                    val blurred = previewBlur(result, r[0], r[1], r[2], r[3], maxOf(1f, p.sigma) * factor, fade)
                    draw { drawImage(blurred, Offset(r[0].toFloat(), r[1].toFloat())) }
                }
                LayerType.IMAGE -> draw {
                    val image = images.getValue(p.image!!)
                    val ih = (image.height.toFloat() / image.width * r[2] / 2).roundToInt().coerceAtLeast(1) * 2
                    drawImage(image, dstOffset = IntOffset(r[0], r[1]), dstSize = IntSize(r[2], ih), alpha = p.opacity, filterQuality = FilterQuality.Medium)
                }
                LayerType.TEXT -> if (layer.toMs?.let { timeMs < it } != false) draw { scale(factor, factor, Offset.Zero) { text(LayerCompiler.textOverlay(layer, output, Long.MAX_VALUE), output) } }
                LayerType.BORDER -> draw {
                    val px = minOf(p.px * factor, minOf(w, h).toFloat())
                    val c = colour(p.colour)
                    drawRect(c, size = Size(w.toFloat(), px)); drawRect(c, Offset(0f, h - px), Size(w.toFloat(), px))
                    drawRect(c, size = Size(px, h.toFloat())); drawRect(c, Offset(w - px, 0f), Size(px, h.toFloat()))
                }
            }
        }
        // Actual captions are always the last pass, including over native TEXT and borders.
        cues.filter { recap.burnCaptions && timeMs >= it.startMs && timeMs < it.endMs }.forEach { cue ->
            draw { scale(factor, factor, Offset.Zero) { text(RecapRender.captionOverlay(recap, output, cue, "", karaoke[cue].orEmpty()), output, timeMs) } }
        }
        return result
    }

    /**
     * [event] in the block the `.ass` uses ([CaptionLayout.block]): its place, one box, the real line height; with Word
     * karaoke its syllables not heard yet at [timeMs] dimmed (the outline stays whole).
     */
    private fun DrawScope.text(event: Overlay, output: Output, timeMs: Long = 0) {
        val block = CaptionLayout.block(event, output.width, output.height)
        val style = TextStyle(fontFamily = family, fontSize = event.sizePx.sp, textAlign = TextAlign.Center, lineHeight = block.lineHeightPx.toFloat().sp)
        val layout = measurer.measure(event.text, style, softWrap = false, density = Density(1f))
        val at = Offset(block.centerX - layout.size.width / 2f, block.centerY - layout.size.height / 2f)
        if (event.box) {
            drawRect(Color.Black.copy(alpha = 159 / 255f), Offset(block.left.toFloat(), block.top.toFloat()), Size(block.width.toFloat(), block.height.toFloat()))
        } else {
            drawText(layout, colour(event.strokeColour), at, drawStyle = Stroke(width = block.edge * 2f, join = StrokeJoin.Round))
        }
        val lit = karaokeText(event, timeMs)
        drawText(if (lit.spanStyles.isEmpty()) layout else measurer.measure(lit, style, softWrap = false, density = Density(1f)), colour(event.color), at)
    }

    private fun active(l: Layer, t: Long) = t >= l.fromMs && (l.toMs?.let { t <= it } != false)
    private fun colour(hex: String): Color = hex.removePrefix("#").toLongOrNull(16)?.let { Color(0xFF000000 or it) } ?: Color.White
    private fun rect(r: List<Float>, w: Int, h: Int): IntArray {
        val x = (r.getOrElse(0) { 0f } * w).toInt().coerceIn(0, w - 1); val y = (r.getOrElse(1) { 0f } * h).toInt().coerceIn(0, h - 1)
        return intArrayOf(x, y, (r.getOrElse(2) { 1f } * w).toInt().coerceIn(1, w - x), (r.getOrElse(3) { 1f } * h).toInt().coerceIn(1, h - y))
    }
}
