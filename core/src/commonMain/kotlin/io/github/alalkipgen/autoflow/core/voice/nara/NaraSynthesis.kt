package io.github.alalkipgen.autoflow.core.voice.nara

import io.github.alalkipgen.autoflow.core.ondevice.SpokenAudio
import io.github.alalkipgen.autoflow.core.text.TimedWord
import kotlin.coroutines.coroutineContext
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.ensureActive

/** What the encoder gives for one passage: per token its duration (frames), prosody and text features (channel-major). */
class NaraEncoded(val durations: LongArray, val prosody: FloatArray, val text: FloatArray)

/** The two graphs of a Nara Mini voice; `:platform` runs them on the shared ONNX Runtime. */
interface NaraGraphs : AutoCloseable {
    /** [tokens] (with the start and end pad) and [style] → durations, prosody [PROSODY] × n and text [TEXT] × n. */
    fun encode(tokens: LongArray, style: FloatArray): NaraEncoded

    /** Prosody [PROSODY] × frames and text [TEXT] × frames (repeated by the durations) → the sound. */
    fun decode(prosody: FloatArray, text: FloatArray, frames: Int, style: FloatArray): FloatArray
}

/**
 * A Nara Mini voice's `voice.json`: the phoneme characters' ids, and the style vectors with the passage length
 * (phonemes) each was made for.
 */
class NaraVoiceMeta(val vocab: Map<Int, Long>, val centers: List<Int>, val styles: List<FloatArray>, val sampleRate: Int = NaraSynthesis.RATE) {
    /** The style made for the length nearest to [phonemes] (the first on a tie, as numpy's argmin). */
    fun style(phonemes: Int): FloatArray = styles[centers.indices.minBy { abs(centers[it] - phonemes) }]
}

/**
 * Text → sound with Nara Mini, as its `synthesize.py` does: number reading and passages ([NaraFrontend]); per passage
 * the phoneme ids between two pads, the encoder, the features repeated by the durations on the host, the decoder; 0.2 s
 * of silence between passages. The durations also give each word's time (25 ms a frame), so takes carry exact word times.
 *
 * Two host-side settings from the gate's fix round: the start pad's frames are capped at [leadFrames] (the encoder
 * gives it 0.45–0.65 s of silence), and [speed] divides the durations: their running total is divided and rounded, so
 * a phoneme of 1–4 frames still moves (rounding each one alone would leave most of them as they were).
 */
class NaraSynthesis(private val graphs: NaraGraphs, private val meta: NaraVoiceMeta, private val frontend: NaraFrontend, private val leadFrames: Int = LEAD_FRAMES) {
    suspend fun speak(text: String, speed: Double = 1.0): SpokenAudio {
        require(speed in 0.5..2.0) { "speed $speed is outside 0.5 … 2.0" }
        val chunks = mutableListOf<FloatArray>()
        val words = mutableListOf<TimedWord>()
        var at = 0L
        for (passage in fit(frontend.passages(text))) {
            coroutineContext.ensureActive()
            val (sound, timed) = speakPassage(passage, speed) ?: continue
            if (chunks.isNotEmpty()) { chunks += FloatArray(GAP_SAMPLES); at += GAP_SAMPLES }
            val startMs = at * 1000 / RATE
            timed.mapTo(words) { TimedWord(startMs + it.startMs, it.durationMs, it.text) }
            chunks += sound
            at += sound.size
        }
        val out = FloatArray(chunks.sumOf { it.size })
        var i = 0
        for (c in chunks) for (s in c) out[i++] = s.coerceIn(-1f, 1f)
        return SpokenAudio(out, RATE, words)
    }

    /** Passages cut again at a space while they have more than [MAX_PHONEMES] phonemes (long Latin runs). */
    private fun fit(passages: List<String>): List<String> = passages.flatMap { p ->
        if (ids(frontend.phonemes(p)).first.size <= MAX_PHONEMES) listOf(p) else {
            val cut = p.lastIndexOf(' ', p.length / 2).takeIf { it > 0 } ?: (p.length / 2)
            if (cut <= 0 || cut >= p.length) listOf(p) else fit(listOf(p.substring(0, cut).trim(), p.substring(cut).trim()).filter { it.isNotEmpty() })
        }
    }

