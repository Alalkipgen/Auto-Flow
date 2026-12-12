package io.github.alalkipgen.autoflow.ai.ondevice

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.VoiceRef
import io.github.alalkipgen.autoflow.ai.codec.Wav
import io.github.alalkipgen.autoflow.core.audio.WavWords
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceVoice
import io.github.alalkipgen.autoflow.core.ondevice.SpokenAudio
import io.github.alalkipgen.autoflow.core.text.TimedWord
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlinx.coroutines.runBlocking

class OnDeviceTtsProviderTest {
    private class Voice(val samples: FloatArray) : OnDeviceVoice {
        val heard = mutableListOf<String>()
        override suspend fun speak(text: String, speed: Double): SpokenAudio {
            heard += text
            if (text == "boom") error("graph failed")
            return SpokenAudio(samples, 24_000, listOf(TimedWord(0, 100, "မင်္ဂလာပါ")))
        }
        override fun close() {}
    }

    @Test
    fun aTakeIsPcmWavWithTheVoicesWordTimes() = runBlocking {
        val voice = Voice(FloatArray(2400) { if (it % 2 == 0) 2f else -0.5f })
        val ids = mutableListOf<String>()
        val tts = OnDeviceTtsProvider({ ids += it; voice }, nowMs = { 0 })
        val ok = assertIs<AiResult.Ok<ByteArray>>(tts.speak("  မင်္ဂလာပါ ", VoiceRef("x"), "my", "calm", lockedModel = "nara-mini-shoon"))
        assertEquals(listOf("nara-mini-shoon"), ids)
        assertEquals(listOf("မင်္ဂလာပါ"), voice.heard)
        val info = Wav.parse(ok.value)!!
        assertEquals(24_000, info.sampleRate)
        assertEquals(100L, info.durationMs)
        assertEquals(listOf(TimedWord(0, 100, "မင်္ဂလာပါ")), WavWords.read(ok.value))
        assertEquals("nara-mini-shoon", ok.usage?.model)
    }

    @Test
    fun aMissingVoiceOrAFailureIsAnError() = runBlocking {
        val missing = OnDeviceTtsProvider({ null })
        assertEquals("voice_not_downloaded", assertIs<AiResult.Failed>(missing.speak("ပါ", VoiceRef("nara-mini-x"), "my")).code)
        val tts = OnDeviceTtsProvider({ Voice(FloatArray(0)) })
        val failed = assertIs<AiResult.Failed>(tts.speak("boom", VoiceRef("v"), "my"))
        assertEquals("on_device_failed", failed.code)
        assertEquals(io.github.alalkipgen.autoflow.core.ondevice.OnDeviceFailure.PREFIX + "graph failed", failed.msg, "said plainly by the app")
        assertEquals("empty_audio", assertIs<AiResult.Failed>(tts.speak("ပါ", VoiceRef("v"), "my")).code)
        assertEquals("empty_text", assertIs<AiResult.Failed>(tts.speak(" ", VoiceRef("v"), "my")).code)
    }
}
