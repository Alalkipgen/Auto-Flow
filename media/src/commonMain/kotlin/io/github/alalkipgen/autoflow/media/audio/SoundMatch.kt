package io.github.alalkipgen.autoflow.media.audio

import kotlin.math.abs
import kotlin.math.sqrt

/**
 * The copy check's sound test (docs/specs/vm-work.md, VM render): where a span of the package's aligned sound sits in
 * the same span of another copy's sound, read from their loudness envelopes in [HOP_MS] steps, and how alike they are.
 * Two encodes of one film keep the same envelope; another film of the same length does not.
 */
object SoundMatch {
    const val HOP_MS = 2

    /** At least this alike (0–1) for the same sound. */
    const val ALIKE = 0.6

    /** An envelope that varies less than this (of 32767) is silence: nothing to line up. */
    private const val SILENT = 30.0

    /** [ms] = how much later the copy has the span (negative = earlier); [score] = how alike (0–1). */
    data class Lag(val ms: Int, val score: Double)

    /**
     * [phone] is a span of the package's sound; [copy] the same span of the copy with [marginMs] more on each side.
     * Null when the phone's span is silent or [copy] is shorter than it.
     */
    fun lag(phone: ShortArray, copy: ShortArray, rate: Int, marginMs: Int): Lag? {
        val a = envelope(phone, rate)
        val b = envelope(copy, rate)
        if (a.isEmpty() || b.size < a.size) return null
        val mean = a.average()
        val ac = DoubleArray(a.size) { a[it] - mean }
        val aNorm = sqrt(ac.sumOf { it * it })
        if (aNorm < SILENT * sqrt(a.size.toDouble())) return null
        val margin = marginMs / HOP_MS
        var best = Lag(0, -1.0)
        for (k in 0..minOf(2 * margin, b.size - a.size)) {
            var bMean = 0.0
            for (i in a.indices) bMean += b[i + k]
            bMean /= a.size
            var dot = 0.0
            var bNorm = 0.0
            for (i in a.indices) {
                val d = b[i + k] - bMean
                dot += ac[i] * d
                bNorm += d * d
            }
            val score = if (bNorm > 0) dot / (aNorm * sqrt(bNorm)) else 0.0
            if (score > best.score) best = Lag((k - margin) * HOP_MS, score)
        }
        return best
    }

    /** The mean loudness of each [HOP_MS] step. */
    fun envelope(x: ShortArray, rate: Int): DoubleArray {
        val hop = maxOf(1, rate * HOP_MS / 1000)
        return DoubleArray(x.size / hop) { i ->
            var s = 0.0
            for (j in i * hop until (i + 1) * hop) s += abs(x[j].toInt())
            s / hop
        }
    }
}
