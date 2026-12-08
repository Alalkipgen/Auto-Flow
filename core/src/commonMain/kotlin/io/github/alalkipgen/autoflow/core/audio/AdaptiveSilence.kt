package io.github.alalkipgen.autoflow.core.audio

import io.github.alalkipgen.autoflow.core.config.ToolsConfig
import kotlin.math.log10

/**
 * Short-term level of mono 16-bit little-endian PCM: the RMS of every [frameMs] frame in dBFS
 * (digital silence = [SILENT_DB]), fed in chunks of any size like [PcmScanner]. A last frame counts when at least half full.
 */
class LevelMeter(sampleRate: Int, val frameMs: Int = 50) {
    private val frameSize = (sampleRate.toLong() * frameMs / 1000).toInt().coerceAtLeast(1)
    private var out = FloatArray(1024)
    private var frames = 0
    private var sum = 0.0
    private var n = 0
    private var odd: Int? = null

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
        val v = s.toShort() / FULL
        sum += v * v; n++
        if (n == frameSize) { add(db(sum / n)); sum = 0.0; n = 0 }
    }

    private fun add(level: Float) {
        if (frames == out.size) out = out.copyOf(out.size * 2)
        out[frames++] = level
    }

    /** The level of every frame so far, in order. */
    fun levels(): FloatArray = if (n * 2 >= frameSize) out.copyOf(frames + 1).also { it[frames] = db(sum / n) } else out.copyOf(frames)

    companion object {
        const val SILENT_DB = -120f
        private const val FULL = 32768.0
        fun db(meanSquare: Double): Float = if (meanSquare <= 0.0) SILENT_DB else maxOf(SILENT_DB, (10 * log10(meanSquare)).toFloat())
    }
}

/**
 * The adaptive pause finder: the noise floor is the `percentile`th percentile of the
 * short-term levels + `marginDb`, clamped to `floorMinDb … floorMaxDb`; a frame below it is silent. A silent stretch of
 * at least `minPauseMs` is a pause — always measured silence, so a cut inside one never lands on a sound. Between the
 * pauses is speech; a stretch shorter than `minSpeechMs` (a click, a breath) is not speech. Pure; [LevelMeter] makes the levels.
 */
object AdaptiveSilence {
    /** A stretch of the sound, ms. */
    data class Span(val startMs: Long, val endMs: Long)

    data class Found(val floorDb: Double, val pauses: List<Span>, val speech: List<Span>)

    /** The floor for [levels]; null when there are none. */
    fun floorDb(levels: FloatArray, c: ToolsConfig.Silence = ToolsConfig.Silence()): Double? {
        if (levels.isEmpty()) return null
        val sorted = levels.copyOf().also { it.sort() }
        val i = (c.percentile.coerceIn(0, 100) / 100.0 * (sorted.size - 1)).toInt()
        return (sorted[i] + c.marginDb).coerceIn(c.floorMinDb, c.floorMaxDb)
    }

    /** The pauses of [levels] ([frameMs] each): stretches below [floorDb] of at least [minPauseMs]. */
    fun pauses(levels: FloatArray, frameMs: Int, floorDb: Double, minPauseMs: Long): List<Span> {
        val out = mutableListOf<Span>()
        var i = 0
        while (i < levels.size) {
            if (levels[i] >= floorDb) { i++; continue }
            val start = i
            while (i < levels.size && levels[i] < floorDb) i++
            if ((i - start).toLong() * frameMs >= minPauseMs) out += Span(start.toLong() * frameMs, i.toLong() * frameMs)
        }
        return out
    }

    /** What lies between the [pauses] of `[0, totalMs)`, without stretches shorter than [minSpeechMs]. */
    fun speech(totalMs: Long, pauses: List<Span>, minSpeechMs: Long): List<Span> {
        val out = mutableListOf<Span>()
        var at = 0L
        for (p in pauses + Span(totalMs, totalMs)) {
            if (p.startMs - at >= minSpeechMs && p.startMs > at) out += Span(at, p.startMs)
            at = maxOf(at, p.endMs)
        }
        return out
    }

    fun find(levels: FloatArray, frameMs: Int, c: ToolsConfig.Silence = ToolsConfig.Silence()): Found? = floorDb(levels, c)?.let { floor ->
        val pauses = pauses(levels, frameMs, floor, c.minPauseMs)
        Found(floor, pauses, speech(levels.size.toLong() * frameMs, pauses, c.minSpeechMs))
    }
}
