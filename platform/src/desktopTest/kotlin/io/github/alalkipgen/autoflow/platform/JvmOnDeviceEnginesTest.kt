package io.github.alalkipgen.autoflow.platform

import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.ondevice.ModelFetch
import io.github.alalkipgen.autoflow.core.ondevice.ModelFile
import io.github.alalkipgen.autoflow.core.ondevice.ModelFiles
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceCatalog
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModel
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModelStore
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlinx.coroutines.runBlocking

/** No engine until its models are ready; the same engine (models loaded once) while the files stay the same, a new one when they change. */
class JvmOnDeviceEnginesTest {
    private val fs = InMemoryFileSystem()
    private val store = OnDeviceModelStore(fs, "/m", object : ModelFiles {
        override suspend fun download(url: String, to: String, bytes: Long, sha256: String, progress: (Long) -> Unit): ModelFetch {
            fs.writeDurably(to, ByteArray(bytes.toInt())); return ModelFetch.Done
        }
        override fun deleteDir(dir: String) = true
    })
    private val sha = "a".repeat(64)
    private val asr = OnDeviceModel("asr", OnDeviceModel.ASR, files = listOf(ModelFile("model.int8.onnx", "https://x/m", 2, sha), ModelFile("tokens.txt", "https://x/t", 1, sha)))
    private val vad = OnDeviceModel("vad", OnDeviceModel.VAD, files = listOf(ModelFile("silero_vad.onnx", "https://x/v", 1, sha)))
    private val ocr = OnDeviceModel("ocr", OnDeviceModel.OCR, files = listOf("ppocrv5_det.onnx", "ppocrv5_rec.onnx", "ppocrv5_dict.txt").map { ModelFile(it, "https://x/$it", 1, sha) })
    private val catalog = OnDeviceCatalog("sherpa-onnx 2.0.1", listOf(asr, vad, ocr))

    @Test
    fun noEngineUntilReadyThenTheSameOneUntilTheModelsChange() {
        val engines = JvmOnDeviceEngines()
        assertNull(engines.speech(store, catalog))
        assertNull(engines.ocr(store, catalog))
        runBlocking { store.fetch(asr); store.fetch(vad); store.fetch(ocr) }
        val speech = assertNotNull(engines.speech(store, catalog))
        assertSame(speech, engines.speech(store, catalog), "kept between jobs")
        val read = assertNotNull(engines.ocr(store, catalog))
        assertSame(read, engines.ocr(store, catalog))

        val sha2 = "b".repeat(64)
        val asr2 = asr.copy(files = asr.files.map { it.copy(sha256 = sha2) })
        val ocr2 = ocr.copy(files = ocr.files.map { it.copy(sha256 = sha2) })
        val next = OnDeviceCatalog("sherpa-onnx 2.0.1", listOf(asr2, vad, ocr2))
        assertNull(engines.speech(store, next), "a new model is not here yet")
        runBlocking { store.fetch(asr2); store.fetch(ocr2) }
        assertNotSame(speech, assertNotNull(engines.speech(store, next)))
        assertNotSame(read, assertNotNull(engines.ocr(store, next)))
    }

    /** The VAD alone, as soon as its model is ready — the speech models are not needed (nothing is loaded until it hears). */
    @Test
    fun theVadAloneOnceItsModelIsReady() {
        val engines = JvmOnDeviceEngines()
        assertNull(engines.vad(store, catalog))
        runBlocking { store.fetch(vad) }
        assertNull(engines.speech(store, catalog), "SenseVoice is not here")
        assertNotNull(engines.vad(store, catalog)).close()
        assertNull(engines.vad(store, OnDeviceCatalog("sherpa-onnx 2.0.1", listOf(asr, ocr))), "no VAD in the model list")
    }

    @Test
    fun noVoiceUntilItsFilesAreHere() {
        val engines = JvmOnDeviceEngines()
        val voice = OnDeviceModel("nara-mini-thazin", OnDeviceModel.TTS, files = listOf("encoder.onnx", "decoder.onnx", "voice.json").map { ModelFile(it, "https://x/$it", 1, sha) })
        val withVoice = OnDeviceCatalog("sherpa-onnx 2.0.1", listOf(asr, vad, voice))
        assertNull(engines.voice(store, withVoice, "nara-mini-thazin"))
        assertNull(engines.voice(store, withVoice, "asr"), "not a voice")
    }
}
