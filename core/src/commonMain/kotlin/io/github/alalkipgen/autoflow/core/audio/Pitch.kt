package io.github.alalkipgen.autoflow.core.audio

import kotlin.math.log10
import kotlin.math.sqrt

/**
 * The median speaking pitch of a sound: the fundamental of each voiced 40 ms frame (20 ms hop) by
 * normalised autocorrelation between [MIN_HZ] and [MAX_HZ], then the median over the voiced frames. A frame is voiced
 * when it is at most 30 dB below the loudest frame and its best correlation is at least 0.6; of the lags within 10 %
 * of the best correlation the shortest wins, so a period's multiple (an octave too low) is not taken. A measurement
 * for benches and tests — is a lowered voice really lower, by how much — not a pitch tracker for editing.
 */
object Pitch {
    const val MIN_HZ = 60.0
    const val MAX_HZ = 400.0
    private const val MIN_VOICED = 5

    /** Below this a 40 ms frame has too few samples to find a voice's period in (at 0 it has none). */
    private const val MIN_RATE = 1_000

    /** Median F0 in Hz of mono [samples] (any scale) at [rate] Hz; null when fewer than five frames are voiced or the rate is too low to measure. */
    fun medianF0(samples: FloatArray, rate: Int): Double? {
        if (rate < MIN_RATE) return null
        val frame = rate * 40 / 1000
        val hop = frame / 2
        if (samples.size < frame) return null
        val minLag = (rate / MAX_HZ).toInt().coerceAtLeast(2)
        val maxLag = (rate / MIN_HZ).toInt().coerceAtMost(frame - 2)
        val starts = (0..samples.size - frame step hop).toList()
        val rms = starts.map { s -> sqrt((s until s + frame).sumOf { (samples[it] * samples[it]).toDouble() } / frame) }
        val loudest = rms.maxOrNull()?.takeIf { it > 0.0 } ?: return null
        val f0 = mutableListOf<Double>()
        starts.forEachIndexed { k, s ->
            if (20 * log10(rms[k] / loudest) < -30.0) return@forEachIndexed
            val r = DoubleArray(maxLag + 2)
            for (lag in minLag..maxLag + 1) {
                var xy = 0.0; var xx = 0.0; var yy = 0.0
                for (i in s until s + frame - lag) {
                    val a = samples[i].toDouble(); val b = samples[i + lag].toDouble()
                    xy += a * b; xx += a * a; yy += b * b
                }
                r[lag] = if (xx > 0 && yy > 0) xy / sqrt(xx * yy) else 0.0
            }
            val best = (minLag..maxLag).maxByOrNull { r[it] } ?: return@forEachIndexed
            if (r[best] < 0.6) return@forEachIndexed
            // The shortest lag at a local peak within 10 % of the best: the fundamental, not a multiple of its period.
            val lag = (minLag..maxLag).firstOrNull { it > minLag && r[it] >= 0.9 * r[best] && r[it] >= r[it - 1] && r[it] >= r[it + 1] } ?: best
            val (a, b, c) = Triple(r[lag - 1], r[lag], r[lag + 1])
            val den = a - 2 * b + c
            val shift = if (den != 0.0) ((a - c) / (2 * den)).coerceIn(-0.5, 0.5) else 0.0
            f0 += rate / (lag + shift)
        }
        if (f0.size < MIN_VOICED) return null
        val sorted = f0.sorted()
        return if (sorted.size % 2 == 1) sorted[sorted.size / 2] else (sorted[sorted.size / 2 - 1] + sorted[sorted.size / 2]) / 2
    }
}
