package io.github.alalkipgen.autoflow.core.ondevice

import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

/** Models are fetched once, checked by SHA-256 at download, and state is read from disk. */
class OnDeviceModelStoreTest {
    private val sha = "a".repeat(64)
    private val asr = OnDeviceModel(
        "asr-1", OnDeviceModel.ASR, "ASR", files = listOf(ModelFile("model.onnx", "https://x/m", 4, sha), ModelFile("tokens.txt", "https://x/t", 2, sha)),
    )
    private val vad = OnDeviceModel("vad-1", OnDeviceModel.VAD, files = listOf(ModelFile("vad.onnx", "https://x/v", 3, sha)))

    /** Writes the right number of bytes, or answers what [next] says (once). */
    private inner class FakeFiles(val fs: InMemoryFileSystem) : ModelFiles {
        val asked = mutableListOf<String>()
        var next: ModelFetch? = null
        override suspend fun download(url: String, to: String, bytes: Long, sha256: String, progress: (Long) -> Unit): ModelFetch {
            asked += url
            next?.let { next = null; if (it is ModelFetch.Failed) fs.writeDurably(to + OnDeviceModelStore.PART, ByteArray(1)); return it }
            fs.writeDurably(to, ByteArray(bytes.toInt()))
            progress(bytes)
            return ModelFetch.Done
        }
        override fun deleteDir(dir: String): Boolean { asked += "delete $dir"; return true }
    }

    private val fs = InMemoryFileSystem()
    private val files = FakeFiles(fs)
    private val store = OnDeviceModelStore(fs, "/app/models", files)

    @Test
    fun fetchesEachFileOnceAndMarksItChecked() = runTest {
        assertEquals(ModelState.MISSING, store.state(asr))
        val seen = mutableListOf<Pair<Long, Long>>()
        assertEquals(ModelFetch.Done, store.fetch(asr) { done, all -> seen += done to all })
        assertEquals(ModelState.READY, store.state(asr))
        assertEquals("/app/models/asr-1/model.onnx", store.path(asr, asr.files[0]))
        assertEquals(sha, fs.read("/app/models/asr-1/model.onnx.sha256").decodeToString())
        assertEquals(6L to 6L, seen.last())
        assertTrue(seen.all { it.second == 6L })

        assertEquals(ModelFetch.Done, store.fetch(asr))
        assertEquals(listOf("https://x/m", "https://x/t"), files.asked, "a ready file is not fetched again")
    }

    @Test
    fun aFailedFileLeavesThePartForTheNextTry() = runTest {
        files.next = ModelFetch.Failed("HTTP 503")
        assertEquals(ModelFetch.Failed("HTTP 503"), store.fetch(asr))
        assertEquals(ModelState.PARTIAL, store.state(asr))
        assertEquals(ModelFetch.Done, store.fetch(asr))
        assertEquals(ModelState.READY, store.state(asr))
    }

    @Test
    fun aFailedFileIsTriedFromItsMirrorWithTheSameChecks() = runTest {
        val mirrored = OnDeviceModel("vad-2", OnDeviceModel.VAD, files = listOf(ModelFile("vad.onnx", "https://x/v", 3, sha, mirror = "https://y/v")))
        files.next = ModelFetch.Failed("HTTP 404")
        assertEquals(ModelFetch.Done, store.fetch(mirrored))
        assertEquals(listOf("https://x/v", "https://y/v"), files.asked, "the mirror only after the main copy failed")
        assertEquals(ModelState.READY, store.state(mirrored))

        files.asked.clear()
        files.next = ModelFetch.Failed("HTTP 503")
        assertEquals(ModelFetch.Failed("HTTP 503"), store.fetch(vad), "no mirror, no second try")
        assertEquals(listOf("https://x/v"), files.asked)
    }

    @Test
    fun storageTroubleIsAFailedFetchAndAnUnreadableFolderIsNotReady() = runTest {
        var broken = true
        val flaky = object : FileSystem by fs {
            override fun writeDurably(path: String, bytes: ByteArray) {
                if (broken && path.endsWith(OnDeviceModelStore.MARK)) error("disk full")
                fs.writeDurably(path, bytes)
            }
            override fun exists(path: String): Boolean = if (broken) throw IllegalStateException("no access") else fs.exists(path)
        }
        val store = OnDeviceModelStore(flaky, "/app/models", FakeFiles(fs))
        assertEquals(ModelState.PARTIAL, store.state(vad), "an unreadable folder is not ready")
        assertEquals(ModelFetch.Failed("disk full"), store.fetch(vad), "the mark could not be written")
        broken = false
        assertEquals(ModelFetch.Done, store.fetch(vad))
        assertEquals(ModelState.READY, store.state(vad))
    }

