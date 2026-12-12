package io.github.alalkipgen.autoflow.ui.voice

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.ondevice.ModelFetch
import io.github.alalkipgen.autoflow.core.ondevice.ModelFile
import io.github.alalkipgen.autoflow.core.ondevice.ModelFiles
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceCatalog
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceEngines
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModel
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModelStore
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceOcr
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceSpeech
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceVoice
import io.github.alalkipgen.autoflow.core.ondevice.SpokenAudio
import io.github.alalkipgen.autoflow.core.recap.VoiceLock
import io.github.alalkipgen.autoflow.ui.ondevice.ModelSetStatus
import io.github.alalkipgen.autoflow.ui.ondevice.VoicesOnDevice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.*

/** Burmese voices on this device in the voice pickers: free, offered by their gate, one downloaded at a time. */
@OptIn(ExperimentalTestApi::class, ExperimentalCoroutinesApi::class)
class OnDeviceVoicesTest {
    @BeforeTest fun setupDispatcher() { Dispatchers.setMain(Dispatchers.Unconfined) }
    @AfterTest fun resetDispatcher() { Dispatchers.resetMain() }

    private val sha = "f".repeat(64)
    private fun voice(id: String, name: String, verdict: String) = OnDeviceModel(id, OnDeviceModel.TTS, name, listOf("my"), "Apache-2.0",
        kind = OnDeviceModel.NARA_MINI, gate = mapOf("my" to verdict),
        files = listOf(ModelFile("encoder.onnx", "https://x/$id-e", 4, sha), ModelFile("decoder.onnx", "https://x/$id-d", 5, sha), ModelFile("voice.json", "https://x/$id-v", 1, sha)))
    private val catalog = OnDeviceCatalog(models = listOf(voice("nara-mini-thazin", "Thazin (Nara Mini)", "pass"),
        voice("nara-mini-shoon", "Shoon (Nara Mini)", "default"), voice("nara-mini-ko-banyar", "Ko Banyar (Nara Mini)", "below"),
        voice("nara-mini-gone", "Gone (Nara Mini)", "deleted"),
        OnDeviceModel("misaki-us-gold", OnDeviceModel.LEXICON, "misaki US lexicon", files = listOf(ModelFile("us_gold.json", "https://x/l", 3, sha)))))
    private val fs = InMemoryFileSystem()
    private val store = OnDeviceModelStore(fs, "/app/models", object : ModelFiles {
        override suspend fun download(url: String, to: String, bytes: Long, sha256: String, progress: (Long) -> Unit): ModelFetch {
            fs.writeDurably(to, ByteArray(bytes.toInt())); progress(bytes); return ModelFetch.Done
        }
        override fun deleteDir(dir: String) = true
    })
    private val loaded = mutableListOf<String>()
    private val engines = object : OnDeviceEngines {
        override fun speech(store: OnDeviceModelStore, catalog: OnDeviceCatalog, lang: String?, model: String?): OnDeviceSpeech? = null
        override fun ocr(store: OnDeviceModelStore, catalog: OnDeviceCatalog): OnDeviceOcr? = null
        override fun voice(store: OnDeviceModelStore, catalog: OnDeviceCatalog, id: String): OnDeviceVoice? =
            if (!store.ready(catalog.voicePair(id))) null else object : OnDeviceVoice {
                override suspend fun speak(text: String, speed: Double) = SpokenAudio(FloatArray(10), 24_000, emptyList())
                override fun close() {}
            }.also { loaded += id }
    }

    @Test fun locksAreFreeAndSayTheVoicesName() {
        val shoon = OnDeviceVoices.lock(catalog.models[1])
        assertEquals(VoiceLock(OnDeviceVoices.PROVIDER, "nara-mini-shoon", "Shoon", "my"), shoon)
        assertTrue(freeVoice(shoon))
        assertTrue(freeVoice(VoiceLock(EdgeVoices.PROVIDER, "edge-tts", "my-MM-NilarNeural", "my")))
        assertFalse(freeVoice(VoiceLock("gemini", "tts-a", "Kore", "my")))
        assertFalse(freeVoice(null))
        assertEquals("Shoon · Nara Mini", voiceLabel(shoon, null))
        assertEquals("Nara Mini", EdgeVoices.ttsName(shoon))
        assertEquals(OnDeviceVoices.RPM, EdgeVoices.rpm(shoon, 20))
        assertEquals("tts-a", EdgeVoices.geminiModel(shoon, listOf("tts-a")), "a Gemini voice after an on-device voice takes the first Gemini model")
        assertEquals("nara-mini-x", OnDeviceVoices.name(OnDeviceModel("nara-mini-x", OnDeviceModel.TTS)))
    }

    @Test fun choicesByVerdictAndOneVoiceDownloadedAtATime() = runTest {
        val voices = VoicesOnDevice(store, { catalog }, engines, this)
        assertEquals(listOf("nara-mini-shoon", "nara-mini-thazin", "nara-mini-ko-banyar"), voices.choices().map { it.id }, "default, pass, below; a deleted voice is not offered")
        assertEquals(ModelSetStatus.Unavailable, voices.status.value, "no voice picked")
        voices.use("nara-mini-shoon")
        assertEquals(ModelSetStatus.NeedsDownload(13, 13, false), voices.status.value, "the voice and the lexicon")
        assertNull(voices.voice("nara-mini-shoon"))
        voices.download()?.join()
        assertEquals(ModelSetStatus.Ready, voices.status.value)
        assertTrue(voices.readyFor("nara-mini-shoon"))
        assertFalse(voices.readyFor("nara-mini-thazin"), "only the picked voice was downloaded")
        assertNotNull(voices.voice("nara-mini-shoon"))
        voices.use("nara-mini-thazin")
        assertEquals(ModelSetStatus.NeedsDownload(10, 13, false), voices.status.value, "the lexicon is here already")
        assertEquals(emptyList(), VoicesOnDevice(store, { catalog }, null, this).choices(), "no on-device engine in this build")
        assertEquals(emptyList(), VoicesOnDevice(null, { catalog }, engines, this).choices())
    }

    @Test fun chipsLockToAVoiceAndShowItsDownload() = runDesktopComposeUiTest(width = 412, height = 900) {
        val voices = VoicesOnDevice(store, { catalog }, engines, kotlinx.coroutines.MainScope())
        var lock by mutableStateOf<VoiceLock?>(null)
        setContent { OnDeviceVoiceChips(lock, true, "voice", voices) { lock = it } }
        onNodeWithTag("voice-device-nara-mini-shoon").assertIsDisplayed()
        onNodeWithTag("voice-device-nara-mini-gone").assertDoesNotExist()
        onNodeWithTag("voice-device-models").assertDoesNotExist()
        onNodeWithTag("voice-device-nara-mini-ko-banyar").assertTextContains("⚠", substring = true)
        onNodeWithTag("voice-device-nara-mini-shoon").performClick()
        waitForIdle()
        assertEquals(OnDeviceVoices.lock(catalog.models[1]), lock)
        onNodeWithTag("voice-device-models-download").assertIsDisplayed()
        onNodeWithTag("voice-device-models-download").performClick()
        waitUntil(timeoutMillis = 5_000) { voices.status.value == ModelSetStatus.Ready }
        onNodeWithTag("voice-device-models-ready").assertIsDisplayed()
    }

    @Test fun nothingWithoutOnDeviceVoices() = runDesktopComposeUiTest {
        setContent { OnDeviceVoiceChips(null, true, "voice", null) {} }
        onNodeWithTag("voice-info-device").assertDoesNotExist()
    }
}
