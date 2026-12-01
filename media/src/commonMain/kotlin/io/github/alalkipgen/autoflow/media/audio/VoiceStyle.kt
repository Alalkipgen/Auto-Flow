package io.github.alalkipgen.autoflow.media.audio

import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * An older-sounding voice made from any take (N-18a spike, D-188; docs/perf/elder-voice.md), with ffmpeg's own
 * filters only, so the same chain runs on Android, Windows and Linux: the pitch lowered to [Preset.pitch]
 * (`asetrate` + `aresample`; the tempo change that brings is undone by `atempo`), the speech slowed to
 * [Preset.tempo], the highs rolled off above [Preset.lowpassHz], [Preset.warmthDb] more body around 200 Hz (with half
 * of it taken off the whole take first, so the take keeps its loudness) and, in [STRONG], a slight tremor (`vibrato`,
 * with a short silent lead cut off again: [TREMOR_LEAD_MS]);
 * last, a look-ahead limiter (`alimiter`) holds the peaks at [LIMIT_DB], under AudioCheck's true-peak limit — the
 * resampling, `atempo` and the warmth raise the peaks of a take already near full scale (run 46690657352: new `PEAK`
 * and `CLIPPING` findings on Kore; Q-66 (b), D-193). Judged by read-back CER, AudioCheck and the measured pitch and
 * length — not by ear (D-136). Not offered in any screen yet (N-18b, behind `labs.elderVoice`).
 */
object VoiceStyle {
    data class Preset(
        val id: String,
        val pitch: Double,
        val tempo: Double,
        val lowpassHz: Int,
        val warmthDb: Double,
        val tremorHz: Double = 0.0,
        val tremorDepth: Double = 0.0,
    ) {
        init {
            require(pitch in 0.7..1.0 && tempo in 0.7..1.0) { "pitch and tempo lower a voice: 0.7–1.0" }
            require(lowpassHz in 3_000..12_000 && warmthDb in 0.0..6.0 && tremorDepth in 0.0..0.2)
        }
    }

    /** About one semitone lower, 8 % slower, highs from 7 kHz. */
    val LIGHT = Preset("elder-light", pitch = 0.94, tempo = 0.92, lowpassHz = 7_000, warmthDb = 2.0)

    /** About two semitones lower, 15 % slower, highs from 5 kHz, a 5 Hz tremor. */
    val STRONG = Preset("elder-strong", pitch = 0.89, tempo = 0.85, lowpassHz = 5_000, warmthDb = 3.0, tremorHz = 5.0, tremorDepth = 0.06)

    val PRESETS = listOf(LIGHT, STRONG)

    /** The working rate: every take is brought to it first, so `asetrate` means the same for a 24 kHz and a 48 kHz take. */
    const val RATE = 48_000

    /**
     * The limiter's ceiling (sample peak, dBFS): 1 dB under AudioCheck's −1 dBTP true-peak limit, room for the peaks
     * between samples. Quieter takes (the Edge voices) never reach it, so the limiter leaves them as they are.
     */
    const val LIMIT_DB = -2.0

    /** Silence put before `vibrato` and cut off after it: longer than its 5 ms delay line. */
    const val TREMOR_LEAD_MS = 10

    /** The audio filter chain of [p] (input any rate, output [RATE], length ÷ [Preset.tempo]). */
    fun filter(p: Preset): String {
        // asetrate plays the samples slower: pitch × p.pitch and length ÷ p.pitch; atempo then sets the length to ÷ p.tempo.
        val tempo = p.tempo / p.pitch
        require(tempo in 0.5..2.0) { "one atempo filter covers 0.5–2" }
        return buildList {
            add("aresample=$RATE")
            add("asetrate=${(RATE * p.pitch).roundToInt()}")
            add("aresample=$RATE")
            add("atempo=${n(tempo, 4)}")
            add("highpass=f=90")
            if (p.warmthDb > 0) {
                // The boost adds about half its gain to a voice's loudness (measured on run 46690657352's takes), so half
                // is taken off first: the styled take stays within ≈ 1 LU of the plain one.
                add("volume=-${n(p.warmthDb / 2, 2)}dB")
                add("equalizer=f=200:t=q:w=1:g=${n(p.warmthDb, 1)}")
            }
            add("lowpass=f=${p.lowpassHz}")
            if (p.tremorDepth > 0) {
                // ffmpeg's vibrato reads its 5 ms delay line before it has written it (allocated, not zeroed): on Windows
                // the first samples were stray memory, up to full scale (run 46760753488). It gets TREMOR_LEAD_MS of
                // silence first, and that lead is cut off after it, so the take keeps its length and timing.
                add("adelay=$TREMOR_LEAD_MS:all=1")
                add("vibrato=f=${n(p.tremorHz, 1)}:d=${n(p.tremorDepth, 2)}")
                add("atrim=start_sample=${RATE * TREMOR_LEAD_MS / 1000}")
                add("asetpts=PTS-STARTPTS")
            }
            // level=0: no auto gain back to full scale; latency=1: the look-ahead delay taken back, so the take keeps its timing.
            add("alimiter=limit=${n(10.0.pow(LIMIT_DB / 20), 4)}:level=0:latency=1")
        }.joinToString(",")
    }

    /** ffmpeg arguments (after the binary): [input] in [p]'s style as 48 kHz 16-bit mono wav at [output]. */
    fun args(input: String, p: Preset, output: String): List<String> =
        listOf("-hide_banner", "-y", "-nostdin", "-i", input, "-vn", "-af", filter(p), "-ac", "1", "-c:a", "pcm_s16le", "-f", "wav", output)

    /** The ffmpeg filters the chains use, for a build check (all are ffmpeg's own; no library needed). */
    val FILTERS = listOf("aresample", "asetrate", "atempo", "highpass", "volume", "equalizer", "lowpass", "adelay", "vibrato", "atrim",
        "asetpts", "alimiter")

    private fun n(v: Double, decimals: Int): String {
        var scale = 1L
        repeat(decimals) { scale *= 10 }
        val r = kotlin.math.round(v * scale).toLong()
        val s = (r / scale).toString() + "." + (r % scale).toString().padStart(decimals, '0')
        return s.trimEnd('0').trimEnd('.')
    }
}
