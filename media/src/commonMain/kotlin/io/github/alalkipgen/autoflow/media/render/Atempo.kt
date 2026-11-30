package io.github.alalkipgen.autoflow.media.render

/**
 * The `atempo` filters of Smart Fit SPEED (5B-6), shared with the Voice Bench (P11-4) so the bench speeds a take
 * up exactly as a render does: nothing at ≤ 1.01×, else one filter per factor of at most 2 (ffmpeg's limit per filter).
 */
object Atempo {
    fun chain(speed: Float): String {
        if (speed <= 1.01f) return ""
        val factors = mutableListOf<Float>()
        var rem = speed
        while (rem > 2.0f) { factors += 2.0f; rem /= 2.0f }
        if (rem > 1.001f) factors += rem
        return factors.joinToString(",") { f -> "atempo=${String.format("%.4f", f)}" }
    }
}
