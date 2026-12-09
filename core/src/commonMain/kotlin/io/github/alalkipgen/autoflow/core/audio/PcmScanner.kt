package io.github.alalkipgen.autoflow.core.audio

import kotlin.math.abs

/**
 * Clipping and the last frame from mono 16-bit little-endian PCM, fed in chunks of any size so a long
 * export never has to sit in memory at once. A clipped run = at least [minRun] samples in a row at |x| ≥ [level]
 * (full scale = 1.0) on the same side of zero; a run that goes on across chunks counts once.
 */
class PcmScanner(private val sampleRate: Int = 48_000, private val level: Double = 0.999, private val minRun: Int = 3,
    private val frameMs: Int = 20) {
    var clippedRuns: Int = 0
        private set
    var samples: Long = 0
        private set
    private var run = 0
    private var runSign = 0
    private var odd: Int? = null
    private val frame = IntArray((sampleRate * frameMs / 1000).coerceAtLeast(1))
    private var framePos = 0

    /** [bytes] from [from] until [to]: 16-bit little-endian samples (a sample may span two feeds). */
    fun feed(bytes: ByteArray, from: Int = 0, to: Int = bytes.size) {
        require(from in 0..to && to <= bytes.size) { "bad range $from until $to of ${bytes.size} bytes" }
        var i = from
        odd?.let { low -> if (i < to) { sample(low or (bytes[i].toInt() shl 8)); i++; odd = null } }
        while (i + 1 < to) {
            sample((bytes[i].toInt() and 0xFF) or (bytes[i + 1].toInt() shl 8))
            i += 2
        }
        if (i < to) odd = bytes[i].toInt() and 0xFF
    }

    private fun sample(s: Int) {
        val signed = s.toShort().toInt()
        val v = abs(signed)
        samples++
        val sign = if (signed < 0) -1 else 1
        if (v / FULL >= level) {
            run = if (sign == runSign) run + 1 else 1
            runSign = sign
            if (run == minRun) clippedRuns++
        } else { run = 0; runSign = 0 }
        frame[framePos] = v
        framePos = (framePos + 1) % frame.size
    }

    val durationSec: Double get() = samples.toDouble() / sampleRate

    /** The loudest sample of the last [frameMs] is above [signalDb] dBFS (the end still has sound). */
    fun endsInSignal(signalDb: Double = -40.0): Boolean {
        if (samples == 0L) return false
        val n = minOf(samples, frame.size.toLong()).toInt()
        val peak = (0 until n).maxOf { frame[(framePos - 1 - it + frame.size) % frame.size] } / FULL
        return peak > 0 && 20 * kotlin.math.log10(peak) > signalDb
    }

    private companion object { const val FULL = 32768.0 }
}
