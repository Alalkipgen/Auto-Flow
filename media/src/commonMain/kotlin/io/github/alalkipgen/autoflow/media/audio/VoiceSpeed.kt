package io.github.alalkipgen.autoflow.media.audio

/**
 * A voice card's speed: a spoken take made slower or faster after TTS with ffmpeg's own `atempo` (the
 * pitch is kept), so every voice — Gemini and Edge — changes speed the same way on Android, Windows and Linux. The take
 * is measured after this, so its length (and the dub's fit) is the length heard.
 */
object VoiceSpeed {
    /** [speed] is kept in one `atempo` filter's 0.5–2 range; a speed that is not a number plays at 1. */
    fun args(input: String, speed: Double, output: String): List<String> =
        listOf("-hide_banner", "-y", "-nostdin", "-i", input, "-vn", "-af", "atempo=${n(safe(speed))}", "-ac", "1", "-c:a", "pcm_s16le", "-f", "wav", output)

    private fun safe(speed: Double): Double = if (speed.isFinite()) speed.coerceIn(MIN, MAX) else 1.0

    private const val MIN = 0.5
    private const val MAX = 2.0

    private fun n(v: Double): String = (kotlin.math.round(v * 100) / 100.0).toString()
}
