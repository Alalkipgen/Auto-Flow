package io.github.alalkipgen.autoflow.ui.ondevice

import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.ondevice.DeviceInfo
import io.github.alalkipgen.autoflow.core.ondevice.DeviceReader
import io.github.alalkipgen.autoflow.core.ondevice.Fit
import io.github.alalkipgen.autoflow.core.ondevice.HeardLine
import io.github.alalkipgen.autoflow.core.ondevice.ModelFetch
import io.github.alalkipgen.autoflow.core.ondevice.ModelFile
import io.github.alalkipgen.autoflow.core.ondevice.ModelFiles
import io.github.alalkipgen.autoflow.core.ondevice.OcrLine
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceCatalog
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceEngines
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModel
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceOffer
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModelStore
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceOcr
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceSpeech
import io.github.alalkipgen.autoflow.core.ondevice.RgbImage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

/**
 * On-device speech and OCR are offered only in a build with the engines, only for the languages their gate lists
 * (the default where it passed, a labeled choice where it is below the bar), and run only once their models are downloaded — on request, with progress; a failed fetch says
 * why and keeps what it fetched.
 */
class OnDeviceToolsTest {
    private val sha = "c".repeat(64)
    private val asr = OnDeviceModel("sense-voice", OnDeviceModel.ASR, files = listOf(ModelFile("model.int8.onnx", "https://x/asr", 8, sha), ModelFile("tokens.txt", "https://x/tok", 2, sha)),
        gate = mapOf("zh" to "default", "en" to "below", "ja" to "below", "ko" to "below", "xx" to "unknown"),
        bench = mapOf("en" to io.github.alalkipgen.autoflow.core.ondevice.GateScore("WER", 7.6, 5.3, 2.3)))
    private val vad = OnDeviceModel("silero-vad", OnDeviceModel.VAD, files = listOf(ModelFile("silero_vad.onnx", "https://x/vad", 2, sha)))
    private val ocr = OnDeviceModel("pp-ocr", OnDeviceModel.OCR, files = listOf(ModelFile("det.onnx", "https://x/det", 4, sha)), gate = mapOf("zh" to "default", "en" to "below"))
    private val catalog = OnDeviceCatalog(models = listOf(asr, vad, ocr))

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

    private val speechEngine = object : OnDeviceSpeech {
        override suspend fun transcribe(samples: ShortArray, rate: Int, lang: String?) = listOf(HeardLine(0, 1_000, "你好", "zh"))
        override fun close() {}
    }
    private val ocrEngine = object : OnDeviceOcr {
        override suspend fun lines(image: RgbImage) = emptyList<OcrLine>()
        override fun close() {}
    }
    private val engines = object : OnDeviceEngines {
        override fun speech(store: OnDeviceModelStore, catalog: OnDeviceCatalog, lang: String?, model: String?) = speechEngine.takeIf { store.ready(catalog.asrPair) }
        override fun ocr(store: OnDeviceModelStore, catalog: OnDeviceCatalog) = ocrEngine.takeIf { store.ready(listOfNotNull(catalog.forTask(OnDeviceModel.OCR))) }
    }

    @Test
    fun noEngineOrNoModelMeansNothingIsOffered() = runTest {
        val noEngine = SpeechOnDevice(store, { catalog }, null, this)
        assertEquals(ModelSetStatus.Unavailable, noEngine.status.value)
        assertFalse(noEngine.offers("zh"))
        assertNull(noEngine.download())
        assertNull(noEngine.engine())
        val noVad = SpeechOnDevice(store, { OnDeviceCatalog(models = listOf(asr)) }, engines, this)
        assertEquals(ModelSetStatus.Unavailable, noVad.status.value, "SenseVoice needs the VAD beside it")
        assertFalse(noVad.offers("zh"))
        assertFalse(OcrOnDevice(null, { catalog }, engines, this).offers("zh"))
    }

