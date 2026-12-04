package io.github.alalkipgen.autoflow.core.ondevice

/**
 * Only the Silero VAD on the device (F5 U-3): where speech is in a stretch of sound — no recognizer is loaded. The same
 * on Android, Windows and Linux (`:platform`'s `SherpaSpeech` with no ASR files).
 */
interface OnDeviceVad {
    /** The stretches (start, end sample) of speech in [samples], mono 16-bit at [OnDeviceSpeech.RATE]. */
    suspend fun stretches(samples: ShortArray): List<Pair<Int, Int>>

    fun close()
}

/**
 * How much of a film is speech (F5 U-3, D-220), to suggest Watch — never to run it: the VAD hears [SPANS] spans of
 * [SPAN_MS] spread over the film (the whole film when it is shorter), and a film where under [LITTLE] of what it heard
 * is speech has little for the subtitle-and-scene script to go on. [LITTLE] is a written hypothesis, not a measured
 * bar (checked in the F7 QA session). A film with no sound is 0 % with no VAD at all.
 */
object SpeechShare {
    const val SPANS = 6
    const val SPAN_MS = 60_000L
    const val LITTLE = 0.25

    /** The spans (from, to ms) to hear: centred on equal parts of the film, or the whole film in [spanMs] pieces when it is short. */
    fun spans(durationMs: Long, n: Int = SPANS, spanMs: Long = SPAN_MS): List<Pair<Long, Long>> {
        if (durationMs <= 0 || n <= 0 || spanMs <= 0) return emptyList()
        if (durationMs <= n * spanMs) return (0 until durationMs step spanMs).map { it to minOf(it + spanMs, durationMs) }
        return (0 until n).map { i ->
            val centre = durationMs * (2 * i + 1) / (2 * n)
            val from = (centre - spanMs / 2).coerceIn(0, durationMs - spanMs)
            from to from + spanMs
        }
    }

    /** The share of [samples] samples inside [stretches] (overlaps counted once, clipped to the sound). */
    fun share(stretches: List<Pair<Int, Int>>, samples: Int): Double {
        if (samples <= 0) return 0.0
        var covered = 0L
        var end = 0
        for ((a, b) in stretches.map { it.first.coerceIn(0, samples) to it.second.coerceIn(0, samples) }.sortedBy { it.first }) {
            val from = maxOf(a, end)
            if (b > from) { covered += b - from; end = b }
        }
        return covered.toDouble() / samples
    }

    /** Speech heard over all spans, given as (speech samples, all samples) each. */
    fun total(parts: List<Pair<Long, Long>>): Double {
        val all = parts.sumOf { it.second.coerceAtLeast(0) }
        return if (all <= 0) 0.0 else parts.sumOf { it.first.coerceAtLeast(0) }.toDouble() / all
    }

    fun little(share: Double): Boolean = share < LITTLE
}
