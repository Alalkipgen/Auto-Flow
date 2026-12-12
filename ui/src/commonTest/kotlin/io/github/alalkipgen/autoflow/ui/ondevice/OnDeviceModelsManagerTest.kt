package io.github.alalkipgen.autoflow.ui.ondevice

import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.ondevice.ModelFetch
import io.github.alalkipgen.autoflow.core.ondevice.ModelFile
import io.github.alalkipgen.autoflow.core.ondevice.ModelFiles
import io.github.alalkipgen.autoflow.core.ondevice.ModelState
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceCatalog
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModel
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModelStore
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Settings → On-device models: sizes and states as on disk; Remove frees one model and the cards read again. */
class OnDeviceModelsManagerTest {
    private val sha = "c".repeat(64)
    private val fs = InMemoryFileSystem()
    private var keep = false
    private val files = object : ModelFiles {
        override suspend fun download(url: String, to: String, bytes: Long, sha256: String, progress: (Long) -> Unit): ModelFetch {
            fs.writeDurably(to, ByteArray(bytes.toInt())); return ModelFetch.Done
        }
        override fun deleteDir(dir: String): Boolean = if (keep) false else { fs.list(dir).forEach { fs.deleteFile("$dir/$it") }; true }
    }
    private val store = OnDeviceModelStore(fs, "/app/models", files)
    private val asr = OnDeviceModel("asr", OnDeviceModel.ASR, "Speech", files = listOf(ModelFile("m.onnx", "https://x/m", 8, sha)), gate = mapOf("zh" to "default"))
    private val vad = OnDeviceModel("vad", OnDeviceModel.VAD, "VAD", files = listOf(ModelFile("v.onnx", "https://x/v", 2, sha)))
    private val catalog = OnDeviceCatalog(models = listOf(asr, vad))

    @Test fun rowsShowEachModelAsOnDiskAndRemoveFreesIt() = runTest {
        var changed = 0
        val manager = OnDeviceModelsManager(store, { catalog }) { changed++ }
        assertEquals(listOf(ModelState.MISSING, ModelState.MISSING), manager.refresh().map { it.state })
        store.fetch(asr) { _, _ -> }
        assertEquals(listOf(ModelState.READY, ModelState.MISSING), manager.refresh().map { it.state })
        assertEquals(8, manager.usedBytes)

        assertTrue(manager.remove(asr))
        assertEquals(listOf(ModelState.MISSING, ModelState.MISSING), manager.rows.value.map { it.state })
        assertEquals(0, manager.usedBytes)
        assertEquals(1, changed, "the cards that use it read their files again")
    }

    @Test fun aFolderThatStaysIsReported() = runTest {
        val manager = OnDeviceModelsManager(store, { catalog })
        store.fetch(vad) { _, _ -> }
        keep = true
        assertFalse(manager.remove(vad))
        assertEquals(ModelState.READY, manager.rows.value.first { it.model.id == "vad" }.state)
    }

    @Test fun aSpeechModelWithNoVerdictIsListedOnlyOnTheDisk() = runTest {
        val bench = OnDeviceModel("bench", OnDeviceModel.ASR, "Bench only", files = listOf(ModelFile("b.onnx", "https://x/b", 4, sha)))
        val manager = OnDeviceModelsManager(store, { OnDeviceCatalog(models = listOf(asr, bench, vad)) })
        assertEquals(listOf("asr", "vad"), manager.refresh().map { it.model.id })
        store.fetch(bench) { _, _ -> }
        assertEquals(listOf("asr", "bench", "vad"), manager.refresh().map { it.model.id }, "on the disk, so it can be removed")
    }

    @Test fun aBuildWithoutModelsOffersNothing() {
        val manager = OnDeviceModelsManager(null, { catalog })
        assertFalse(manager.offered); assertTrue(manager.refresh().isEmpty())
        assertTrue(manager.credits().isEmpty(), "nothing to credit")
    }

    /** About credits each offered model and each one it uses once, a voice by its family; a model with no verdict is not named. */
    @Test fun aboutCreditsTheOfferedModelsByName() {
        fun m(id: String, task: String, name: String, gate: Map<String, String> = emptyMap()) = OnDeviceModel(id, task, name, gate = gate)
        val models = listOf(
            m("sar", OnDeviceModel.ASR, "Nara SAR (int8)", mapOf("my" to "default")),
            m("bench", OnDeviceModel.ASR, "Bench only (int8)"),
            m("vad", OnDeviceModel.VAD, "Silero VAD"),
            m("ocr", OnDeviceModel.OCR, "PP-OCRv5 mobile (RapidOCR ONNX)", mapOf("zh" to "default")),
            m("shoon", OnDeviceModel.TTS, "Shoon (Nara Mini)", mapOf("my" to "default")),
            m("thazin", OnDeviceModel.TTS, "Thazin (Nara Mini)", mapOf("my" to "pass")),
            m("clone", OnDeviceModel.CLONE, "My voice (VoxCPM2)", mapOf("my" to "below")))
        val manager = OnDeviceModelsManager(store, { OnDeviceCatalog(models = models) })
        assertEquals(listOf("Nara SAR", "Silero VAD", "PP-OCRv5 mobile", "Nara Mini", "VoxCPM2"), manager.credits())
    }
}