    @Test
    fun aWrongSizeOrMarkIsNotReady() = runTest {
        store.fetch(vad)
        assertTrue(store.ready(listOf(vad)))
        fs.writeDurably("/app/models/vad-1/vad.onnx", ByteArray(2)) // changed on disk
        assertEquals(ModelState.PARTIAL, store.state(vad))
        fs.writeDurably("/app/models/vad-1/vad.onnx", ByteArray(3))
        fs.writeDurably("/app/models/vad-1/vad.onnx.sha256", "b".repeat(64).encodeToByteArray()) // the pin changed
        assertFalse(store.ready(listOf(vad)))
        assertFalse(store.ready(emptyList()))
    }

    @Test
    fun deleteRemovesOnlyTheModelFolder() {
        assertTrue(store.delete(asr))
        assertEquals(listOf("delete /app/models/asr-1"), files.asked)
    }

    @Test
    fun theCatalogKeepsOnlySafeModels() {
        val bad = listOf(
            vad.copy(id = "../up"),
            vad.copy(id = "a", files = listOf(ModelFile("../x.onnx", "https://x/v", 3, sha))),
            vad.copy(id = "b", files = listOf(ModelFile("x.onnx", "http://x/v", 3, sha))),
            vad.copy(id = "c", files = listOf(ModelFile("x.onnx", "https://x/v", 0, sha))),
            vad.copy(id = "d", files = listOf(ModelFile("x.onnx", "https://x/v", 3, "abc"))),
            vad.copy(id = "e", files = emptyList()),
        )
        val catalog = OnDeviceCatalog("engine", listOf(asr, vad, vad.copy(name = "again")) + bad).safe()
        assertEquals(listOf("asr-1", "vad-1"), catalog.models.map { it.id })
        assertEquals(listOf(asr, vad), catalog.asrPair)
        assertEquals(6L, asr.bytes)
        assertEquals(emptyList(), OnDeviceCatalog(models = listOf(asr)).asrPair, "the recognizer without its VAD cannot run")
    }

    @Test
    fun aVoiceSampleIsFetchedOnceApartFromTheModelAndAFailureIsNull() = runTest {
        val voice = OnDeviceModel("voice-1", OnDeviceModel.TTS, files = listOf(ModelFile("v.onnx", "https://x/v1", 5, sha)),
            sample = ModelFile("voice-1.sample.wav", "https://x/s", 7, sha))
        files.next = ModelFetch.Failed("offline")
        assertEquals(null, store.sample(voice), "not fetched: nothing to play")
        assertEquals("/app/models/samples/voice-1.sample.wav", store.sample(voice))
        assertEquals("/app/models/samples/voice-1.sample.wav", store.sample(voice))
        assertEquals(listOf("https://x/s", "https://x/s"), files.asked, "a sample here is not fetched again")
        assertEquals(ModelState.MISSING, store.state(voice), "the sample is not the voice")
        assertEquals(5L, voice.bytes)
        assertEquals(null, store.sample(vad), "no sample")
    }

    @Test
    fun aBadSampleIsDroppedAndItsVoiceKept() {
        val voice = OnDeviceModel("voice-1", OnDeviceModel.TTS, files = listOf(ModelFile("v.onnx", "https://x/v1", 5, sha)))
        val samples = listOf(ModelFile("s.wav", "http://x/s", 7, sha), ModelFile("s.mp3", "https://x/s", 7, sha), ModelFile("s.wav", "https://x/s", 3_000_000, sha))
        samples.forEach { bad -> assertEquals(listOf(voice), OnDeviceCatalog(models = listOf(voice.copy(sample = bad))).safe().models, bad.toString()) }
        val good = voice.copy(sample = ModelFile("s.wav", "https://x/s", 7, sha))
        assertEquals(listOf(good), OnDeviceCatalog(models = listOf(good)).safe().models)
        assertEquals(emptyList(), OnDeviceCatalog(models = listOf(voice.copy(id = OnDeviceModelStore.SAMPLES))).safe().models, "the samples folder is no model")
    }

    @Test
    fun voiceRemovalNeedsSpleeterUvrAndTheVadInThatOrder() {
        val spleeter = OnDeviceModel("spleeter", OnDeviceModel.SEPARATION, files = listOf(ModelFile("vocals.int8.onnx", "https://x/a", 1, sha), ModelFile("accompaniment.int8.onnx", "https://x/b", 1, sha)))
        val uvr = OnDeviceModel("uvr", OnDeviceModel.SEPARATION, files = listOf(ModelFile("UVR_MDXNET_9482.onnx", "https://x/c", 1, sha)))
        assertEquals(listOf(spleeter, uvr, vad), OnDeviceCatalog(models = listOf(asr, uvr, vad, spleeter)).voiceRemoval)
        assertEquals(emptyList(), OnDeviceCatalog(models = listOf(spleeter, vad)).voiceRemoval, "no UVR, nothing")
        assertEquals(emptyList(), OnDeviceCatalog(models = listOf(spleeter, uvr)).voiceRemoval, "no VAD, nothing")
        assertEquals(emptyList(), OnDeviceCatalog(models = listOf(uvr, vad)).voiceRemoval, "no Spleeter, nothing")
    }
}
