package io.github.alalkipgen.autoflow.platform

import java.io.File
import kotlin.test.Test

/**
 * The OCR fix round's tuning run (never Tears of Steel): Sintel (AUTOFLOW_OCR_DEV_FILM, the 720p `.mkv`) with its own lines shown over
 * its first 750 s and made-up film text in the band (`tools/ocr-dev/`, from `ocr-dev-set.py`), read as the OCR gate bench
 * reads (`OnDeviceOcrBenchTest.run`). Skipped unless AUTOFLOW_OCR_DEV_FILM, AUTOFLOW_ON_DEVICE_MODELS and
 * AUTOFLOW_OCR_ZH_FONT are set. Output `platform/build/ocr-dev/<lang>/`; `:ai` `SubtitleLinesTuneTest` scores it.
 */
class OnDeviceOcrDevTest {
    @Test
    fun onDeviceOcrDev() {
        val env = listOf("AUTOFLOW_OCR_DEV_FILM", "AUTOFLOW_ON_DEVICE_MODELS", "AUTOFLOW_OCR_ZH_FONT").associateWith { System.getenv(it)?.let(::File) }
        if (env.values.any { it?.exists() != true }) { println("OnDeviceOcrDev skipped (set ${env.keys.joinToString()})"); return }
        val models = env.getValue("AUTOFLOW_ON_DEVICE_MODELS")!!
        val film = env.getValue("AUTOFLOW_OCR_DEV_FILM")!!.absoluteFile
        val dev = File("../tools/ocr-dev").absoluteFile
        val signs = File(dev, "signs.ass").readLines().filter { it.startsWith("Dialogue:") }
        val out = File("build/ocr-dev").absoluteFile.apply { deleteRecursively(); mkdirs() }
        val ocr = PaddleOcr(File(models, "ppocrv5_det.onnx").path, File(models, "ppocrv5_rec.onnx").path, File(models, "ppocrv5_dict.txt").path)
        val (_, size) = OnDeviceOcrBenchTest.probe(film)
        val en = OnDeviceOcrBenchTest.fonts().first { io.github.alalkipgen.autoflow.media.render.FontInfo.parse(it.readBytes()) != null }
        val langs = (System.getenv("AUTOFLOW_OCR_DEV_LANGS") ?: "en,zh").split(',')
        try {
            for ((lang, font) in listOf("en" to en, "zh" to env.getValue("AUTOFLOW_OCR_ZH_FONT")!!).filter { it.first in langs }) {
                val report = OnDeviceOcrBenchTest.run(ocr, lang, film, size, 750_000, File(dev, "sintel-$lang-dense.srt"), font, File(out, lang), signs)
                println("on-device ocr dev $lang: $report")
            }
        } finally {
            ocr.close()
        }
    }
}
