package io.github.alalkipgen.autoflow.media.render

import java.util.Locale

/**
 * The `atempo` filters of Smart Fit SPEED, shared with the Voice Bench so the bench speeds a take
 * up exactly as a render does: nothing at ≤ 1.01×, else one filter per factor of at most 2 (ffmpeg's limit per filter).
 * The factors are written with ASCII digits and a dot on every system language; ffmpeg cannot read `1,5` or `၁.၅`.
 */
object Atempo {
    /** A speed that is not a number (NaN, infinity: a damaged project) adds nothing, as no speed-up does. */
    fun chain(speed: Float): String {
        if (!speed.isFinite() || speed <= 1.01f) return ""
        val factors = mutableListOf<Float>()
        var rem = speed
        while (rem > 2.0f) { factors += 2.0f; rem /= 2.0f }
        if (rem > 1.001f) factors += rem
        return factors.joinToString(",") { f -> "atempo=${String.format(Locale.ROOT, "%.4f", f)}" }
    }
}
