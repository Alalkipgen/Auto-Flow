package io.github.alalkipgen.autoflow.core.recap

/**
 * Geometry helpers for the live preview.
 *
 * All coordinates are in the **output frame space** (0–1 normalized), where `(0,0)` is top-left
 * and `(1,1)` is bottom-right. The preview composable scales these by the available pixel size.
 */
object PreviewGeometry {
    /** The whole frame, `[0, 0, 1, 1]`. */
    val FULL: List<Float> = listOf(0f, 0f, 1f, 1f)

    /** A box in the middle of the picture (where a new custom blur box starts). */
    val MIDDLE_BOX: List<Float> = listOf(0.3f, 0.3f, 0.4f, 0.2f)

    /** [rect] when it is a usable `[x, y, w, h]` (4 finite numbers), else [fallback] (e.g. a box from a damaged file). */
    fun usable(rect: List<Float>, fallback: List<Float> = FULL): List<Float> =
        if (rect.size == 4 && rect.all { it.isFinite() }) rect else fallback

    /**
     * Clamps a rect `[x, y, w, h]` so it fits inside the frame.
     * [minSize] is the minimum w / h (default 0.05 = 5 %).
     */
    fun clamp(rect: List<Float>, minSize: Float = 0.05f): List<Float> {
        val rect = usable(rect)
        val w = rect[2].coerceIn(minSize, 1f)
        val h = rect[3].coerceIn(minSize, 1f)
        val x = rect[0].coerceIn(0f, 1f - w)
        val y = rect[1].coerceIn(0f, 1f - h)
        return listOf(x, y, w, h)
    }

    /**
     * Translates a rect by [dx] / [dy] (normalized), clamping it to the frame.
     */
    fun drag(rect: List<Float>, dx: Float, dy: Float): List<Float> {
        val rect = usable(rect)
        return clamp(listOf(rect[0] + dx, rect[1] + dy, rect[2], rect[3]))
    }

    /**
     * Scales the rect's size by [sx] / [sy] around its top-left corner, clamping to the frame.
     */
    fun pinchResize(rect: List<Float>, sx: Float, sy: Float): List<Float> {
        val rect = usable(rect)
        return clamp(listOf(rect[0], rect[1], rect[2] * sx, rect[3] * sy))
    }

    /**
     * Index of the rect under the point ([x], [y]) (0–1), the topmost one (last in drawing order) when they overlap;
     * [slop] widens every rect on each side so a thin strip is still easy to grab with a finger. Null = none.
     */
    fun hit(rects: List<List<Float>>, x: Float, y: Float, slop: Float = 0f): Int? =
        rects.indices.lastOrNull { i ->
            val r = rects[i]
            r.size == 4 && x >= r[0] - slop && x <= r[0] + r[2] + slop && y >= r[1] - slop && y <= r[1] + r[3] + slop
        }

    /**
     * One drag / pinch step on [rect]: scale it by [zoom] around the gesture centre ([cx], [cy]) — the point
     * under the fingers stays under the fingers — then move it by ([dx], [dy]); all 0–1, kept inside the frame with
     * sides ≥ [minSize]. A side that is already the full frame (a strip) stays full while it is zoomed bigger.
     */
    fun transform(rect: List<Float>, dx: Float, dy: Float, zoom: Float, cx: Float, cy: Float, minSize: Float = 0.05f): List<Float> {
        val rect = usable(rect)
        val z = if (zoom.isFinite() && zoom > 0f) zoom else 1f
        val w = rect[2] * z
        val h = rect[3] * z
        // A plain drag (z = 1) adds dx / dy only, so many small moves do not drift by rounding.
        val x = if (z == 1f) rect[0] + dx else cx - (cx - rect[0]) * z + dx
        val y = if (z == 1f) rect[1] + dy else cy - (cy - rect[1]) * z + dy
        return clamp(listOf(x, y, w, h), minSize)
    }

    /**
     * Converts a normalized rect `[x, y, w, h]` to pixel coordinates given [frameW] × [frameH].
     * Returns `[left, top, right, bottom]` in pixels.
     */
    fun toPixels(rect: List<Float>, frameW: Float, frameH: Float): List<Float> = usable(rect).let { rect -> listOf(
        rect[0] * frameW,
        rect[1] * frameH,
        (rect[0] + rect[2]) * frameW,
        (rect[1] + rect[3]) * frameH,
    ) }

    /**
     * Converts pixel coordinates `[left, top, right, bottom]` back to normalized `[x, y, w, h]`.
     */
    fun fromPixels(pixels: List<Float>, frameW: Float, frameH: Float): List<Float> = if (pixels.size != 4) FULL else listOf(
        pixels[0] / frameW,
        pixels[1] / frameH,
        (pixels[2] - pixels[0]) / frameW,
        (pixels[3] - pixels[1]) / frameH,
    )

    /**
     * Checks whether [layer] is visible at [outputMs] output time.
     */
    fun isActive(layer: Layer, outputMs: Long): Boolean {
        if (outputMs < layer.fromMs) return false
        return layer.toMs == null || outputMs <= layer.toMs
    }

    /**
     * Returns layers visible at [outputMs], in drawing order (captions last).
     */
    fun activeLayers(layers: List<Layer>, outputMs: Long): List<Layer> =
        layers.filter { isActive(it, outputMs) }
}
