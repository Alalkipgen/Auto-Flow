package io.github.alalkipgen.autoflow.ui.subtitles

import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.ondevice.HeardLine
import io.github.alalkipgen.autoflow.core.ondevice.ModelFetch
import io.github.alalkipgen.autoflow.core.ondevice.ModelFile
import io.github.alalkipgen.autoflow.core.ondevice.ModelFiles
import io.github.alalkipgen.autoflow.core.ondevice.OcrLine
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceCatalog
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceEngines
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModel
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModelStore
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceOcr
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceSpeech
import io.github.alalkipgen.autoflow.core.ondevice.RgbImage
import io.github.alalkipgen.autoflow.media.audio.SpanPcm
import io.github.alalkipgen.autoflow.ui.ondevice.OcrOnDevice
import io.github.alalkipgen.autoflow.ui.ondevice.SpeechOnDevice
import kotlinx.coroutines.CoroutineScope

/**
 * On-device fakes: the on-device models (fetched into [fs] on Download), a speech engine that hears one line per chunk
 * ([heard]: each chunk's start) and an OCR engine that reads [truth] at each strip's time — the strip cutter writes
 * that time into the first 8 bytes of every strip ([read]: each strip read).
 */
internal class OnDeviceFakes(private val fs: InMemoryFileSystem, private val truth: (Long) -> String = { "" }, qwen: Boolean = false) {
    val heard = mutableListOf<Long>()
    /** The speech model each hearing used. */
    val heardWith = mutableListOf<String>()
    val read = mutableListOf<Long>()
    private val sha = "f".repeat(64)
    val catalog = OnDeviceCatalog(models = listOf(
        OnDeviceModel("sense-voice", OnDeviceModel.ASR, "SenseVoice Small", license = "FunASR Model License 1.1", files = listOf(ModelFile("model.int8.onnx", "https://x/asr", 4, sha)),
            gate = mapOf("zh" to "default", "ja" to "below"),
            bench = mapOf("ja" to io.github.alalkipgen.autoflow.core.ondevice.GateScore("CER", 8.8, 6.2, 3.2))),
        OnDeviceModel("silero-vad", OnDeviceModel.VAD, "Silero VAD", license = "MIT", files = listOf(ModelFile("silero_vad.onnx", "https://x/vad", 2, sha))),
        OnDeviceModel("pp-ocr", OnDeviceModel.OCR, "PP-OCRv5 mobile", license = "Apache-2.0", files = listOf(ModelFile("det.onnx", "https://x/det", 3, sha)),
            gate = mapOf("zh" to "default", "en" to "below"))) +
        // Larger speech models (`qwen = true`): Qwen3-ASR beside SenseVoice for Chinese and Parakeet alone for English, both
        // passed choices after Gemini.
        listOfNotNull(OnDeviceModel("qwen3-asr", OnDeviceModel.ASR, "Qwen3-ASR 0.6B", license = "Apache-2.0", kind = OnDeviceModel.QWEN3_ASR,
            files = listOf(ModelFile("qwen3-asr-encoder.onnx", "https://x/qwen", 9, sha)), gate = mapOf("zh" to "pass"),
            bench = mapOf("zh" to io.github.alalkipgen.autoflow.core.ondevice.GateScore("CER", 7.2, 39.1, 36.1))).takeIf { qwen },
            OnDeviceModel("parakeet", OnDeviceModel.ASR, "Parakeet TDT 0.6B v2", license = "CC-BY-4.0", kind = OnDeviceModel.NEMO_TRANSDUCER,
                files = listOf(ModelFile("parakeet-encoder.int8.onnx", "https://x/parakeet", 7, sha)), gate = mapOf("en" to "pass"),
                bench = mapOf("en" to io.github.alalkipgen.autoflow.core.ondevice.GateScore("WER", 4.7, 5.3, 2.3))).takeIf { qwen }))
    val store = OnDeviceModelStore(fs, "/app/models", object : ModelFiles {
        override suspend fun download(url: String, to: String, bytes: Long, sha256: String, progress: (Long) -> Unit): ModelFetch {
            fs.writeDurably(to, ByteArray(bytes.toInt())); progress(bytes); return ModelFetch.Done
        }
        override fun deleteDir(dir: String) = true
    })
    val engines = object : OnDeviceEngines {
        override fun speech(store: OnDeviceModelStore, catalog: OnDeviceCatalog, lang: String?, model: String?): OnDeviceSpeech? = if (!store.ready(catalog.asrPairFor(lang, model))) null else object : OnDeviceSpeech {
            override suspend fun transcribe(samples: ShortArray, rate: Int, lang: String?): List<HeardLine> {
                heard += samples.first().toLong() * 1_000
                heardWith += catalog.asrFor(lang, model)?.id.orEmpty()
                return listOf(HeardLine(500, 1_500, "第${heard.size}段", lang))
            }
            override fun close() {}
        }
        override fun ocr(store: OnDeviceModelStore, catalog: OnDeviceCatalog): OnDeviceOcr? =
            if (!store.ready(listOfNotNull(catalog.forTask(OnDeviceModel.OCR)))) null else object : OnDeviceOcr {
                override suspend fun lines(image: RgbImage): List<OcrLine> {
                    var at = 0L
                    for (b in 0 until 8) at = at or ((image.rgb[b].toLong() and 0xFF) shl (8 * b))
                    read += at
                    return listOfNotNull(truth(at).takeIf { it.isNotBlank() }?.let { OcrLine(it, image.width / 2 - 200, 150, image.width / 2 + 200, 190, 36, 0.95f) })
                }
                override fun close() {}
            }
    }

    fun speech(scope: CoroutineScope) = SpeechOnDevice(store, { catalog }, engines, scope)
    fun ocr(scope: CoroutineScope) = OcrOnDevice(store, { catalog }, engines, scope)

    /** A chunk's sound: one sample per second of it, the first one its start in seconds. */
    val pcm: suspend (String, Long, Long, String) -> SpanPcm.Result = { _, from, to, _ ->
        SpanPcm.Result.Read(ShortArray(((to - from) / 1_000).toInt().coerceAtLeast(1)) { (from / 1_000).toInt().toShort() }, 16_000)
    }

    val stripCutter = OcrStripCutter { _, start, _, picks, w, h, out, _ ->
        val bytes = ByteArray(picks.size * w * h * 3)
        picks.forEachIndexed { k, pick -> val at = start + pick * 500L; for (b in 0 until 8) bytes[k * w * h * 3 + b] = (at shr (8 * b)).toByte() }
        fs.writeDurably(out, bytes)
        null
    }
}
