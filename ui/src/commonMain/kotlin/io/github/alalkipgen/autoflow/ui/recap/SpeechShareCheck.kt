package io.github.alalkipgen.autoflow.ui.recap

import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceCatalog
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceEngines
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModelStore
import io.github.alalkipgen.autoflow.core.ondevice.SpeechShare
import io.github.alalkipgen.autoflow.media.audio.SpanPcm
import io.github.alalkipgen.autoflow.ui.dubbing.SpeakerSound
import io.github.alalkipgen.autoflow.ui.media.MediaTools
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * How much of a film is speech, heard on the device to suggest Watch — never to run it, and never by
 * downloading a model: the Silero VAD (when the user already has it, from the Source card's on-device speech or Voice
 * removal) hears [SpeechShare.spans] read with ffmpeg ([SpanPcm]). A film with no sound is 0 % with no VAD. Nothing is
 * sent anywhere. The same on Android, Windows and Linux (shared Kotlin).
 */
class SpeechShareCheck(
    private val store: OnDeviceModelStore?,
    private val catalog: () -> OnDeviceCatalog,
    private val engines: OnDeviceEngines?,
    private val media: MediaTools?,
    private val fs: FileSystem,
    /** Tests: the span reader instead of ffmpeg. */
    private val sound: SpeakerSound? = null,
) {
    /** The share 0…1 of speech in [movie] (an absolute path), or null when it cannot be heard here (no VAD model, no ffmpeg, a span not read). */
    suspend fun share(movie: String, durationMs: Long, hasAudio: Boolean, workDir: String): Double? {
        if (!hasAudio) return 0.0
        val spans = SpeechShare.spans(durationMs).takeIf { it.isNotEmpty() } ?: return null
        val read = reader() ?: return null
        // A damaged model or an engine that cannot load is "cannot be heard here", not an error for the Watch card.
        val vad = try { store?.let { s -> engines?.vad(s, catalog()) } } catch (_: Exception) { null } ?: return null
        return try {
            SpeechShare.total(spans.map { (from, to) ->
                when (val r = read.read(movie, from, to, workDir)) {
                    is SpanPcm.Result.Read -> {
                        val n = r.samples.size
                        (SpeechShare.share(vad.stretches(r.samples), n) * n).toLong() to n.toLong()
                    }
                    is SpanPcm.Result.Failed -> return null
                }
            })
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        } finally {
            vad.close()
        }
    }

    private fun reader(): SpeakerSound? = sound ?: run {
        val runner = media?.runner ?: return null
        val ffmpeg = media.ffmpeg() ?: return null
        SpeakerSound { movie, from, to, dir -> withContext(Dispatchers.Default) { SpanPcm(runner, ffmpeg, fs).read(movie, from, to, dir) } }
    }
}
