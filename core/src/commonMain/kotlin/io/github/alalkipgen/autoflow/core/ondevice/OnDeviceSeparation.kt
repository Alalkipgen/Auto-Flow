package io.github.alalkipgen.autoflow.core.ondevice

/**
 * On-device vocal separation (Phase 15 F3d, G-SEP; criteria in `docs/perf/separation.md`): stereo sound at
 * [SAMPLE_RATE] → the voices and the rest (music and effects). An engine holds one window of some tens of seconds;
 * [SeparationWindows] walks a whole film through it. Shared Kotlin; the engine is `:platform` `SherpaSeparation`.
 */
interface OnDeviceSeparation {
    /** One window: [left] and [right] (the same length, −1 … 1) → its stems, each as long as the input. */
    suspend fun separate(left: FloatArray, right: FloatArray): Stems

    companion object {
        const val SAMPLE_RATE = 44_100
    }
}

class Stems(val voiceLeft: FloatArray, val voiceRight: FloatArray, val musicLeft: FloatArray, val musicRight: FloatArray) {
    val size: Int get() = musicLeft.size

    /** Frames [from] until [to] of every stem. */
    fun slice(from: Int, to: Int) = Stems(voiceLeft.copyOfRange(from, to), voiceRight.copyOfRange(from, to), musicLeft.copyOfRange(from, to), musicRight.copyOfRange(from, to))
}

/**
 * A film through a separation engine one window at a time, so memory stays flat for any length: each window is its kept
 * middle ([KEEP]) with [MARGIN] of sound each side (silence beyond the film's ends), and only the middle is kept — the
 * engine's spectrogram is wrong for the first and last few thousand samples of what it is given, so no join and neither
 * end of the film ever comes from a window's edge.
 */
object SeparationWindows {
    const val KEEP = 30 * OnDeviceSeparation.SAMPLE_RATE
    const val MARGIN = 2 * OnDeviceSeparation.SAMPLE_RATE

    /** A window over frames [from] until [to] (may reach outside the film) keeping [keepFrom] until [keepTo]. */
    data class Window(val from: Long, val to: Long, val keepFrom: Long, val keepTo: Long)

    /** The windows over [total] frames; their kept middles cover 0 until [total] once, in order. */
    fun of(total: Long, keep: Int = KEEP, margin: Int = MARGIN): List<Window> {
        require(keep > 0 && margin >= 0)
        return (0 until total step keep.toLong()).map { s -> val e = minOf(s + keep, total); Window(s - margin, e + margin, s, e) }
    }

    /**
     * Separates [total] frames: [read] gives frames from … from + count (always inside the film) as left / right; each
     * window's kept stems go to [write] in order; [progress] gets 0 … 1 after each window.
     */
    suspend fun run(
        engine: OnDeviceSeparation,
        total: Long,
        read: (from: Long, count: Int) -> Pair<FloatArray, FloatArray>,
        write: (Stems) -> Unit,
        progress: (Double) -> Unit = {},
        keep: Int = KEEP,
        margin: Int = MARGIN,
    ) {
        val windows = of(total, keep, margin)
        windows.forEachIndexed { i, w ->
            write(window(engine, w, total, read))
            progress((i + 1).toDouble() / windows.size)
        }
    }

    /** One window [w] of a [total]-frame film through [engine]: its kept middle's stems. */
    suspend fun window(engine: OnDeviceSeparation, w: Window, total: Long, read: (from: Long, count: Int) -> Pair<FloatArray, FloatArray>): Stems {
        val n = (w.to - w.from).toInt()
        val left = FloatArray(n)
        val right = FloatArray(n)
        val lo = maxOf(w.from, 0L)
        val hi = minOf(w.to, total)
        val (l, r) = read(lo, (hi - lo).toInt())
        l.copyInto(left, (lo - w.from).toInt())
        r.copyInto(right, (lo - w.from).toInt())
        val stems = engine.separate(left, right)
        check(stems.size == n) { "the engine gave ${stems.size} frames for $n" }
        return stems.slice((w.keepFrom - w.from).toInt(), (w.keepTo - w.from).toInt())
    }
}
