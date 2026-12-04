package io.github.alalkipgen.autoflow.ui.ondevice

import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.ondevice.ModelFetch
import io.github.alalkipgen.autoflow.core.ondevice.ModelFile
import io.github.alalkipgen.autoflow.core.ondevice.ModelFiles
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceCatalog
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModel
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModelStore
import io.github.alalkipgen.autoflow.core.ondevice.VoiceRemoval
import io.github.alalkipgen.autoflow.media.audio.VoiceRemovalJob
import io.github.alalkipgen.autoflow.media.render.MemoryReader
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

/** F5 U-6a (D-217): voice removal is offered only with its three models here and enough free memory. */
class VoiceRemovalsTest {
    private val sha = "b".repeat(64)
    private val spleeter = OnDeviceModel(
        "spleeter", OnDeviceModel.SEPARATION,
        files = listOf(ModelFile("vocals.int8.onnx", "https://x/v", 4, sha), ModelFile("accompaniment.int8.onnx", "https://x/a", 4, sha)),
    )
    private val uvr = OnDeviceModel("uvr", OnDeviceModel.SEPARATION, files = listOf(ModelFile("UVR_MDXNET_9482.onnx", "https://x/u", 6, sha)))
    private val vad = OnDeviceModel("vad", OnDeviceModel.VAD, files = listOf(ModelFile("silero_vad.onnx", "https://x/s", 2, sha)))
    private val catalog = OnDeviceCatalog(models = listOf(vad, uvr, spleeter))

    private class Files(val fs: InMemoryFileSystem) : ModelFiles {
        val asked = mutableListOf<String>()
        var failOn: String? = null
        override suspend fun download(url: String, to: String, bytes: Long, sha256: String, progress: (Long) -> Unit): ModelFetch {
            asked += url
            if (url == failOn) { failOn = null; return ModelFetch.Failed("HTTP 503") }
            fs.writeDurably(to, ByteArray(bytes.toInt()))
            progress(bytes)
            return ModelFetch.Done
        }
        override fun deleteDir(dir: String) = true
    }

    private val fs = InMemoryFileSystem()
    private val files = Files(fs)
    private val store = OnDeviceModelStore(fs, "/app/models", files)

    @Test
    fun noEngineOrNoModelSetMeansNothingToOffer() = runTest {
        assertEquals(VoiceRemovalStatus.Unavailable, VoiceRemovals(null, { catalog }, null, this).status.value)
        val noUvr = VoiceRemovals(store, { OnDeviceCatalog(models = listOf(spleeter, vad)) }, null, this)
        assertEquals(VoiceRemovalStatus.Unavailable, noUvr.status.value)
        assertNull(noUvr.download())
        assertNull(noUvr.task("in.mp4", 10, 1000))
    }

    @Test
    fun downloadsAllThreeThenIsReadyAndMakesTheTask() = runTest {
        val r = VoiceRemovals(store, { catalog }, null, this)
        assertEquals(VoiceRemovalStatus.NeedsDownload(16, 16, started = false), r.status.value)
        assertNull(r.task("in.mp4", 10, 1000), "no task before the models are here")

        assertNotNull(r.download()).join()
        assertEquals(VoiceRemovalStatus.Ready, r.status.value)
        assertEquals(listOf("https://x/v", "https://x/a", "https://x/u", "https://x/s"), files.asked, "Spleeter, UVR, then the VAD")

        val task = assertNotNull(r.task("media/in.mp4", 10, 1000))
        assertEquals(VoiceRemovalJob.KIND, task.kind)
        assertTrue(task.output.startsWith(VoiceRemovalJob.DIR + "/") && task.output.endsWith("-music.m4a"))
        val job = assertNotNull(VoiceRemovalJob.parse(task.args))
        assertEquals("media/in.mp4", job.source)
        assertEquals("/app/models/spleeter/vocals.int8.onnx", job.vocals)
        assertEquals("/app/models/spleeter/accompaniment.int8.onnx", job.accompaniment)
        assertEquals("/app/models/uvr/UVR_MDXNET_9482.onnx", job.uvr)
        assertEquals("/app/models/vad/silero_vad.onnx", job.vad)
        assertEquals(VoiceRemoval.OFFERED_DB, job.db)
        assertEquals(task.output.removeSuffix("-music.m4a") + "-voice.m4a", job.voice)

        assertEquals(task, r.task("media/in.mp4", 10, 1000), "the same film gives the same files")
        assertNotEquals(task.output, r.task("media/other.mp4", 10, 1000)?.output)
    }

    @Test
    fun aFailedDownloadSaysWhyAndTheNextTryFetchesOnlyWhatIsMissing() = runTest {
        files.failOn = "https://x/u"
        val r = VoiceRemovals(store, { catalog }, null, this)
        assertNotNull(r.download()).join()
        assertEquals(VoiceRemovalStatus.DownloadFailed("HTTP 503", 16), r.status.value)
        assertEquals(VoiceRemovalStatus.NeedsDownload(8, 16, started = false), r.refresh(), "UVR and the VAD are still to fetch")

        files.asked.clear()
        assertNotNull(r.download()).join()
        assertEquals(VoiceRemovalStatus.Ready, r.status.value)
        assertEquals(listOf("https://x/u", "https://x/s"), files.asked)
    }

    @Test
    fun tooLittleFreeMemoryIsSaidAndUnknownIsAllowed() = runTest {
        var free: Long? = VoiceRemoval.MEMORY_BYTES - 1
        val r = VoiceRemovals(store, { catalog }, MemoryReader { free }, this)
        assertNotNull(r.download()).join()
        assertEquals(VoiceRemovalStatus.LowMemory(VoiceRemoval.MEMORY_BYTES - 1), r.status.value)
        free = VoiceRemoval.MEMORY_BYTES
        assertEquals(VoiceRemovalStatus.Ready, r.refresh())
        free = null
        assertEquals(VoiceRemovalStatus.Ready, r.refresh())
    }
}