    @Test
    fun theDeviceCheckJudgesRamAgainstThePeakAndTurnsTheDownloadOffWhenShort() = runTest {
        val heavy = OnDeviceCatalog(models = listOf(asr.copy(peakRamMb = 1400), vad))
        val mb = 1024L * 1024
        var device = DeviceInfo(ramBytes = 1024 * mb, cores = 8, freeBytes = 1_000 * mb)
        val dirs = mutableListOf<String>()
        val speech = SpeechOnDevice(store, { heavy }, engines, this, DeviceReader { dirs += it; device })
        val off = assertNotNull(speech.deviceCheck())
        assertEquals(Fit.NO_MEMORY, off.fit); assertEquals(1400 * mb, off.needRamBytes); assertEquals(12, off.left)
        assertEquals(listOf("/app/models"), dirs, "free space is read where the models go")
        assertNull(speech.download(), "a device below the peak cannot start the download")
        assertNull(speech.lowMemoryNow(), "nothing to warn about before the models are here")
        assertTrue(files.asked.isEmpty())

        device = DeviceInfo(ramBytes = 4096 * mb, cores = 2, freeBytes = 1_000 * mb)
        assertEquals(Fit.SLOW, speech.deviceCheck()?.fit, "fewer than 4 cores runs, slowly")
        device = DeviceInfo(ramBytes = 4096 * mb, cores = 8, freeBytes = 10)
        assertEquals(Fit.NO_STORAGE, speech.deviceCheck()?.fit)
        device = DeviceInfo(ramBytes = 4096 * mb, cores = 8, freeBytes = 1_000 * mb)
        assertEquals(Fit.FITS, speech.deviceCheck()?.fit)
        assertNotNull(speech.download()).join()
        assertEquals(ModelSetStatus.Ready, speech.status.value)
        assertNull(speech.deviceCheck(), "nothing to judge once the models are here")
        assertNull(speech.lowMemoryNow(), "a computer reports no free memory")
        device = DeviceInfo(ramBytes = 4096 * mb, cores = 8, freeBytes = 1_000 * mb, phone = true, availBytes = 1_000 * mb)
        assertEquals(1_000 * mb to 1400 * mb, speech.lowMemoryNow(), "here, but a phone with less free now than the peak warns")
        device = device.copy(availBytes = 2_000 * mb)
        assertNull(speech.lowMemoryNow())
        assertNull(SpeechOnDevice(store, { heavy }, engines, this).deviceCheck(), "no reader, no judgement")
    }

    @Test
    fun theGateSaysWhereItIsOfferedAndTheModelsComeOnRequest() = runTest {
        val speech = SpeechOnDevice(store, { catalog }, engines, this)
        assertEquals(OnDeviceOffer.DEFAULT, speech.verdict("zh"))
        listOf("en", "ja", "ko").forEach { assertEquals(OnDeviceOffer.BELOW, speech.verdict(it), "$it is a labeled choice") }
        listOf("my", "xx", "auto", null).forEach { assertFalse(speech.offers(it), "$it is not offered (no verdict)") }
        assertEquals(7.6, speech.score("en")?.error)
        assertNull(speech.score("zh"), "no score pinned, none shown")
        assertEquals(ModelSetStatus.NeedsDownload(12, 12, started = false), speech.status.value)
        assertFalse(speech.ready)
        assertNull(speech.engine(), "no engine before the models are here")
        assertTrue(files.asked.isEmpty(), "nothing is fetched by itself")

        assertNotNull(speech.download()).join()
        assertEquals(ModelSetStatus.Ready, speech.status.value)
        assertEquals(listOf("https://x/asr", "https://x/tok", "https://x/vad"), files.asked)
        assertSame(speechEngine, speech.engine())
        assertTrue(speech.ready)

        val read = OcrOnDevice(store, { catalog }, engines, this)
        assertTrue(read.offers("zh"))
        assertEquals(OnDeviceOffer.BELOW, read.verdict("en"), "English burned-in subtitles are a labeled choice")
        assertEquals(listOf("zh", "en"), read.gateLanguages())
        assertEquals(ModelSetStatus.NeedsDownload(4, 4, started = false), read.status.value)
        assertNotNull(read.download()).join()
        assertSame(ocrEngine, read.engine())
    }

