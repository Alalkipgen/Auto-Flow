package io.github.alalkipgen.autoflow.media.audio

import io.github.alalkipgen.autoflow.media.render.MediaTaskJob
import kotlin.math.roundToInt

/** Text → voice Save: the takes in order with a gap, as one wav and an m4a. */
object VoiceJoin {
    const val VOICE_M4A = "voice-m4a"

    /** The longest silence between two takes (a damaged config may ask for hours). */
    const val MAX_GAP_MS = 10_000L

    /** The most samples a joined wav holds: 16-bit samples plus the 44-byte header within one array. */
    const val MAX_SAMPLES = (Int.MAX_VALUE - 64L) / 2

    /**
     * The 16-bit mono WAV of [takes] (16-bit PCM WAVs, stereo averaged) one after another with [gapMs] of silence
     * between them (at most [MAX_GAP_MS]); samples are copied exactly. Null when a take cannot be read, the sample
     * rates differ or the joined wav would pass [MAX_SAMPLES] (a WAV and an array hold at most about 2 GB).
     */
    fun join(takes: List<ByteArray>, gapMs: Long): ByteArray? {
        val wavs = takes.map { PcmWav.parse(it) ?: return null }
        val rate = wavs.firstOrNull()?.rate ?: return null
        if (wavs.any { it.rate != rate }) return null
        val gap = rate.toLong() * gapMs.coerceIn(0, MAX_GAP_MS) / 1000
        val total = wavs.sumOf { it.samples.size.toLong() } + gap * (wavs.size - 1)
        if (total > MAX_SAMPLES) return null
        val out = FloatArray(total.toInt())
        var at = 0
        wavs.forEachIndexed { i, w ->
            if (i > 0) at += gap.toInt()
            w.samples.copyInto(out, at)
            at += w.samples.size
        }
        return encode(rate, out)
    }

    /** m4a (AAC) of the joined wav [source] (relative to the project folder) ("Sound only"). */
    fun m4aArgs(source: String, bitrate: String): List<String> =
        listOf("-y", "-nostdin", "-i", source, "-vn", "-c:a", "aac", "-b:a", bitrate, "-movflags", "+faststart", "-f", M4A_MUXER, MediaTaskJob.PART)

    /** `<project>-voice-<id>.<ext>`: letters, digits and Burmese kept, the rest `-`. */
    fun fileName(project: String, joined: String, ext: String): String {
        val safe = project.map { if (it.isLetterOrDigit() || it.code in 0x1000..0x109F) it else '-' }.joinToString("")
            .replace(Regex("-+"), "-").trim('-').ifEmpty { "voice" }.take(60)
        return "$safe-voice-${joined.filter { it.isLetterOrDigit() }.takeLast(12)}.$ext"
    }

    /** [PcmWav.parse] reads `s / 32768`; this is its exact inverse, so joined samples keep their values. */
    private fun encode(rate: Int, samples: FloatArray): ByteArray {
        val wav = PcmWav.encode(rate, FloatArray(0))
        val out = wav.copyOf(44 + samples.size * 2)
        fun put32(at: Int, v: Int) { for (i in 0..3) out[at + i] = (v ushr (8 * i)).toByte() }
        put32(4, 36 + samples.size * 2); put32(40, samples.size * 2)
        samples.forEachIndexed { i, s ->
            val v = (s * 32768f).roundToInt().coerceIn(-32768, 32767)
            out[44 + i * 2] = v.toByte(); out[45 + i * 2] = (v ushr 8).toByte()
        }
        return out
    }
}
