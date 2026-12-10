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
import io.github.alalkipgen.autoflow.core.ondevice.SpeechCuts
import io.github.alalkipgen.autoflow.core.ondevice.VadTuning
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File

/**
 * [OnDeviceSpeech] on sherpa-onnx's Java API — one class for Android, Windows and Linux: the
 * Silero VAD finds the stretches of speech in a level-matched copy of the sound, SenseVoice reads each one from the
 * original sound with a little padding ([SpeechCuts], tuned on FLEURS dev). The recognizer is loaded on first use
 * (≈ 240 MB) and kept for the next call while the language stays the same. Calls run one at a time ([EngineGate]):
 * [close] returns at once and frees the models when no call runs, else as the running call ends; a call after it fails.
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
    private val gate = EngineGate("The on-device speech engine was closed") { release() }
    private var recognizer: OfflineRecognizer? = null
    private var recognizerLang: String? = null
    private var vad: Vad? = null

    override suspend fun transcribe(samples: ShortArray, rate: Int, lang: String?): List<HeardLine> = gate.run {
        require(rate == OnDeviceSpeech.RATE) { "On-device speech needs ${OnDeviceSpeech.RATE} Hz sound, not $rate" }
        withContext(Dispatchers.Default) {
            check(listOf(model, tokens, vadModel).all { File(it).isFile }) { "The on-device model files are missing" }
            val rec = recognizer(senseVoiceLanguage(lang))
            val stretches = stretches(samples)
            val out = ArrayList<HeardLine>()
            for (cut in SpeechCuts.cuts(stretches, samples.size, rate, tuning)) {
                ensureActive()
                val sound = FloatArray(cut.readEnd - cut.readStart) { samples[cut.readStart + it] / 32768f }
                val stream = rec.createStream()
                try {
                    stream.acceptWaveform(sound, rate)
                    rec.decode(stream)
                    val r = rec.getResult(stream)
                    val text = r.text.trim()
                    if (text.isNotEmpty()) out += HeardLine(ms(cut.lineStart, rate), ms(cut.vadEnd, rate), text, heardLanguage(r.lang),
                        tokens(r.tokens, r.timestamps, ms(cut.readStart, rate)))
                } finally {
                    stream.release()
                }
            }
            out
        }
    }

    /** Only the VAD (F3d-3 lowers the music under speech): the stretches (start, end) of [samples] at [OnDeviceSpeech.RATE]. */
    suspend fun stretchesOf(samples: ShortArray): List<Pair<Int, Int>> = gate.run {
        withContext(Dispatchers.Default) {
            check(File(vadModel).isFile) { "The on-device VAD model is missing" }
            stretches(samples)
        }
    }

    /** The VAD's stretches (start, end) over a level-matched copy of [samples] ([SpeechCuts.vadGain]); one VAD, reset per call. */
    private suspend fun stretches(samples: ShortArray): List<Pair<Int, Int>> = coroutineScope {
        val gain = SpeechCuts.vadGain(samples, tuning)
        val vad = this@SherpaSpeech.vad ?: Vad(vadConfig()).also { this@SherpaSpeech.vad = it }
        vad.reset()
        val found = ArrayList<Pair<Int, Int>>()
        fun drain() {
            while (!vad.empty()) {
                val seg = vad.front()
                val start = seg.start.toInt()
                found += start to start + seg.samples.size
                vad.pop()
            }
        }
        val window = FloatArray(WINDOW)
        var i = 0
        while (i < samples.size) {
            ensureActive()
            val n = minOf(WINDOW, samples.size - i)
            for (k in 0 until n) window[k] = (samples[i + k] * gain / 32768f).coerceIn(-1f, 1f)
            vad.acceptWaveform(if (n == WINDOW) window else window.copyOf(n))
            drain()
            i += n
        }
        vad.flush()
        drain()
        found
    }

    override fun close() = gate.close()

    private fun release() {
        closeRecognizer()
        vad?.release()
        vad = null
    }

    private fun closeRecognizer() {
        recognizer?.release()
        recognizer = null
        recognizerLang = null
    }

    private fun recognizer(lang: String): OfflineRecognizer {
        recognizer?.takeIf { recognizerLang == lang }?.let { return it }
        closeRecognizer()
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
        private fun ms(sample: Int, rate: Int): Long = sample.toLong() * 1000 / rate

        /** Silero VAD reads 512 samples (32 ms at 16 kHz) at a time. */
        const val WINDOW = 512

        /** SenseVoice's own language names; anything else (Burmese, `auto`, null) lets the model detect. */
        val LANGUAGES = setOf("zh", "en", "ja", "ko", "yue")

        /** SenseVoice's tokens with their starts ([seconds] from the read sound's start at [fromMs]); none when they do not pair up. */
        fun tokens(tokens: Array<String>?, seconds: FloatArray?, fromMs: Long): List<io.github.alalkipgen.autoflow.core.text.TimedWord> {
            if (tokens == null || seconds == null || tokens.size != seconds.size) return emptyList()
            return tokens.indices.map { io.github.alalkipgen.autoflow.core.text.TimedWord(fromMs + (seconds[it] * 1000).toLong(), 0, tokens[it]) }
        }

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
