package io.github.alalkipgen.autoflow.platform

import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModel
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineNemoEncDecCtcModelConfig
import com.k2fsa.sherpa.onnx.OfflineOmnilingualAsrCtcModelConfig
import com.k2fsa.sherpa.onnx.OfflineQwen3AsrModelConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig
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
    /**
     * The model family ([OnDeviceModel.kind]); a transducer's [model] is its encoder, with [decoder] and [joiner]. For
     * Qwen3-ASR [model] is the encoder, with [decoder] and the conv [frontend], and [tokens] is the folder of its tokenizer.
     */
    private val kind: String = OnDeviceModel.SENSE_VOICE,
    private val decoder: String = "",
    private val joiner: String = "",
    private val frontend: String = "",
) : OnDeviceSpeech {
    private val gate = EngineGate("The on-device speech engine was closed") { release() }
    private var recognizer: OfflineRecognizer? = null
    private var recognizerLang: String? = null
    private var vad: Vad? = null

    override suspend fun transcribe(samples: ShortArray, rate: Int, lang: String?): List<HeardLine> = gate.run {
        require(rate == OnDeviceSpeech.RATE) { "On-device speech needs ${OnDeviceSpeech.RATE} Hz sound, not $rate" }
        withContext(Dispatchers.Default) {
            val tokenFiles = if (kind == OnDeviceModel.QWEN3_ASR) QWEN3_TOKENIZER.map { File(tokens, it).path } else listOf(tokens)
            check((listOf(model, vadModel) + tokenFiles + listOf(decoder, joiner, frontend).filter { it.isNotEmpty() }).all { File(it).isFile }) {
                "The on-device model files are missing"
            }
            val rec = recognizer(if (kind == OnDeviceModel.WHISPER) whisperLanguage(lang) else senseVoiceLanguage(lang))
            val stretches = stretches(samples)
            val out = ArrayList<HeardLine>()
            for (cut in SpeechCuts.cuts(stretches, samples.size, rate, tuning)) {
                ensureActive()
                val read = cut.readEnd - cut.readStart
                val sound = FloatArray(read + if (kind == OnDeviceModel.WHISPER) maxOf(0, WHISPER_SAMPLES - read) else 0) {
                    if (it < read) samples[cut.readStart + it] / 32768f else 0f
                }
                val stream = rec.createStream()
                try {
                    stream.acceptWaveform(sound, rate)
                    rec.decode(stream)
                    val r = rec.getResult(stream)
                    val text = r.text.trim()
                    if (text.isNotEmpty()) {
                        val words = tokens(r.tokens, r.timestamps, ms(cut.readStart, rate))
                        val end = ms(cut.vadEnd, rate)
                        // The line starts no earlier than its first token: the padded VAD edge alone started lines early.
                        val start = maxOf(ms(cut.lineStart, rate), minOf(words.firstOrNull()?.startMs ?: 0L, end))
                        out += SpeechCuts.split(HeardLine(start, end, text, heardLanguage(r.lang), words), tuning.maxSpeechMs.toLong())
                    }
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
        val family = OfflineModelConfig.builder().setTokens(if (kind == OnDeviceModel.QWEN3_ASR) "" else tokens).setNumThreads(threads).setDebug(false)
        when (kind) {
            OnDeviceModel.NEMO_TRANSDUCER -> family.setModelType("nemo_transducer")
                .setTransducer(OfflineTransducerModelConfig.builder().setEncoder(model).setDecoder(decoder).setJoiner(joiner).build())
            OnDeviceModel.NEMO_CTC -> family.setNemo(OfflineNemoEncDecCtcModelConfig.builder().setModel(model).build())
            OnDeviceModel.OMNILINGUAL_CTC -> family.setOmnilingual(OfflineOmnilingualAsrCtcModelConfig.builder().setModel(model).build())
            OnDeviceModel.WHISPER -> family.setWhisper(
                OfflineWhisperModelConfig.builder().setEncoder(model).setDecoder(decoder).setLanguage(lang).setTask("transcribe").build(),
            )
            OnDeviceModel.QWEN3_ASR -> family.setQwen3Asr(
                OfflineQwen3AsrModelConfig.builder().setConvFrontend(frontend).setEncoder(model).setDecoder(decoder).setTokenizer(tokens).build(),
            )
            else -> family.setSenseVoice(OfflineSenseVoiceModelConfig.builder().setModel(model).setLanguage(lang).setInverseTextNormalization(true).build())
        }
        val config = OfflineRecognizerConfig.builder()
            .setOfflineModelConfig(family.build())
            .setDecodingMethod("greedy_search").build()
        return OfflineRecognizer(config).also { recognizer = it; recognizerLang = lang }
    }

    private fun vadConfig(): VadModelConfig = VadModelConfig.builder()
        .setSileroVadModelConfig(
            SileroVadModelConfig.builder().setModel(vadModel).setThreshold(tuning.threshold)
                .setMinSilenceDuration(tuning.minSilenceMs / 1000f).setMinSpeechDuration(tuning.minSpeechMs / 1000f)
                .setMaxSpeechDuration(tuning.readMaxMs / 1000f).setWindowSize(WINDOW).build(),
        )
        .setSampleRate(OnDeviceSpeech.RATE).setNumThreads(1).setDebug(false).build()

    companion object {
        private fun ms(sample: Int, rate: Int): Long = sample.toLong() * 1000 / rate

        /** Silero VAD reads 512 samples (32 ms at 16 kHz) at a time. */
        const val WINDOW = 512

        /** The tokenizer files Qwen3-ASR reads from its folder. */
        val QWEN3_TOKENIZER = listOf("vocab.json", "merges.txt", "tokenizer_config.json")

        /** SenseVoice's own language names; anything else (Burmese, `auto`, null) lets the model detect. */
        val LANGUAGES = setOf("zh", "en", "ja", "ko", "yue")

        /** SenseVoice's tokens with their starts ([seconds] from the read sound's start at [fromMs]); none when they do not pair up. */
        fun tokens(tokens: Array<String>?, seconds: FloatArray?, fromMs: Long): List<io.github.alalkipgen.autoflow.core.text.TimedWord> {
            if (tokens == null || seconds == null || tokens.size != seconds.size) return emptyList()
            return tokens.indices.map { io.github.alalkipgen.autoflow.core.text.TimedWord(fromMs + (seconds[it] * 1000).toLong(), 0, tokens[it]) }
        }

        fun senseVoiceLanguage(lang: String?): String = lang?.lowercase()?.takeIf { it in LANGUAGES } ?: "auto"

        /** Whisper is told the language it hears (it writes that language instead of guessing); `auto`, null or one it does not know → "" (it detects). */
        fun whisperLanguage(lang: String?): String = lang?.lowercase()?.takeIf { it in WHISPER_LANGUAGES } ?: ""

        /**
         * Whisper hears each cut followed by silence up to 29 s, as Whisper itself pads its 30 s window: the engine lets
         * it write at most 6 tokens per second of the sound it is given, too few for Thai or Hindi, where one letter can
         * take several tokens (an 8 s cut stopped after its first few words).
         */
        const val WHISPER_SAMPLES = 29 * OnDeviceSpeech.RATE

        /** The transcript languages Whisper knows (Burmese it reads poorly, so it detects there too). */
        val WHISPER_LANGUAGES = setOf("en", "zh", "yue", "ja", "ko", "th", "hi")

        /** `<|en|>` → `en`; empty or unknown → null. */
        fun heardLanguage(tag: String?): String? = tag?.trim()?.removePrefix("<|")?.removeSuffix("|>")?.lowercase()?.takeIf { it in LANGUAGES }

        /** The engine's own version (the native library is loaded for it): `2.0.1` for the pinned engine. */
        fun engineVersion(): String = VersionInfo.getVersion()

        /**
         * Two cores left to the app, 2 … 4 threads: the phone stays usable and a desktop is not faster
         * for more; a 2-core machine uses both.
         */
        fun defaultThreads(cores: Int = Runtime.getRuntime().availableProcessors()): Int = (cores - 2).coerceIn(2, 4)

        /**
         * The on-device pair of [catalog] for [lang] ([model] = the speech model picked for it) from [store], or null until
         * both are downloaded and checked.
         */
        fun from(store: OnDeviceModelStore, catalog: OnDeviceCatalog, tuning: VadTuning = VadTuning(), lang: String? = null,
            model: String? = null): SherpaSpeech? {
            val pair = catalog.asrPairFor(lang, model).takeIf { store.ready(it) } ?: return null
            val (asr, vad) = pair
            val vadFile = vad.files.firstOrNull { it.name.endsWith(".onnx") } ?: return null
            val files = modelFiles(asr.kind, asr.files.map { it.name }) ?: return null
            val path = { name: String -> if (name.isEmpty()) "" else store.path(asr, asr.files.first { it.name == name }) }
            return of(asr.kind, files.map(path), store.path(vad, vadFile), tuning.forKind(asr.kind))
        }

        /**
         * The engine for [kind] from [modelFiles]'s list as paths; Qwen3-ASR's tokens path (its `vocab.json`) becomes its
         * folder and the last path its conv frontend.
         */
        fun of(kind: String, paths: List<String>, vadModel: String, tuning: VadTuning): SherpaSpeech =
            if (kind == OnDeviceModel.QWEN3_ASR) {
                SherpaSpeech(paths[0], File(paths[1]).parent.orEmpty(), vadModel, tuning, kind = kind, decoder = paths[2], frontend = paths[3])
            } else {
                SherpaSpeech(paths[0], paths[1], vadModel, tuning, kind = kind, decoder = paths[2], joiner = paths[3])
            }

        /**
         * [kind]'s files among [names]: model (a transducer's encoder), tokens, decoder and joiner ("" where the family
         * has none); null when one is missing. Qwen3-ASR: encoder, `vocab.json` (its tokenizer files sit beside it),
         * decoder and the conv frontend.
         */
        fun modelFiles(kind: String, names: List<String>): List<String>? {
            if (kind == OnDeviceModel.QWEN3_ASR) {
                if (!names.containsAll(QWEN3_TOKENIZER)) return null
                val part = { p: String -> names.firstOrNull { p in it && it.endsWith(".onnx") } }
                return listOf(part("encoder") ?: return null, QWEN3_TOKENIZER[0], part("decoder") ?: return null, part("frontend") ?: return null)
            }
            val tokens = names.firstOrNull { it.endsWith(".txt") } ?: return null
            if (kind == OnDeviceModel.NEMO_TRANSDUCER) {
                val part = { p: String -> names.firstOrNull { p in it && it.endsWith(".onnx") } }
                return listOf(part("encoder") ?: return null, tokens, part("decoder") ?: return null, part("joiner") ?: return null)
            }
            if (kind == OnDeviceModel.WHISPER) {
                val part = { p: String -> names.firstOrNull { p in it && it.endsWith(".onnx") } }
                return listOf(part("encoder") ?: return null, tokens, part("decoder") ?: return null, "")
            }
            return listOf(names.firstOrNull { it.endsWith(".onnx") } ?: return null, tokens, "", "")
        }
    }
}
