package io.github.alalkipgen.autoflow.core.ondevice

/**
 * One window of a long sound for voice removal: frames [keepFrom] until [keepTo] are kept, read with the engines'
 * context from [readFrom] until [readTo]. [last] = it runs to the end of the sound.
 */
data class RemovalWindow(val index: Int, val readFrom: Long, val readTo: Long, val keepFrom: Long, val keepTo: Long, val last: Boolean)

/**
 * Voice removal of any length in windows of [SIZE] (docs/specs/voice.md, Remove voices): window k keeps k × size − fade/2
 * until (k + 1) × size + fade/2 (the film's ends exact) and reads [MARGIN] more on each side, so next windows share
 * [FADE] frames that are crossfaded where they meet. The work files are one window's, whatever the length.
 */
object RemovalWindows {
    const val SIZE = 600L * OnDeviceSeparation.SAMPLE_RATE
    const val MARGIN = 10L * OnDeviceSeparation.SAMPLE_RATE
    const val FADE = OnDeviceSeparation.SAMPLE_RATE / 20L
    private const val ALIGN = OnDeviceSeparation.SAMPLE_RATE / 10L

    /** The windows over [total] frames; an end shorter than [margin] stays in the window before it. */
    fun of(total: Long, size: Long = SIZE, margin: Long = MARGIN, fade: Long = FADE): List<RemovalWindow> {
        var count = maxOf(1L, (total + size - 1) / size)
        if (count > 1 && total - (count - 1) * size < margin) count--
        return (0 until count).map { k ->
            val last = k == count - 1
            val keepFrom = if (k == 0L) 0L else k * size - fade / 2
            val keepTo = if (last) total else (k + 1) * size + (fade - fade / 2)
            // Read from a whole tenth of a second, a whole sample at every usual rate, so each window's resampled
            // frames fall where the whole sound's do.
            RemovalWindow(k.toInt(), maxOf(0L, keepFrom - margin) / ALIGN * ALIGN, if (last) total else keepTo + margin, keepFrom, keepTo, last)
        }
    }

    /** The earlier window's [earlier] frames faded out under the same frames of the later one ([later], changed in place). */
    fun crossfade(earlier: FloatArray, later: FloatArray) {
        val n = minOf(earlier.size, later.size)
        for (i in 0 until n) {
            val g = (i + 0.5f) / n
            later[i] = earlier[i] * (1 - g) + later[i] * g
        }
    }
}
