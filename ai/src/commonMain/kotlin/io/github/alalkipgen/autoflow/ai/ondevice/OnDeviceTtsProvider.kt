package io.github.alalkipgen.autoflow.ai.ondevice

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.Availability
import io.github.alalkipgen.autoflow.ai.TtsCapabilities
import io.github.alalkipgen.autoflow.ai.TtsProvider
import io.github.alalkipgen.autoflow.ai.Usage
import io.github.alalkipgen.autoflow.ai.VoiceRef
import io.github.alalkipgen.autoflow.ai.codec.Wav
import io.github.alalkipgen.autoflow.core.audio.WavWords
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceFailure
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceVoice
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.roundToInt
import kotlin.time.Clock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The on-device voices (Nara Mini): nothing is sent, no key, no cost. The voice lock's model is the voice's id in the
 * model list; [voice] gives it loaded (null until its files are downloaded). The take is 16-bit PCM WAV at the voice's
 * rate with the voice's own word times inside (`WavWords`). [style] is not used: these voices have no style prompt. A
 * voice that cannot load or speak fails with [OnDeviceFailure]'s text; nothing switches to another voice by itself.
 */
class OnDeviceTtsProvider(
    private val voice: (String) -> OnDeviceVoice?,
    private val nowMs: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) : TtsProvider {
    override val capabilities = TtsCapabilities(replication = Availability.UNAVAILABLE, burmese = true)

    override suspend fun speak(text: String, voice: VoiceRef, lang: String, style: String?, lockedModel: String?): AiResult<ByteArray> {
        if (text.isBlank()) return AiResult.Failed("empty_text", "There is no text to speak")
        val id = lockedModel ?: voice.id
        val started = nowMs()
        val spoken = try {
            withContext(Dispatchers.Default) {
                val loaded = this@OnDeviceTtsProvider.voice(id) ?: return@withContext null
                loaded.speak(text.trim())
            } ?: return AiResult.Failed("voice_not_downloaded", "The on-device voice \"$id\" is not downloaded")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            return AiResult.Failed("on_device_failed", OnDeviceFailure.text(e))
        }
        if (spoken.samples.isEmpty()) return AiResult.Failed("empty_audio", "The voice made no sound for this text")
        val pcm = ShortArray(spoken.samples.size) { (spoken.samples[it].coerceIn(-1f, 1f) * 32767f).roundToInt().toShort() }
        return AiResult.Ok(WavWords.embed(Wav.pcm16Mono(pcm, spoken.rate), spoken.words), Usage(id, latencyMs = nowMs() - started))
    }
}
