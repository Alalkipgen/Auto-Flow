package io.github.alalkipgen.autoflow.core.dubbing

/**
 * The dubbed video's size (D-111): the original, or smaller with its short side at 1080 or 720 px (Movie Recap's 1080p /
 * 720p), the aspect kept and both sides even (yuv420p). Never larger than the video: a choice that is not smaller keeps
 * the original size.
 */
object DubSize {
    /** The video's own size (the picture copied when nothing is drawn on it). */
    const val ORIGINAL = 0

    /** What Export offers: Original · 1080p · 720p (short side in px). */
    val CHOICES = listOf(ORIGINAL, 1080, 720)

    /** The export's width × height for [shortSide] from a [width] × [height] video; null = its own size. */
    fun of(width: Int, height: Int, shortSide: Int): Pair<Int, Int>? {
        val short = minOf(width, height)
        if (shortSide <= 0 || width <= 0 || height <= 0 || short <= shortSide) return null
        val long = even(maxOf(width, height).toDouble() * shortSide / short)
        val side = even(shortSide.toDouble())
        return if (width < height) side to long else long to side
    }

    /** Whether [shortSide] makes a smaller video than [width] × [height] (else Export greys it out). */
    fun smaller(width: Int, height: Int, shortSide: Int): Boolean = of(width, height, shortSide) != null

    private fun even(v: Double): Int = (kotlin.math.round(v / 2) * 2).toInt().coerceAtLeast(2)
}