    @Test
    fun aFailedDownloadSaysWhyAndTheNextTryFetchesOnlyWhatIsMissing() = runTest {
        files.failOn = "https://x/vad"
        val speech = SpeechOnDevice(store, { catalog }, engines, this)
        assertNotNull(speech.download()).join()
        assertEquals(ModelSetStatus.DownloadFailed("HTTP 503", 12), speech.status.value)
        assertEquals(ModelSetStatus.NeedsDownload(2, 12, started = false), speech.refresh(), "only the VAD is still to fetch")
        files.asked.clear()
        assertNotNull(speech.download()).join()
        assertEquals(listOf("https://x/vad"), files.asked)
        assertEquals(ModelSetStatus.Ready, speech.status.value)
    }

    /** Screens ask `ready` on every frame: it reads no file; [OnDeviceModelSet.refresh] reads them again. */
    @Test
    fun readyReadsNoFileAndRefreshReadsThemAgain() = runTest {
        val speech = SpeechOnDevice(store, { catalog }, engines, this)
        assertNotNull(speech.download()).join()
        fs.failWhen = { op, _ -> op == "read" }
        assertTrue(speech.ready, "the last read, not a new one")
        assertNotEquals(ModelSetStatus.Ready, speech.refresh())
        assertFalse(speech.ready)
    }

    @Test
    fun theCardsLanguagePicksItsSpeechModel() = runTest {
        val parakeet = OnDeviceModel("parakeet", OnDeviceModel.ASR, files = listOf(ModelFile("parakeet-encoder.onnx", "https://x/enc", 30, sha)),
            gate = mapOf("en" to "pass"), bench = mapOf("en" to io.github.alalkipgen.autoflow.core.ondevice.GateScore("WER", 4.7, 5.3, 2.3)),
            kind = OnDeviceModel.NEMO_TRANSDUCER)
        val two = OnDeviceCatalog(models = listOf(asr, vad, parakeet))
        val speech = SpeechOnDevice(store, { two }, engines, this)
        assertEquals(OnDeviceOffer.PASS, speech.verdict("en"), "the better model's verdict")
        assertEquals(4.7, speech.score("en")?.error)
        assertEquals(OnDeviceOffer.DEFAULT, speech.verdict("zh"))
        assertEquals(ModelSetStatus.NeedsDownload(12, 12, started = false), speech.status.value)
        speech.use("en")
        assertEquals(listOf("parakeet", "silero-vad"), speech.models.map { it.id })
        assertEquals(ModelSetStatus.NeedsDownload(32, 32, started = false), speech.status.value)
        speech.use("zh")
        assertEquals(listOf("sense-voice", "silero-vad"), speech.models.map { it.id })
    }

    @Test
    fun aPickedSpeechModelIsWhatTheCardDownloadsAndJudges() = runTest {
        val qwen = OnDeviceModel("qwen", OnDeviceModel.ASR, files = listOf(ModelFile("qwen-encoder.onnx", "https://x/q", 90, sha)),
            gate = mapOf("zh" to "pass"), bench = mapOf("zh" to io.github.alalkipgen.autoflow.core.ondevice.GateScore("CER", 7.2, 39.1, 36.1)),
            kind = OnDeviceModel.QWEN3_ASR)
        val two = OnDeviceCatalog(models = listOf(qwen, asr, vad))
        val speech = SpeechOnDevice(store, { two }, engines, this)
        assertEquals(listOf("sense-voice", "qwen"), speech.options("zh").map { it.id }, "smallest first")
        assertEquals(listOf("sense-voice"), speech.options("en").map { it.id })
        assertEquals("sense-voice", speech.model("zh")?.id, "the default stays the language's own")
        assertEquals(OnDeviceOffer.PASS, speech.verdict("zh", "qwen"))
        assertEquals(7.2, speech.score("zh", "qwen")?.error)
        speech.use("zh", "qwen")
        assertEquals(listOf("qwen", "silero-vad"), speech.models.map { it.id })
        assertEquals(ModelSetStatus.NeedsDownload(92, 92, started = false), speech.status.value)
        speech.use("en", "qwen")
        assertEquals(listOf("sense-voice", "silero-vad"), speech.models.map { it.id }, "not offered for en: the language's own")
        assertEquals(emptyList(), SpeechOnDevice(store, { two }, null, this).options("zh"), "no engine, nothing offered")
    }
}
