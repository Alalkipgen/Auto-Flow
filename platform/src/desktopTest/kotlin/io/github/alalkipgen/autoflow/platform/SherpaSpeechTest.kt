package io.github.alalkipgen.autoflow.platform

import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.ondevice.ModelFetch
import io.github.alalkipgen.autoflow.core.ondevice.ModelFile
import io.github.alalkipgen.autoflow.core.ondevice.ModelFiles
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceCatalog
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModel
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModelStore
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceSpeech
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/**
 * The engine loads at its pinned version on every desktop CI runner (Linux and Windows). With the
 * real models in `AUTOFLOW_ON_DEVICE_MODELS` (the on-device workflow fetches them from the `models-1` mirror and the
 * upstream test clips), the four test clips are read in their language.
 */
class SherpaSpeechTest {
    @Test
    fun theNativeEngineLoadsAtThePinnedVersion() {
        assertEquals("2.0.1", SherpaSpeech.engineVersion())
    }

    @Test
    fun languagesMapToSenseVoiceNames() {
        assertEquals("auto", SherpaSpeech.senseVoiceLanguage(null))
        assertEquals("auto", SherpaSpeech.senseVoiceLanguage("my"))
        assertEquals("ja", SherpaSpeech.senseVoiceLanguage("JA"))
        assertEquals("Thai", SherpaSpeech.qwen3Language("th"))
        assertEquals("Hindi", SherpaSpeech.qwen3Language("HI"))
        assertNull(SherpaSpeech.qwen3Language("yue"), "told Cantonese it read worse, so it detects")
        assertNull(SherpaSpeech.qwen3Language("zh"))
        assertNull(SherpaSpeech.qwen3Language("my"), "a language Qwen3-ASR does not know is detected")
        assertNull(SherpaSpeech.qwen3Language(null))
        assertEquals("en", SherpaSpeech.heardLanguage("<|en|>"))
        assertNull(SherpaSpeech.heardLanguage("<|nospeech|>"))
        assertTrue(SherpaSpeech.defaultThreads() in 2..4)
        assertEquals(listOf(2, 2, 2, 4, 4, 4), listOf(1, 2, 4, 6, 8, 16).map { SherpaSpeech.defaultThreads(it) })
    }

    @Test
    fun nothingLoadsUntilBothModelsAreReady() {
        val fs = InMemoryFileSystem()
        val files = object : ModelFiles {
            override suspend fun download(url: String, to: String, bytes: Long, sha256: String, progress: (Long) -> Unit): ModelFetch {
                fs.writeDurably(to, ByteArray(bytes.toInt())); return ModelFetch.Done
            }
            override fun deleteDir(dir: String) = true
        }
        val sha = "a".repeat(64)
        val asr = OnDeviceModel("asr", OnDeviceModel.ASR, files = listOf(ModelFile("model.int8.onnx", "https://x/m", 2, sha), ModelFile("tokens.txt", "https://x/t", 1, sha)))
        val vad = OnDeviceModel("vad", OnDeviceModel.VAD, files = listOf(ModelFile("silero_vad.onnx", "https://x/v", 1, sha)))
        val store = OnDeviceModelStore(fs, "/m", files)
        val catalog = OnDeviceCatalog("sherpa-onnx 2.0.1", listOf(asr, vad))
        assertNull(SherpaSpeech.from(store, catalog))
        runBlocking { store.fetch(asr) }
        assertNull(SherpaSpeech.from(store, catalog), "the recognizer alone is not enough")
        runBlocking { store.fetch(vad) }
        assertNotNull(SherpaSpeech.from(store, catalog))
    }

    @Test
    fun theTestClipsAreReadInTheirLanguage() {
        val dir = System.getenv("AUTOFLOW_ON_DEVICE_MODELS")?.let(::File)?.takeIf { it.isDirectory } ?: return
        val speech = SherpaSpeech(File(dir, "model.int8.onnx").path, File(dir, "tokens.txt").path, File(dir, "silero_vad.onnx").path)
        try {
            for ((lang, words) in CLIPS) {
                val lines = runBlocking { speech.transcribe(wav16k(File(dir, "test_wavs/$lang.wav")), OnDeviceSpeech.RATE, null) }
                val text = lines.joinToString(" ") { it.text }
                println("on-device $lang: ${lines.map { "${it.startMs}-${it.endMs} ${it.lang} ${it.text}" }}")
                assertTrue(lines.isNotEmpty() && lines.all { it.lang == lang && it.endMs > it.startMs }, "$lang: $lines")
                // Compared without spaces: SenseVoice spaces Korean by its tokens ("조 금만 생각 을"), an on-device speech gate display finding.
                val plain = text.lowercase().replace(" ", "")
                assertTrue(words.all { it.replace(" ", "") in plain }, "$lang: \"$text\" lacks one of $words")
            }
        } finally {
            speech.close()
        }
    }

    internal companion object {
        /**
         * Words each upstream test clip says (`sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/test_wavs`). zh checks
         * the part after the first word: SenseVoice hears its homophone pair 开放 / 开饭 (kāifàng / kāifàn) either way
         * depending on the runner's CPU (Windows CI 开放, Linux 开饭 — same code, same models), so it cannot judge it.
         */
        val CLIPS = mapOf(
            "en" to listOf("tribal", "chieftain"),
            "zh" to listOf("时间早上9点至下午5点"),
            "ja" to listOf("うちの中学"),
            "ko" to listOf("조금만"),
        )

        /** A 16-bit mono 16 kHz WAV's samples (the data chunk). */
        fun wav16k(f: File): ShortArray {
            val b = ByteBuffer.wrap(f.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
            var p = 12
            while (p + 8 <= b.limit()) {
                val id = String(ByteArray(4) { b.get(p + it) })
                val size = b.getInt(p + 4)
                if (id == "fmt ") check(b.getShort(p + 10).toInt() == 1 && b.getInt(p + 12) == OnDeviceSpeech.RATE) { "${f.name}: not mono 16 kHz" }
                if (id == "data") return ShortArray(size / 2) { b.getShort(p + 8 + it * 2) }
                p += 8 + size + (size and 1)
            }
            error("${f.name}: no data chunk")
        }
    }
}
