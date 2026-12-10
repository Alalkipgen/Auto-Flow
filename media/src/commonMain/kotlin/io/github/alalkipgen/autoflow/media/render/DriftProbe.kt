package io.github.alalkipgen.autoflow.media.render

import io.github.alalkipgen.autoflow.media.audio.SpanPcm
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Drift probes: the Sync check inside a video, not only at its ends. A picture that slips by part of a frame per cut
 * can still end on time, so four points are checked — the cuts nearest 25 / 50 / 75 / 100 % of a render, or 2 s of
 * a dub's original sound at the same points.
 *
 * Picture: the frame the plan shows one frame after the cut (made by the export compiler itself, as Exact Frame) is
 * looked for among the output's frames ±[REACH] around it, all as [W]×[H] gray; the best match gives the drift.
 * Sound: the output's sound is cross-correlated with the source's own sound. A weak match (a still picture, a muted
 * original) says nothing — never a failure.
 */
object DriftProbe {
    const val W = 64
    const val H = 36
    /** Frames looked at on each side of the planned one. */
    const val REACH = 6
    val POINTS = listOf(0.25, 0.5, 0.75, 1.0)
    /** A match without a cut must be at least this much closer than any other frame; never further than [FAR] (0–255 gray). */
    private const val GAP = 1.0
    private const val FAR = 24.0
    /** Sound: 4 kHz mono, 2 s windows, lags up to ±0.3 s, a match needs a correlation of at least [MIN_CORR]. */
    const val RATE = 4_000
    const val WINDOW_MS = 2_000L
    const val MAX_LAG_MS = 300
    private const val MIN_CORR = 0.3

    /** The clips (never the first) whose starts are nearest each point of [graph], each once. */
    fun clips(graph: RenderGraph): List<Int> {
        if (graph.clips.size < 2) return emptyList()
        val starts = RenderCompiler.starts(graph)
        val total = graph.durationMs
        return POINTS.map { p -> (1 until graph.clips.size).minBy { abs(starts[it] - p * total) } }.distinct()
    }

    /** The output frame the plan shows one frame after clip [k]'s cut. */
    fun frame(graph: RenderGraph, k: Int): Long = RenderCompiler.frameAt(RenderCompiler.starts(graph)[k], graph.output.fps) + 1

    /** The first output frame of the strip looked at for planned frame [n]; [n] is at index `n − stripFrom(n)`. */
    fun stripFrom(n: Long): Long = maxOf(0, n - REACH)

    /** The time to ask Exact Frame for output frame [n]: inside the frame, never on the edge before it. */
    fun frameMs(n: Long, fps: Int): Long = (n * 1000 + fps - 1) / fps

    /** Compiled export args → the planned frame at [seekMs] as one [W]×[H] gray raw frame in [file]. */
    fun plannedArgs(compiledArgs: List<String>, seekMs: Long, file: String): List<String> {
        val fc = compiledArgs.indexOf("-filter_complex")
        require(fc > 0 && fc + 1 < compiledArgs.size) { "not a compiled render" }
        val graph = compiledArgs[fc + 1].let { if ("[aout]" in it) "$it;[aout]anullsink" else it } + ";[vout]$SMALL[probe]"
        return compiledArgs.subList(0, fc) + listOf("-filter_complex", graph, "-map", "[probe]", "-an",
            "-ss", RenderCompiler.sec(seekMs), "-frames:v", "1", "-f", "rawvideo", "-y", file)
    }

    /** Output frames [from] … [from] + [count] − 1 of [video] at [fps], as [W]×[H] gray raw frames in [file]. */
    fun stripArgs(video: String, from: Long, count: Int, fps: Int, file: String): List<String> =
        listOf("-hide_banner", "-y", "-nostdin", "-ss", RenderCompiler.sec(maxOf(0, from) * 1000 / fps), "-i", video, "-an",
            "-vf", SMALL, "-frames:v", "$count", "-f", "rawvideo", file)

