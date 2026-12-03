package io.github.alalkipgen.autoflow.core.ondevice

/** One stretch of speech heard on the device: times in ms of the sound given, its text, the language heard (ISO, or null). */
data class HeardLine(val startMs: Long, val endMs: Long, val text: String, val lang: String?)

/**
 * How on-device speech is cut (Silero VAD, F3b; tuned in F3c on FLEURS dev, `docs/perf/on-device-asr.md`): a frame is
 * speech at or above [threshold]; speech shorter than [minSpeechMs] is dropped; a pause of [minSilenceMs] ends a
 * stretch; a stretch is cut at [maxSpeechMs] (a subtitle line is never longer). The VAD hears the sound with its loud
 * frames at [levelDb] (at most [maxGainDb] louder — quiet recordings lost their first word); SenseVoice reads each
 * stretch with [padMs] of the original sound around it; a line starts [leadMs] before the VAD's start ([SpeechCuts]).
 */
data class VadTuning(
    val threshold: Float = 0.5f,
    val minSilenceMs: Int = 500,
    val minSpeechMs: Int = 250,
    val maxSpeechMs: Int = 8_000,
    val levelDb: Float = -20f,
    val maxGainDb: Float = 40f,
    val padMs: Int = 300,
    val leadMs: Int = 200,
)

/**
 * Speech to text on the device (Phase 15 F3b, D-206): no request, no token. The JVM implementation (`:platform`
 * `SherpaSpeech`, sherpa-onnx SenseVoice + Silero VAD) is the same on Android, Windows and Linux.
 */
interface OnDeviceSpeech {
    /** [samples]: mono PCM at [rate] Hz (16 000, as `SpanPcm` reads it); [lang] a `languages` code, null = the model detects it. */
    suspend fun transcribe(samples: ShortArray, rate: Int, lang: String?): List<HeardLine>

    /** Frees the loaded models; the next [transcribe] loads them again. */
    fun close()

    companion object {
        const val RATE = 16_000
    }
}
