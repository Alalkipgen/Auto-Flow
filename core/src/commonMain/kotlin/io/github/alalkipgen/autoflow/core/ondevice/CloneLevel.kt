package io.github.alalkipgen.autoflow.core.ondevice

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.tan

/**
 * A cloned voice's take, levelled as its gate levelled them (docs/perf/voice-clone.md): the model's own takes peak near
 * 0 dBFS, vary by up to 4 LU and may stop on the last sample. Each take goes to one loudness per voice — the reference
 * clip's, kept within [MIN_LUFS] … [MAX_LUFS] — is limited to [LIMIT_DB] sample peak and ends with [TAIL_SEC] of silence.
 * Loudness is ITU-R BS.1770 (K-weighting, 400 ms blocks every 100 ms, gated at −70 LUFS and 10 LU under the mean).
 */
object CloneLevel {
    const val MIN_LUFS = -20.0
    const val MAX_LUFS = -14.0
    const val LIMIT_DB = -2.5
    const val TAIL_SEC = 0.15

    /** The voice's loudness: the reference clip's, kept within [MIN_LUFS] … [MAX_LUFS]; the middle when it is silent. */
    fun target(reference: FloatArray, rate: Int): Double = (lufs(reference, rate) ?: ((MIN_LUFS + MAX_LUFS) / 2)).coerceIn(MIN_LUFS, MAX_LUFS)

    /** [samples] (mono, −1 … 1) at [targetLufs], under the limit, with the silent tail. */
    fun level(samples: FloatArray, rate: Int, targetLufs: Double): FloatArray {
        val gainDb = lufs(samples, rate)?.let { targetLufs - it } ?: 0.0
        val gain = 10.0.pow(gainDb / 20).toFloat()
        val limit = 10.0.pow(LIMIT_DB / 20).toFloat()
        val n = samples.size
        // Per sample, the gain that keeps it under the limit; the lowest within the next millisecond is taken at once
        // (look-ahead), and the gain comes back up over 50 ms.
        val need = FloatArray(n) { val v = abs(samples[it] * gain); if (v > limit) limit / v else 1f }
        val ahead = maxOf(1, rate / 1000)
        val release = exp(-1.0 / (rate * 0.05)).toFloat()
        val out = FloatArray(n + (rate * TAIL_SEC).toInt())
        var g = 1f
        val window = ArrayDeque<Int>()
        var next = 0
        for (i in 0 until n) {
            while (next < n && next <= i + ahead) {
                while (window.isNotEmpty() && need[window.last()] >= need[next]) window.removeLast()
                window.addLast(next++)
            }
            while (window.first() < i) window.removeFirst()
            g = minOf(need[window.first()], 1f - (1f - g) * release)
            out[i] = samples[i] * gain * g
        }
        return out
    }

    /** Integrated loudness of [samples] (mono) in LUFS; null when every block is under −70 LUFS or there is no sound. */
    fun lufs(samples: FloatArray, rate: Int): Double? {
        if (samples.isEmpty() || rate <= 0) return null
        val k = kWeighted(samples, rate)
        val block = (rate * 0.4).toInt().coerceAtMost(k.size)
        val hop = maxOf(1, (rate * 0.1).toInt())
        val powers = ArrayList<Double>()
        var start = 0
        while (start + block <= k.size) {
            var sum = 0.0
            for (i in start until start + block) sum += k[i] * k[i]
            powers += sum / block
            start += hop
        }
        fun loud(p: Double) = -0.691 + 10 * log10(p)
        val absolute = powers.filter { it > 0 && loud(it) > -70.0 }
        if (absolute.isEmpty()) return null
        val relative = loud(absolute.average()) - 10.0
        val gated = absolute.filter { loud(it) > relative }
        return loud((gated.ifEmpty { absolute }).average())
    }

    /** BS.1770's two K-weighting stages (a high shelf, then a high pass), designed for [rate]. */
    private fun kWeighted(x: FloatArray, rate: Int): DoubleArray {
        val shelf = run {
            val f0 = 1681.974450955533; val gDb = 3.999843853973347; val q = 0.7071752369554196
            val k = tan(PI * f0 / rate); val vh = 10.0.pow(gDb / 20); val vb = vh.pow(0.4996667741545416)
            val a0 = 1 + k / q + k * k
            doubleArrayOf((vh + vb * k / q + k * k) / a0, 2 * (k * k - vh) / a0, (vh - vb * k / q + k * k) / a0, 2 * (k * k - 1) / a0, (1 - k / q + k * k) / a0)
        }
        val pass = run {
            val f0 = 38.13547087602444; val q = 0.5003270373238773
            val k = tan(PI * f0 / rate); val a0 = 1 + k / q + k * k
            doubleArrayOf(1.0, -2.0, 1.0, 2 * (k * k - 1) / a0, (1 - k / q + k * k) / a0)
        }
        return biquad(biquad(DoubleArray(x.size) { x[it].toDouble() }, shelf), pass)
    }

    private fun biquad(x: DoubleArray, c: DoubleArray): DoubleArray {
        val y = DoubleArray(x.size)
        var x1 = 0.0; var x2 = 0.0; var y1 = 0.0; var y2 = 0.0
        for (i in x.indices) {
            val o = c[0] * x[i] + c[1] * x1 + c[2] * x2 - c[3] * y1 - c[4] * y2
            x2 = x1; x1 = x[i]; y2 = y1; y1 = o; y[i] = o
        }
        return y
    }
}
