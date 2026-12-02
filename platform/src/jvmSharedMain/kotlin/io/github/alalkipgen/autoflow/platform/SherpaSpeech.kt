package io.github.alalkipgen.autoflow.platform

import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import com.k2fsa.sherpa.onnx.VersionInfo
import io.github.alalkipgen.autoflow.core.ondevice.HeardLine
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceCatalog
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModelStore
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceSpeech
import io.github.alalkipgen.autoflow.core.ondevice.VadTuning
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/**
 * [OnDeviceSpeech] on sherpa-onnx's Java API (Phase 15 F3b, D-206) — one class for Android, Windows and Linux: the
 * Silero VAD cuts the sound into stretches of speech, SenseVoice reads each one. The recognizer is loaded on first use
 * (≈ 240 MB) and kept for the next call while the language stays the same; [close] frees it. Calls run one at a time.
 *
 * sherpa-onnx stops the process on a config it cannot load, so the files are checked here first: [from] gives null
 * until the model store says both models are ready (size + SHA-256 at download).
 */
class SherpaSpeech(
    private val model: String,
    private val tokens: String,
    private val vadModel: String,
    private val tuning: VadTuning = VadTuning(),
    private val threads: Int = defaultThreads(),
) : OnDeviceSpeech {
    private val lock = Mutex()
    private var recognizer: OfflineRecognizer? = null
    private var recognizerLang: String? = null

    override suspend fun transcribe(samples: ShortArray, rate: Int, lang: String?): List<HeardLine> = lock.withLock {
        require(rate == OnDeviceSpeech.RATE) { "On-device speech needs ${OnDeviceSpeech.RATE} Hz sound, not $rate" }
        withContext(Dispatchers.Default) {
            check(listOf(model, tokens, vadModel).all { File(it).isFile }) { "The on-device model files are missing" }
            val rec = recognizer(senseVoiceLanguage(lang))
            val vad = Vad(vadConfig())
            val out = ArrayList<HeardLine>()
            try {
                fun drain() {
                    while (!vad.empty()) {
                        val seg = vad.front()
                        val stream = rec.createStream()
                        try {
                            stream.acceptWaveform(seg.samples, rate)
                            rec.decode(stream)
                            val r = rec.getResult(stream)
                            val text = r.text.trim()
                            if (text.isNotEmpty()) {
                                val start = seg.start.toLong() * 1000 / rate
                                out += HeardLine(start, start + seg.samples.size.toLong() * 1000 / rate, text, heardLanguage(r.lang))
                            }
                        } finally {
                            stream.release()
                        }
                        vad.pop()
                    }
                }
                val window = FloatArray(WINDOW)
                var i = 0
                while (i < samples.size) {
                    ensureActive()
                    val n = minOf(WINDOW, samples.size - i)
                    for (k in 0 until n) window[k] = samples[i + k] / 32768f
                    vad.acceptWaveform(if (n == WINDOW) window else window.copyOf(n))
                    drain()
                    i += n
                }
                vad.flush()
                drain()
            } finally {
                vad.release()
            }
            out
        }
    }

    override fun close() {
        recognizer?.release()
        recognizer = null
        recognizerLang = null
    }

    private fun recognizer(lang: String): OfflineRecognizer {
        recognizer?.takeIf { recognizerLang == lang }?.let { return it }
        close()
        val config = OfflineRecognizerConfig.builder()
            .setOfflineModelConfig(
                OfflineModelConfig.builder()
                    .setSenseVoice(OfflineSenseVoiceModelConfig.builder().setModel(model).setLanguage(lang).setInverseTextNormalization(true).build())
                    .setTokens(tokens).setNumThreads(threads).setDebug(false).build(),
            )
            .setDecodingMethod("greedy_search").build()
        return OfflineRecognizer(config).also { recognizer = it; recognizerLang = lang }
    }

    private fun vadConfig(): VadModelConfig = VadModelConfig.builder()
        .setSileroVadModelConfig(
            SileroVadModelConfig.builder().setModel(vadModel).setThreshold(tuning.threshold)
                .setMinSilenceDuration(tuning.minSilenceMs / 1000f).setMinSpeechDuration(tuning.minSpeechMs / 1000f)
                .setMaxSpeechDuration(tuning.maxSpeechMs / 1000f).setWindowSize(WINDOW).build(),
        )
        .setSampleRate(OnDeviceSpeech.RATE).setNumThreads(1).setDebug(false).build()

    companion object {
        /** Silero VAD reads 512 samples (32 ms at 16 kHz) at a time. */
        const val WINDOW = 512

        /** SenseVoice's own language names; anything else (Burmese, `auto`, null) lets the model detect. */
        val LANGUAGES = setOf("zh", "en", "ja", "ko", "yue")

        fun senseVoiceLanguage(lang: String?): String = lang?.lowercase()?.takeIf { it in LANGUAGES } ?: "auto"

        /** `<|en|>` → `en`; empty or unknown → null. */
        fun heardLanguage(tag: String?): String? = tag?.trim()?.removePrefix("<|")?.removeSuffix("|>")?.lowercase()?.takeIf { it in LANGUAGES }

        /** The engine's own version (the native library is loaded for it): `2.0.1` for the pinned engine. */
        fun engineVersion(): String = VersionInfo.getVersion()

        /** Half the cores, 1 … 4: the phone stays usable and a desktop is not slower for more (RTF ≈ 0.04 on 2 cores). */
        fun defaultThreads(): Int = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(1, 4)

        /** The on-device pair of [catalog] from [store], or null until both are downloaded and checked. */
        fun from(store: OnDeviceModelStore, catalog: OnDeviceCatalog, tuning: VadTuning = VadTuning()): SherpaSpeech? {
            val pair = catalog.asrPair.takeIf { store.ready(it) } ?: return null
            val (asr, vad) = pair
            val model = asr.files.firstOrNull { it.name.endsWith(".onnx") } ?: return null
            val tokens = asr.files.firstOrNull { it.name.endsWith(".txt") } ?: return null
            val vadFile = vad.files.firstOrNull { it.name.endsWith(".onnx") } ?: return null
            return SherpaSpeech(store.path(asr, model), store.path(asr, tokens), store.path(vad, vadFile), tuning)
        }
    }
}
