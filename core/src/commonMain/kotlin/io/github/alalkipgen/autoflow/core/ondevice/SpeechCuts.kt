package io.github.alalkipgen.autoflow.core.ondevice

import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Where on-device speech is cut and read (tuned on FLEURS dev — `docs/perf/on-device-asr.md`):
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
     * [stretches] (start, end) from the VAD over [total] samples at [rate] Hz → what to read: each padded by
     * [VadTuning.padMs] on both sides but never past halfway to its neighbour; the line starts [VadTuning.leadMs]
     * before the VAD's start, never before the sound or the previous stretch's end. Stretches out of order, overlapping,
     * empty or past the sound are first sorted, joined and clipped to it, so a cut never reads backwards.
     */
    fun cuts(stretches: List<Pair<Int, Int>>, total: Int, rate: Int, tuning: VadTuning = VadTuning()): List<Cut> {
        val pad = tuning.padMs * rate / 1000
        val lead = tuning.leadMs * rate / 1000
        val stretches = tidy(stretches, total)
        return stretches.mapIndexed { i, (start, end) ->
            val prevEnd = if (i == 0) 0 else stretches[i - 1].second
            val nextStart = if (i == stretches.lastIndex) total else stretches[i + 1].first
            val lo = if (i == 0) 0 else (prevEnd + start) / 2
            val hi = if (i == stretches.lastIndex) total else (end + nextStart) / 2
            Cut(start, end, maxOf(lo, start - pad), minOf(hi, end + pad), maxOf(prevEnd, start - lead).coerceAtLeast(0))
        }
    }

    /**
     * [line] when it lasts at most [maxMs] or has fewer than two tokens; else cut before a token that starts a word (any
     * token when none is marked with a leading space or `▁`) and starts within [maxMs] of the line: the last one after
     * a sentence end, else after a comma, else the one after the longest silence between tokens. The rest is split the
     * same way. Each part's text is its tokens joined; a part starts at its first token and ends where the next starts.
     */
    fun split(line: HeardLine, maxMs: Long): List<HeardLine> {
        val t = line.tokens
        if (line.endMs - line.startMs <= maxMs || t.size < 2) return listOf(line)
        val marked = t.any { it.text.startsWith(' ') || it.text.startsWith('\u2581') }
        val choices = (1 until t.size).filter { i ->
            (!marked || t[i].text.startsWith(' ') || t[i].text.startsWith('\u2581')) && t[i].startMs > line.startMs && t[i].startMs <= line.startMs + maxMs
        }
        if (choices.isEmpty()) return listOf(line)
        fun after(i: Int, marks: String) = t[i - 1].text.trimEnd().lastOrNull()?.let { it in marks } == true
        val k = choices.lastOrNull { after(it, SENTENCE_END) } ?: choices.lastOrNull { after(it, COMMA) }
            ?: choices.maxWith(compareBy<Int> { t[it].startMs - t[it - 1].startMs }.thenBy { it })
        fun text(from: Int, to: Int) = t.subList(from, to).joinToString("") { it.text }.replace('\u2581', ' ').trim()
        val head = HeardLine(line.startMs, t[k].startMs, text(0, k), line.lang, t.subList(0, k))
        val rest = HeardLine(t[k].startMs, line.endMs, text(k, t.size), line.lang, t.subList(k, t.size))
        return listOf(head) + split(rest, maxMs)
    }

    private const val SENTENCE_END = ".?!。？！။"
    private const val COMMA = ",;:、，；၊"

    /** [stretches] clipped to `0..total`, empty ones dropped, sorted, and overlapping or touching ones joined. */
    private fun tidy(stretches: List<Pair<Int, Int>>, total: Int): List<Pair<Int, Int>> {
        val out = mutableListOf<Pair<Int, Int>>()
        stretches.map { (s, e) -> s.coerceIn(0, maxOf(0, total)) to e.coerceIn(0, maxOf(0, total)) }.filter { it.second > it.first }
            .sortedBy { it.first }.forEach { s ->
                val last = out.lastOrNull()
                if (last != null && s.first <= last.second) out[out.lastIndex] = last.first to maxOf(last.second, s.second) else out += s
            }
        return out
    }
}