    /** The ids of [phon]'s characters the voice knows, and for each character its token index (−1 when skipped). */
    private fun ids(phon: String): Pair<LongArray, IntArray> {
        val ids = ArrayList<Long>(phon.length)
        val at = IntArray(phon.length) { -1 }
        for (i in phon.indices) meta.vocab[phon[i].code]?.let { at[i] = ids.size; ids += it }
        return ids.toLongArray() to at
    }

    /** [d] divided by [speed] through its running total, each at least one frame. */
    private fun scale(d: LongArray, speed: Double) {
        var total = 0L
        var done = 0L
        for (i in d.indices) {
            total += d[i]
            val end = max(done + 1, kotlin.math.round(total / speed).toLong())
            d[i] = end - done
            done = end
        }
    }

    private fun speakPassage(passage: String, speed: Double): Pair<FloatArray, List<TimedWord>>? {
        val phon = frontend.phonemes(passage)
        val (ids, at) = ids(phon)
        if (ids.isEmpty()) return null
        if (ids.size > MAX_PHONEMES) throw IllegalStateException("a passage has ${ids.size} phonemes (at most $MAX_PHONEMES)")
        val style = meta.style(ids.size)
        val tokens = LongArray(ids.size + 2).also { ids.copyInto(it, 1) }
        val enc = graphs.encode(tokens, style)
        val d = enc.durations
        check(d.size == tokens.size && d.min() >= 1 && d.sum() in 1..MAX_FRAMES) { "the voice gave invalid durations" }
        if (speed != 1.0) scale(d, speed)
        if (leadFrames > 0) d[0] = min(d[0], leadFrames.toLong())
        val frames = d.sum().toInt()
        val sound = graphs.decode(stretch(enc.prosody, d, frames), stretch(enc.text, d, frames), frames, style)
        check(sound.size >= MIN_SAMPLES && sound.all { it.isFinite() }) { "the voice gave invalid sound" }
        return sound to times(passage, phon, at, d)
    }

    /** Each word of [passage] at the frames of its phonemes ([phon] holds them in order; spaces cut words). */
    private fun times(passage: String, phon: String, at: IntArray, d: LongArray): List<TimedWord> {
        val before = LongArray(d.size + 1).also { for (i in d.indices) it[i + 1] = it[i] + d[i] }
        val out = mutableListOf<TimedWord>()
        var cursor = 0
        for (word in Py.split(passage)) {
            val wp = Py.split(frontend.phonemes(word)).dropLastWhile { it in PAUSES }.joinToString(" ")
            if (wp.isEmpty()) continue
            val from = phon.indexOf(wp, cursor).takeIf { it >= 0 } ?: continue
            cursor = from + wp.length
            val tokens = (from until cursor).map { at[it] }.filter { it >= 0 }
            if (tokens.isEmpty()) continue
            val start = before[tokens.first() + 1] // + 1: the start pad
            val end = before[tokens.last() + 2]
            out += TimedWord(start * FRAME_MS, (end - start) * FRAME_MS, word)
        }
        return out
    }

    companion object {
        const val RATE = 24_000
        const val SAMPLES_PER_FRAME = 600
        const val FRAME_MS = 25L
        const val MAX_PHONEMES = 508
        const val MAX_FRAMES = 20_000L
        const val MIN_SAMPLES = 2_400
        const val GAP_SAMPLES = 4_800
        /** 8 frames = 0.2 s before the first sound. */
        const val LEAD_FRAMES = 8
        const val PROSODY = 640
        const val TEXT = 512
        private val PAUSES = setOf(",", ".", "?", "!")

        /** [features] (channels × n, channel-major) with token t's column repeated [d]`[t]` times → channels × [frames]. */
        fun stretch(features: FloatArray, d: LongArray, frames: Int): FloatArray {
            val n = d.size
            val channels = features.size / n
            require(channels * n == features.size) { "${features.size} features are not channels × $n" }
            val out = FloatArray(channels * frames)
            for (c in 0 until channels) {
                var f = c * frames
                val row = c * n
                for (t in 0 until n) {
                    val v = features[row + t]
                    repeat(d[t].toInt()) { out[f++] = v }
                }
            }
            return out
        }
    }
}
