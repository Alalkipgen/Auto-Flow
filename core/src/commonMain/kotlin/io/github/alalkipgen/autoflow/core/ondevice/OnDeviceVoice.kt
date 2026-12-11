package io.github.alalkipgen.autoflow.core.ondevice

import io.github.alalkipgen.autoflow.core.text.TimedWord

/**
 * A voice that speaks on the device: no request, no token. The JVM implementation (`:platform` `NaraMiniVoice`,
 * Nara Mini v1 on sherpa-onnx's ONNX Runtime) is the same on Android, Windows and Linux.
 */
interface OnDeviceVoice : AutoCloseable {
    /** [text] spoken at [speed] (1.0 = the voice's own pace), with the voice's own word times. */
    suspend fun speak(text: String, speed: Double = 1.0): SpokenAudio
}

/** [samples] (mono, −1 … 1) at [rate] Hz, and the words with their times (ms from the start of the sound). */
class SpokenAudio(val samples: FloatArray, val rate: Int, val words: List<TimedWord>)
