package io.github.alalkipgen.autoflow.media.audio

import io.github.alalkipgen.autoflow.media.FfmpegCapabilities
import io.github.alalkipgen.autoflow.media.render.RenderCompiler

/**
 * Speech denoise (N-11a spike, D-186; docs/perf/denoise.md): RNNoise through ffmpeg's own `arnndn` filter — no new
 * library, the same filter in the Linux, Windows and Android ffmpeg builds — with the model shipped as data
 * ([MODEL], RNNoise's original model, BSD-3-Clause). `arnndn` answers [DELAY_SEC] late (480 samples at its 48 kHz), so
 * the chain pads that much at the end and trims it at the start: the sound stays in sync with the picture and keeps
 * its length. Not wired into any screen yet (N-11b, behind `labs.denoise`).
 */
object Denoise {
    const val FILTER = "arnndn"
    /** The model file (`config/denoise/`), its licence in `LICENSE-rnnoise.txt` there. */
    const val MODEL = "rnnoise-std.rnnn"
    const val MODEL_SHA256 = "6b8943dc4a9b6b24425873992a44f29c0577503276456af46a8854774faeb294"
    /** The filter's delay: 480 samples at 48 kHz. */
    const val DELAY_SEC = "0.01"

    /** Whether this ffmpeg has the filter (a build without it gets no Denoise choice). */
    fun available(caps: FfmpegCapabilities): Boolean = caps.hasArnndn

    /**
     * The audio filter chain for the model at [modelPath] (any path; escaped for the filtergraph). [mix] = how much of
     * the denoised sound (1 = all; less keeps some of the original, for a gentler result).
     */
    fun filter(modelPath: String, mix: Double = 1.0): String {
        require(mix > 0.0 && mix <= 1.0) { "mix must be in (0, 1]" }
        val m = if (mix < 1.0) ":mix=${kotlin.math.round(mix * 100) / 100}" else ""
        return "apad=pad_dur=$DELAY_SEC,$FILTER=m=${RenderCompiler.filterPath(modelPath)}$m,atrim=start=$DELAY_SEC,asetpts=PTS-STARTPTS"
    }
}
