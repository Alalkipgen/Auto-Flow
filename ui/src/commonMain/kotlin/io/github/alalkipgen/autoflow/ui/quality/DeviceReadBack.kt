package io.github.alalkipgen.autoflow.ui.quality

import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.media.audio.SpanPcm
import io.github.alalkipgen.autoflow.ui.media.MediaTools
import io.github.alalkipgen.autoflow.ui.ondevice.SpeechOnDevice

/** Read back's [ReadBacks.Listener] on the device: the take's sound at 16 kHz (ffmpeg) heard by the Burmese speech model. */
class DeviceReadBack(private val speech: SpeechOnDevice, private val media: MediaTools?, private val fs: FileSystem) : ReadBacks.Listener {
    override fun ready(): Boolean = media?.runner != null && speech.readyFor(LANG)

    override suspend fun hear(file: String, workDir: String): String? {
        val runner = media?.runner ?: return null
        val ffmpeg = media.ffmpeg() ?: return null
        val engine = speech.engine(LANG) ?: return null
        val sound = SpanPcm(runner, ffmpeg, fs).read(file, 0, MAX_TAKE_MS, workDir) as? SpanPcm.Result.Read ?: return null
        return runCatching { engine.transcribe(sound.samples, sound.rate, LANG) }.getOrNull()?.joinToString(" ") { it.text }
    }

    private companion object {
        const val LANG = "my"
        /** A take is read up to its end; this only bounds the read. */
        const val MAX_TAKE_MS = 600_000L
    }
}
