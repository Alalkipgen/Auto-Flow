package io.github.alalkipgen.autoflow.platform

import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.ondevice.ModelFetch
import io.github.alalkipgen.autoflow.core.ondevice.ModelFile
import io.github.alalkipgen.autoflow.core.ondevice.ModelFiles
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceCatalog
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModel
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModelStore
import io.github.alalkipgen.autoflow.core.ondevice.RgbImage
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Font
import java.awt.GraphicsEnvironment
import java.awt.RenderingHints
import java.awt.font.TextLayout
import java.awt.geom.AffineTransform
import java.awt.image.BufferedImage
import java.io.File
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/**
 * Phase 15 F4b. With the real PP-OCRv5 mobile models in `AUTOFLOW_ON_DEVICE_MODELS` (the `on-device` job and the
 * Windows job fetch them from the `models-1` mirror), subtitle bands drawn here — white text with a black outline on a
 * noisy dark picture — are read on sherpa-onnx's runtime. Chinese needs a CJK font on the runner (else it is skipped and
 * said so); the accuracy gate is G-OCR on the film (F4c, `docs/perf/ocr-on-device.md`).
 */
class PaddleOcrTest {
    @Test
    fun nothingLoadsUntilTheModelIsReady() {
        val fs = InMemoryFileSystem()
        val files = object : ModelFiles {
            override suspend fun download(url: String, to: String, bytes: Long, sha256: String, progress: (Long) -> Unit): ModelFetch {
                fs.writeDurably(to, ByteArray(bytes.toInt())); return ModelFetch.Done
            }
            override fun deleteDir(dir: String) = true
        }
        val sha = "a".repeat(64)
        val ocr = OnDeviceModel("ocr", OnDeviceModel.OCR, files = listOf("ppocrv5_det.onnx", "ppocrv5_rec.onnx", "ppocrv5_dict.txt").map { ModelFile(it, "https://x/$it", 1, sha) })
        val store = OnDeviceModelStore(fs, "/m", files)
        val catalog = OnDeviceCatalog("sherpa-onnx 2.0.1", listOf(ocr))
        assertNull(PaddleOcr.from(store, catalog))
        assertNull(PaddleOcr.from(store, OnDeviceCatalog()), "no OCR model in the catalog")
        runBlocking { store.fetch(ocr) }
        assertNotNull(PaddleOcr.from(store, catalog))
    }

    @Test
    fun drawnSubtitlesAreRead() {
        val dir = System.getenv("AUTOFLOW_ON_DEVICE_MODELS")?.let(::File)?.takeIf { File(it, "ppocrv5_rec.onnx").isFile } ?: return
        val ocr = PaddleOcr(File(dir, "ppocrv5_det.onnx").path, File(dir, "ppocrv5_rec.onnx").path, File(dir, "ppocrv5_dict.txt").path)
        try {
            val cjk = cjkFont(ZH)
            if (cjk == null) println("on-device ocr: no CJK font on this runner, Chinese skipped")
            val cases = listOfNotNull(
                listOf(EN) to Font(Font.SANS_SERIF, Font.BOLD, 1),
                cjk?.let { listOf(ZH) to it },
                cjk?.let { listOf(ZH_2, EN_2) to it },
                emptyList<String>() to Font(Font.SANS_SERIF, Font.BOLD, 1),
            )
            for ((lines, font) in cases) {
                val started = System.nanoTime()
                val text = runBlocking { ocr.read(band(lines, font)) }
                println("on-device ocr ${(System.nanoTime() - started) / 1_000_000} ms: ${text.replace("\n", " / ")}")
                assertEquals(lines.map(::plain), text.split('\n').map(::plain).filter { it.isNotEmpty() }, "read \"$text\"")
            }
        } finally {
            ocr.close()
        }
    }

    private companion object {
        const val EN = "Where are you going tonight?"
        const val ZH = "你好，今天我们去看电影吧"
        const val ZH_2 = "第3集 2026年"
        const val EN_2 = "He said: \"I don't know.\""

        /** Letters and digits only, lower case: punctuation and spacing are not what this test judges. */
        fun plain(s: String) = s.filter { it.isLetterOrDigit() }.lowercase()

        fun cjkFont(text: String): Font? {
            val families = GraphicsEnvironment.getLocalGraphicsEnvironment().availableFontFamilyNames.toList()
            val preferred = listOf("Noto Sans CJK SC", "Microsoft YaHei", "SimHei", "Noto Sans SC", "WenQuanYi Zen Hei", "Droid Sans Fallback")
            return (preferred.filter { it in families } + families).asSequence().map { Font(it, Font.BOLD, 1) }.firstOrNull { it.canDisplayUpTo(text) == -1 }
        }

        /** A 1280 × 170 subtitle band: [lines] centred, 44 px, white with a 3 px black outline, on dark noise. */
        fun band(lines: List<String>, font: Font): RgbImage {
            val w = 1280; val h = 170
            val img = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
            val random = Random(7)
            for (y in 0 until h) for (x in 0 until w) {
                val v = (40 + y / 4 + random.nextInt(30)).coerceAtMost(255)
                img.setRGB(x, y, Color(v, v + random.nextInt(10), v / 2 + 20).rgb)
            }
            val g = img.createGraphics()
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            val f = font.deriveFont(44f)
            lines.forEachIndexed { i, line ->
                val layout = TextLayout(line, f, g.fontRenderContext)
                val x = (w - layout.advance) / 2
                val y = h - 24f - (lines.size - 1 - i) * 58f
                val outline = layout.getOutline(AffineTransform.getTranslateInstance(x.toDouble(), y.toDouble()))
                g.color = Color.BLACK; g.stroke = BasicStroke(6f); g.draw(outline)
                g.color = Color.WHITE; g.fill(outline)
            }
            g.dispose()
            val rgb = ByteArray(w * h * 3)
            for (y in 0 until h) for (x in 0 until w) {
                val p = img.getRGB(x, y)
                val o = (y * w + x) * 3
                rgb[o] = (p shr 16).toByte(); rgb[o + 1] = (p shr 8).toByte(); rgb[o + 2] = p.toByte()
            }
            return RgbImage(w, h, rgb)
        }
    }
}
