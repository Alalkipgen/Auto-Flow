package io.github.alalkipgen.autoflow.media.audio

/**
 * A voice card's speed (F5 U-2, D-222): a spoken take made slower or faster after TTS with ffmpeg's own `atempo` (the
 * pitch is kept), so every voice — Gemini and Edge — changes speed the same way on Android, Windows and Linux. The take
 * is measured after this, so its length (and the dub's fit) is the length heard.
 */
object VoiceSpeed {
    fun args(input: String, speed: Double, output: String): List<String> =
        listOf("-hide_banner", "-y", "-nostdin", "-i", input, "-vn", "-af", "atempo=${n(speed)}", "-ac", "1", "-c:a", "pcm_s16le", "-f", "wav", output)

    private fun n(v: Double): String = (kotlin.math.round(v * 100) / 100.0).toString()
}
