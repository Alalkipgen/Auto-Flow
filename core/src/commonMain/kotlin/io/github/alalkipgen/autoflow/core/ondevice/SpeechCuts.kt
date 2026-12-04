package io.github.alalkipgen.autoflow.core.ondevice

import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Where on-device speech is cut and read (Phase 15 F3c, tuned on FLEURS dev — `docs/perf/on-device-asr.md`):
 * the voice-activity model hears a level-matched copy of the sound ([vadGain]), and SenseVoice reads each stretch it
 * finds from the original sound with [VadTuning.padMs] around it ([cuts]) — read straight off the VAD's edges, soft
 * first words were lost. Pure arithmetic on sample indexes, so the same on every platform.
 */
object SpeechCuts {
    /** One stretch: the VAD's own edges, what SenseVoice reads, and where the line starts (sample indexes). */
    data class Cut(val vadStart: Int, val vadEnd: Int, val readStart: Int, val readEnd: Int, val lineStart: Int)

    private const val FRAME = 160 // 10 ms at 16 kHz

    /**
     * The gain the VAD hears the sound at: its loud frames (the 95th percentile of 10 ms loudness) brought to
     * [VadTuning.levelDb], never quieter than as given and at most [VadTuning.maxGainDb] louder. 1 for silence.
     */
    fun vadGain(samples: ShortArray, tuning: VadTuning = VadTuning()): Float {
        val frames = samples.size / FRAME
        if (frames == 0) return 1f
        val rms = DoubleArray(frames) { f ->
            var sum = 0.0
            for (k in f * FRAME until (f + 1) * FRAME) { val x = samples[k] / 32768.0; sum += x * x }
            sqrt(sum / FRAME)
        }
        rms.sort()
        val loud = rms[(frames * 0.95).toInt().coerceAtMost(frames - 1)]
        if (loud <= 1e-6) return 1f
        val want = 10.0.pow(tuning.levelDb / 20.0) / loud
        return want.coerceIn(1.0, 10.0.pow(tuning.maxGainDb / 20.0)).toFloat()
    }

    /**
     * [stretches] (start, end) from the VAD, in order, over [total] samples at [rate] Hz → what to read: each padded by
     * [VadTuning.padMs] on both sides but never past halfway to its neighbour; the line starts [VadTuning.leadMs]
     * before the VAD's start, never before the sound or the previous stretch's end.
     */
    fun cuts(stretches: List<Pair<Int, Int>>, total: Int, rate: Int, tuning: VadTuning = VadTuning()): List<Cut> {
        val pad = tuning.padMs * rate / 1000
        val lead = tuning.leadMs * rate / 1000
        return stretches.mapIndexed { i, (start, end) ->
            val prevEnd = if (i == 0) 0 else stretches[i - 1].second
            val nextStart = if (i == stretches.lastIndex) total else stretches[i + 1].first
            val lo = if (i == 0) 0 else (prevEnd + start) / 2
            val hi = if (i == stretches.lastIndex) total else (end + nextStart) / 2
            Cut(start, end, maxOf(lo, start - pad), minOf(hi, end + pad), maxOf(prevEnd, start - lead).coerceAtLeast(0))
        }
    }
}
