package io.github.alalkipgen.autoflow.platform

import io.github.alalkipgen.autoflow.core.ondevice.BoxRead
import io.github.alalkipgen.autoflow.core.ondevice.OcrLine
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceCatalog
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModel
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModelStore
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceOcr
import io.github.alalkipgen.autoflow.core.ondevice.PpOcr
import io.github.alalkipgen.autoflow.core.ondevice.RgbImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File

/**
 * [OnDeviceOcr] with PP-OCRv5 mobile (Apache-2.0, RapidOCR's ONNX export) on sherpa-onnx's own ONNX Runtime
 * ([SharedOrt]) — one class for Android, Windows and Linux: the detector finds the lines, the recogniser reads
 * each ([PpOcr] does the steps around them). Both models (≈ 21 MB) load on first use and stay until [close]; reads run
 * one at a time. [from] gives null until the model store says the model is ready (size + SHA-256 at download).
 */
class PaddleOcr(
    private val det: String,
    private val rec: String,
    private val keys: String,
    private val threads: Int = SherpaSpeech.defaultThreads(),
) : OnDeviceOcr {
    private val gate = EngineGate("The on-device OCR engine was closed") { release() }
    private var loaded: Loaded? = null

    private class Loaded(val det: OrtModel, val rec: OrtModel, val keys: List<String>)

    override suspend fun lines(image: RgbImage): List<OcrLine> = gate.run {
        withContext(Dispatchers.Default) {
            val m = loaded ?: load().also { loaded = it }
            val (input, w, h) = PpOcr.detInput(image)
            val map = m.det.run(input, longArrayOf(1, 3, h.toLong(), w.toLong()))
            val boxes = PpOcr.boxes(map.data, map.shape.last().toInt(), map.shape[map.shape.size - 2].toInt(), image.width, image.height)
            val reads = boxes.mapNotNull { box ->
                ensureActive()
                val (x, rw) = PpOcr.recInput(image, box)
                val out = m.rec.run(x, longArrayOf(1, 3, PpOcr.REC_HEIGHT.toLong(), rw.toLong()))
                val (text, confidence) = PpOcr.decode(out.data, out.shape[1].toInt(), out.shape[2].toInt(), m.keys)
                BoxRead(box, text, confidence).takeIf { confidence >= PpOcr.MIN_CONFIDENCE && text.isNotBlank() }
            }
            PpOcr.lines(reads)
        }
    }

    private fun load(): Loaded {
        check(listOf(det, rec, keys).all { File(it).isFile }) { "The on-device OCR model files are missing" }
        val ort = SharedOrt.get()
        val d = ort.open(File(det).readBytes(), threads)
        return runCatching { Loaded(d, ort.open(File(rec).readBytes(), threads), PpOcr.keys(File(keys).readText())) }
            .getOrElse { d.close(); throw it }
    }

    /** Returns at once; the models are freed when no read runs, else as the running read ends ([EngineGate]). */
    override fun close() = gate.close()

    private fun release() {
        loaded?.let { it.det.close(); it.rec.close() }
        loaded = null
    }

    companion object {
        /** The OCR model of [catalog] from [store], or null until it is downloaded and checked. */
        fun from(store: OnDeviceModelStore, catalog: OnDeviceCatalog): PaddleOcr? {
            val model = catalog.forTask(OnDeviceModel.OCR)?.takeIf { store.ready(listOf(it)) } ?: return null
            val det = model.files.firstOrNull { it.name.endsWith("det.onnx") } ?: return null
            val rec = model.files.firstOrNull { it.name.endsWith("rec.onnx") } ?: return null
            val keys = model.files.firstOrNull { it.name.endsWith(".txt") } ?: return null
            return PaddleOcr(store.path(model, det), store.path(model, rec), store.path(model, keys))
        }
    }
}
