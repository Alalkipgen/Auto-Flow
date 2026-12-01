package io.github.alalkipgen.autoflow.media.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.tan

/**
 * Integrated loudness (ITU-R BS.1770-4, the measure `loudnorm` / EBU R128 use) of mono PCM, in LUFS (P12-6, D-170):
 * K-weighting (the shelf and high-pass biquads, made for any sample rate), mean square in 400 ms blocks every 100 ms,
 * then the −70 LUFS absolute and −10 LU relative gates. A take shorter than one block is one block. Null = silence.
 */
object Loudness {
    fun integrated(wav: PcmWav): Double? = integrated(wav.samples, wav.rate)

    /** The largest sample, 0–1 (what a gain may not push past full scale). */
    fun peak(wav: PcmWav): Double = wav.samples.maxOfOrNull { abs(it) }?.toDouble() ?: 0.0

    fun integrated(samples: FloatArray, rate: Int): Double? {
        if (rate <= 0 || samples.isEmpty()) return null
        val k = kWeighted(samples, rate)
        val sq = DoubleArray(k.size + 1)
        for (i in k.indices) sq[i + 1] = sq[i] + k[i] * k[i]
        val block = (rate * 4 / 10).coerceAtLeast(1)
        val step = (rate / 10).coerceAtLeast(1)
        val powers = if (k.size <= block) listOf(sq[k.size] / k.size)
            else generateSequence(0) { it + step }.takeWhile { it + block <= k.size }.map { (sq[it + block] - sq[it]) / block }.toList()
        val loud = powers.filter { lufs(it) > ABSOLUTE_GATE }
        if (loud.isEmpty()) return null
        val relative = lufs(loud.average()) - RELATIVE_GATE
        return lufs(loud.filter { lufs(it) > relative }.ifEmpty { loud }.average())
    }

    const val ABSOLUTE_GATE = -70.0
    const val RELATIVE_GATE = 10.0

    private fun lufs(power: Double): Double = if (power <= 0) Double.NEGATIVE_INFINITY else -0.691 + 10 * log10(power)

    /** The K-weighting filter (BS.1770 stage 1 high shelf, stage 2 high-pass), coefficients from their analog design. */
    internal fun kWeighted(x: FloatArray, rate: Int): DoubleArray {
        val fs = rate.toDouble()
        // Stage 1: +4 dB high shelf around 1.7 kHz.
        var kk = tan(PI * 1681.974450955533 / fs)
        val q1 = 0.7071752369554196
        val vh = 10.0.pow(3.999843853973347 / 20)
        val vb = vh.pow(0.4996667741545416)
        var a0 = 1 + kk / q1 + kk * kk
        val s1 = doubleArrayOf((vh + vb * kk / q1 + kk * kk) / a0, 2 * (kk * kk - vh) / a0, (vh - vb * kk / q1 + kk * kk) / a0,
            2 * (kk * kk - 1) / a0, (1 - kk / q1 + kk * kk) / a0)
        // Stage 2: the RLB high-pass at 38 Hz.
        kk = tan(PI * 38.13547087602444 / fs)
        val q2 = 0.5003270373238773
        a0 = 1 + kk / q2 + kk * kk
        val s2 = doubleArrayOf(1.0, -2.0, 1.0, 2 * (kk * kk - 1) / a0, (1 - kk / q2 + kk * kk) / a0)
        return biquad(biquad(DoubleArray(x.size) { x[it].toDouble() }, s1), s2)
    }

    /** Direct form I: [c] = b0, b1, b2, a1, a2 (a0 = 1). */
    private fun biquad(x: DoubleArray, c: DoubleArray): DoubleArray {
        val y = DoubleArray(x.size)
        var x1 = 0.0; var x2 = 0.0; var y1 = 0.0; var y2 = 0.0
        for (i in x.indices) {
            val v = c[0] * x[i] + c[1] * x1 + c[2] * x2 - c[3] * y1 - c[4] * y2
            x2 = x1; x1 = x[i]; y2 = y1; y1 = v; y[i] = v
        }
        return y
    }
}