    private const val SMALL = "scale=$W:$H:flags=area,format=gray"

    /** Mean absolute difference of the [W]×[H] frame at [a] in [x] and the one at [b] in [y]. */
    fun mad(x: ByteArray, a: Int, y: ByteArray, b: Int): Double {
        var sum = 0L
        for (i in 0 until W * H) sum += abs((x[a + i].toInt() and 0xff) - (y[b + i].toInt() and 0xff))
        return sum.toDouble() / (W * H)
    }

    /**
     * Index of [planned] in [strip] (frames of [W]×[H]); null when no frame is clearly the one. First the cut: one
     * jump between neighbours far larger than any other, with the frame after it like the planned one (the frame
     * after a cut); else the one frame clearly nearest the planned one (a picture that moves).
     */
    fun match(planned: ByteArray, strip: ByteArray): Int? {
        val n = W * H
        val count = strip.size / n
        if (planned.size < n || count < 3) return null
        val d = DoubleArray(count) { mad(planned, 0, strip, it * n) }
        val jumps = (1 until count).map { it to mad(strip, (it - 1) * n, strip, it * n) }.sortedByDescending { it.second }
        val (cut, jump) = jumps[0]
        // The planned frame is one after the cut.
        if (jump >= CUT && jump >= CUT_RATIO * jumps[1].second && cut + 1 < count && d[cut + 1] <= FAR && d[cut + 1] < d[cut - 1]) {
            return cut + 1
        }
        val best = d.indices.minBy { d[it] }
        val next = d.indices.filter { it != best }.minOf { d[it] }
        return best.takeIf { d[best] <= FAR && next - d[best] >= GAP }
    }

    private const val CUT = 8.0
    private const val CUT_RATIO = 3.0

    /** Sound windows: the start of the 2 s at each point of a [totalMs] video. */
    fun windows(totalMs: Long): List<Long> =
        if (totalMs < WINDOW_MS + MAX_LAG_MS) emptyList() else POINTS.map { p -> ((totalMs * p).toLong() - WINDOW_MS).coerceIn(0, totalMs - WINDOW_MS) }.distinct()

    /** [video]'s sound from [fromMs] for a window as 4 kHz mono s16le in [file] ([leadMs]: its sound alignment). */
    fun soundArgs(video: String, fromMs: Long, file: String, leadMs: Long = 0): List<String> =
        SpanPcm.args(video, file, fromMs, fromMs + WINDOW_MS, RATE, leadMs)

    /** 16-bit little-endian samples. */
    fun samples(bytes: ByteArray): FloatArray =
        FloatArray(bytes.size / 2) { i -> ((bytes[2 * i].toInt() and 0xff) or (bytes[2 * i + 1].toInt() shl 8)).toShort() / 32768f }

    /** How many ms [out] is late (+) or early (−) against [src] (same rate); null when they do not match. */
    fun lagMs(src: FloatArray, out: FloatArray, rate: Int = RATE, maxLagMs: Int = MAX_LAG_MS): Long? {
        val maxLag = maxLagMs * rate / 1000
        val n = minOf(src.size, out.size)
        if (n <= 2 * maxLag) return null
        var bestLag = 0
        var bestCorr = -1.0
        for (lag in -maxLag..maxLag) {
            var sum = 0.0; var a2 = 0.0; var b2 = 0.0
            val from = maxOf(0, -lag)
            val to = minOf(n, n - lag)
            for (i in from until to) {
                val a = src[i].toDouble(); val b = out[i + lag].toDouble()
                sum += a * b; a2 += a * a; b2 += b * b
            }
            val c = if (a2 > 0 && b2 > 0) sum / sqrt(a2 * b2) else 0.0
            if (c > bestCorr) { bestCorr = c; bestLag = lag }
        }
        return if (bestCorr < MIN_CORR) null else bestLag * 1000L / rate
    }
}
