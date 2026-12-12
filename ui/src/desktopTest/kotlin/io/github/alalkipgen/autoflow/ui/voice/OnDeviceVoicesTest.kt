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
        setContent { OnDeviceVoiceChips(lock, true, "voice", voices, null) { lock = it } }
        onNodeWithTag("voice-device-nara-mini-shoon").assertIsDisplayed()
        onNodeWithTag("voice-device-my-voice").assertDoesNotExist()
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

    @Test fun aPickedVoiceCanBeHeardBeforeItsDownload() = runDesktopComposeUiTest(width = 412, height = 900) {
        val sample = ModelFile("nara-mini-thazin.sample.wav", "https://x/sample", 404_444, sha)
        val withSample = catalog.copy(models = catalog.models.map { if (it.id == "nara-mini-thazin") it.copy(sample = sample) else it })
        val voices = VoicesOnDevice(store, { withSample }, engines, kotlinx.coroutines.MainScope())
        var lock by mutableStateOf<VoiceLock?>(null)
        setContent { OnDeviceVoiceChips(lock, true, "voice", voices, null) { lock = it } }
        onNodeWithTag("voice-device-nara-mini-shoon").performClick()
        waitForIdle()
        onNodeWithTag("voice-sample").assertDoesNotExist()
        onNodeWithTag("voice-device-nara-mini-thazin").performClick()
        waitForIdle()
        onNodeWithTag("voice-sample-text").assertTextEquals("Hear Thazin before you download: a short sample (404 KB).")
        assertFalse(fs.exists(store.samplePath(sample)))
        onNodeWithTag("voice-sample-play").performClick()
        // The sample is fetched and kept; it is in memory, not on disk, so this computer says it cannot play it.
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("voice-sample-stop-unavailable").fetchSemanticsNodes().isNotEmpty() }
        assertTrue(fs.exists(store.samplePath(sample)))
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("voice-sample-play").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("voice-device-models-download").performClick()
        waitUntil(timeoutMillis = 5_000) { voices.status.value == ModelSetStatus.Ready }
        waitForIdle()
        onNodeWithTag("voice-sample").assertDoesNotExist()
    }

    // My voice: the clone model and this system's program, Burmese only, a ⚠ choice the user alone picks.
    private val clone = OnDeviceModel("voxcpm2", OnDeviceModel.CLONE, "My voice (VoxCPM2)", listOf("my"), "Apache-2.0", kind = OnDeviceModel.VOXCPM2,
        gate = mapOf("my" to "below"), peakRamMb = 5139, minutesPer10Min = 105.5,
        files = listOf(ModelFile("VoxCPM2-Q4_K_M.gguf", "https://x/m", 7, sha), ModelFile("mmproj-VoxCPM2-Q8_0.gguf", "https://x/mm", 8, sha)))
    private fun program(os: String) = OnDeviceModel("llama-tts-$os", OnDeviceModel.PROGRAM, "llama.cpp llama-tts", license = "MIT", os = os,
        files = listOf(ModelFile("llama-tts-$os.zip", "https://x/$os", 2, sha)))
    private val withClone = OnDeviceCatalog(models = catalog.models + clone + program(OnDeviceModel.OS_LINUX_X64) + program(OnDeviceModel.OS_WINDOWS_X64))

    @Test fun myVoiceIsApartFromTheVoicesAndNeedsItsClip() = runTest {
        val linux = withClone.forPlatform(null, OnDeviceModel.OS_LINUX_X64)
        val voices = VoicesOnDevice(store, { linux }, engines, this)
        assertEquals(listOf("nara-mini-shoon", "nara-mini-thazin", "nara-mini-ko-banyar"), voices.choices().map { it.id }, "never among the voices")
        assertEquals("voxcpm2", voices.clone()?.id)
        assertNull(voices.clone("en"))
        voices.use("voxcpm2")
        assertEquals(listOf("voxcpm2", "llama-tts-linux-x64"), voices.models.map { it.id }, "the model and this system's program")
        assertEquals(ModelSetStatus.NeedsDownload(17, 17, false), voices.status.value)
        voices.download()?.join()
        assertEquals(ModelSetStatus.Ready, voices.status.value)
        assertFalse(voices.readyFor("voxcpm2"), "no clip yet")
        fs.createDirectories("/app/models/my-voice")
        fs.writeDurably(store.myVoice(), ByteArray(4))
        assertTrue(voices.readyFor("voxcpm2"))
        assertNull(VoicesOnDevice(store, { withClone.forPlatform(OnDeviceModel.ANDROID_MAX_PEAK_MB, "android") }, engines, this).clone(), "Android: over 3 GB")
        assertNull(VoicesOnDevice(store, { withClone.forPlatform(null, "mac os-aarch64") }, engines, this).clone(), "no program for this system")
        assertNull(VoicesOnDevice(store, { linux }, null, this).clone(), "no on-device engine in this build")
        val lock = OnDeviceVoices.cloneLock(clone)
        assertTrue(OnDeviceVoices.isClone(lock) && freeVoice(lock))
        assertFalse(OnDeviceVoices.isClone(OnDeviceVoices.lock(catalog.models[1])))
        assertEquals("My voice · VoxCPM2", voiceLabel(lock, null))
        assertEquals("ကိုယ့်အသံ · VoxCPM2", voiceLabel(lock, null, io.github.alalkipgen.autoflow.ui.i18n.UiLanguage.BURMESE))
        assertEquals("VoxCPM2", EdgeVoices.ttsName(lock))
        assertEquals(OnDeviceVoices.CLONE_RPM, EdgeVoices.rpm(lock, 20), "one take a minute, not the Nara Mini pace")
    }

    @Test fun aQuickRunStartsOnTheDefaultVoiceOnlyNeverOnAChoice() = runTest {
        val linux = withClone.forPlatform(null, OnDeviceModel.OS_LINUX_X64)
        val voices = VoicesOnDevice(store, { linux }, engines, this)
        voices.use("nara-mini-thazin"); voices.download()?.join()
        voices.use("voxcpm2"); voices.download()?.join()
        fs.createDirectories("/app/models/my-voice")
        fs.writeDurably(store.myVoice(), ByteArray(4))
        assertTrue(voices.readyFor("nara-mini-thazin") && voices.readyFor("voxcpm2"))
        assertNull(io.github.alalkipgen.autoflow.ui.quick.quickDeviceVoice(voices), "a downloaded choice is not picked by itself")
        voices.use("nara-mini-shoon"); voices.download()?.join()
        assertEquals("nara-mini-shoon", io.github.alalkipgen.autoflow.ui.quick.quickDeviceVoice(voices)?.id)
    }

    @Test fun theMyVoiceChipComesLastAndAsksForConsentBeforeAClip() = runDesktopComposeUiTest(width = 412, height = 1400) {
        val linux = withClone.forPlatform(null, OnDeviceModel.OS_LINUX_X64)
        val voices = VoicesOnDevice(store, { linux }, engines, kotlinx.coroutines.MainScope())
        val picker = io.github.alalkipgen.autoflow.ui.settings.FakePicker(files = listOf("/home/me/clip.wav"))
        val my = io.github.alalkipgen.autoflow.ui.ondevice.MyVoice(store, fs, picker, { null }, kotlinx.coroutines.MainScope())
        var lock by mutableStateOf<VoiceLock?>(null)
        setContent { OnDeviceVoiceChips(lock, true, "voice", voices, my) { lock = it } }
        onNodeWithTag("voice-device-my-voice").assertIsDisplayed().assertTextContains("⚠", substring = true)
        onNodeWithTag("voice-my-voice").assertDoesNotExist()
        onNodeWithTag("voice-device-my-voice").performClick()
        waitForIdle()
        assertEquals(OnDeviceVoices.cloneLock(clone), lock)
        onNodeWithTag("voice-my-voice-warning").assertIsDisplayed()
        onNodeWithTag("voice-my-voice-heavy").assertTextContains("min", substring = true)
        onNodeWithTag("voice-my-voice-none").assertIsDisplayed()
        onNodeWithTag("voice-my-voice-choose").assertIsNotEnabled()
        onNodeWithTag("voice-my-voice-consent").performClick()
        waitForIdle()
        onNodeWithTag("voice-my-voice-choose").assertIsEnabled().performClick()
        waitUntil(timeoutMillis = 5_000) { my.state.value is io.github.alalkipgen.autoflow.ui.ondevice.MyVoice.State.Failed }
        onNodeWithTag("voice-my-voice-failed").assertIsDisplayed() // no ffmpeg in this test
        onNodeWithTag("voice-my-voice-models-download").assertIsDisplayed()
        onNodeWithTag("voice-device-models").assertDoesNotExist()
    }

    @Test fun myVoiceOffersAnExampleLabeledAsAnotherSpeaker() = runDesktopComposeUiTest(width = 412, height = 1400) {
        val sample = ModelFile("voxcpm2.sample.wav", "https://x/sample", 364_844, sha)
        val linux = withClone.copy(models = withClone.models.map { if (it.id == "voxcpm2") it.copy(sample = sample) else it })
            .forPlatform(null, OnDeviceModel.OS_LINUX_X64)
        val voices = VoicesOnDevice(store, { linux }, engines, kotlinx.coroutines.MainScope())
        val my = io.github.alalkipgen.autoflow.ui.ondevice.MyVoice(store, fs, io.github.alalkipgen.autoflow.ui.settings.FakePicker(), { null },
            kotlinx.coroutines.MainScope())
        var lock by mutableStateOf<VoiceLock?>(null)
        setContent { OnDeviceVoiceChips(lock, true, "voice", voices, my) { lock = it } }
        onNodeWithTag("voice-device-my-voice").performClick()
        waitForIdle()
        onNodeWithTag("voice-my-voice-example-text").assertTextEquals(
            "Hear an example: a voice cloned from a short recording of another speaker (OpenSLR 80, CC BY-SA 4.0) — not your voice (365 KB).")
        onNodeWithTag("voice-my-voice-example-play").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("voice-my-voice-example-stop-unavailable").fetchSemanticsNodes().isNotEmpty() }
        assertTrue(fs.exists(store.samplePath(sample)))
        // The example stays once the model is here: the user still has to judge before giving a clip.
        onNodeWithTag("voice-my-voice-models-download").performClick()
        waitUntil(timeoutMillis = 5_000) { voices.status.value == ModelSetStatus.Ready }
        waitForIdle()
        onNodeWithTag("voice-my-voice-example").assertExists()
    }

    @Test fun nothingWithoutOnDeviceVoices() = runDesktopComposeUiTest {
        setContent { OnDeviceVoiceChips(null, true, "voice", null, null) {} }
        onNodeWithTag("voice-info-device").assertDoesNotExist()
    }
}
