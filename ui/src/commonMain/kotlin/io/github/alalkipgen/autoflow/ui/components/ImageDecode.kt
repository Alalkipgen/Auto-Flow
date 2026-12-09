package io.github.alalkipgen.autoflow.ui.components

import androidx.compose.ui.graphics.ImageBitmap

/** PNG / JPEG bytes → a Compose image (scene thumbnails); null when they cannot be decoded. */
expect fun decodeImage(bytes: ByteArray): ImageBitmap?

/**
 * A fresh, caller-owned ARGB bitmap. Pixel processing never mutates decoder/artifact buffers. [checkArgb] first: the
 * same clear error on every system for a size the pixels do not fill or too large to hold.
 */
internal expect fun bitmapFromArgb(width: Int, height: Int, pixels: IntArray): ImageBitmap

/** Fails with a plain message unless [width] × [height] is positive, holds as 4-byte pixels in one array and [pixels] fill it. */
internal fun checkArgb(width: Int, height: Int, pixels: IntArray) {
    require(width > 0 && height > 0) { "a picture needs a size: $width × $height" }
    require(width.toLong() * height * 4 <= Int.MAX_VALUE) { "a picture this large cannot be shown: $width × $height" }
    require(pixels.size >= width * height) { "the picture has ${pixels.size} pixels, not $width × $height" }
}
