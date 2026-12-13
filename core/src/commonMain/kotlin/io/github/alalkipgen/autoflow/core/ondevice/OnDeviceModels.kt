package io.github.alalkipgen.autoflow.core.ondevice

import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.core.io.joinPath
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * One file of an [OnDeviceModel]: where it is mirrored, its size and its SHA-256 (pinned). [mirror] is the same file in
 * the Model mirror, tried when [url] fails, with the same size and SHA-256.
 */
@Serializable
@SerialName("ModelFile")
data class ModelFile(val name: String, val url: String, val bytes: Long, val sha256: String, val mirror: String? = null)

/**
 * One language's bench result behind a gate verdict: [error] (per cent, [metric] such as `WER`, `CER` or
 * `missed lines`) against the [bar] the gate allows, and Gemini's own error on the same set where measured. [test]
 * names the test set and [clips] its size (Gemini read the same clips); [timed] of [lines] started within 0.3 s of the
 * reference, [geminiTimed] of Gemini's on the same lines. A cloned voice adds its voice [match] (the speaker-embedding
 * cosine of its takes against the reference clip) and the [matchBar] its gate set. A missing figure is left out of the
 * Detail sheet.
 */
@Serializable
@SerialName("GateScore")
data class GateScore(
    val metric: String,
    val error: Double,
    val bar: Double,
    val gemini: Double? = null,
    val test: String = "",
    val clips: Int? = null,
    val timed: Int? = null,
    val lines: Int? = null,
    val geminiTimed: Int? = null,
    val match: Double? = null,
    val matchBar: Double? = null,
) {
    /** More wrong than the bar allows: one reason for ⚠. */
    val overBar: Boolean get() = error > bar

    /** Fewer than [TIMING_BAR] of the lines start within 0.3 s: the other reason for ⚠. */
    val timingLoose: Boolean get() = timed != null && lines != null && lines > 0 && timed.toDouble() / lines < TIMING_BAR

    companion object {
        /** The share of lines that must start within 0.3 s to pass. */
        const val TIMING_BAR = 0.90
    }
}

/**
 * A model's speed and memory measured on a phone ([device]), shown on its Detail sheet; never a condition to offer it,
 * except for the clone on a phone ([PhoneClone]): it is listed there only once these are measured.
 */
@Serializable
@SerialName("PhoneFigures")
data class PhoneFigures(val device: String = "", val minutesPer10Min: Double? = null, val peakRamMb: Int? = null)

/**
 * A model the on-device engine runs: downloaded on demand, never in the APK. [task] is
 * [OnDeviceModel.ASR], [OnDeviceModel.VAD], [OnDeviceModel.OCR] or [OnDeviceModel.SEPARATION]; [languages]
 * are the sources it may transcribe or read (ISO codes, `yue` for Cantonese); [license] and [source] are shown beside it
 * (the SenseVoice terms ask for the source and the model name); [gate] is each language's verdict ([OnDeviceOffer]) and [bench] the score behind it.
 */
@Serializable
@SerialName("OnDeviceModel")
data class OnDeviceModel(
    val id: String,
    val task: String,
    val name: String = "",
    val languages: List<String> = emptyList(),
    val license: String = "",
    val source: String = "",
    val files: List<ModelFile> = emptyList(),
    val gate: Map<String, String> = emptyMap(),
    val bench: Map<String, GateScore> = emptyMap(),
    /** The speech model family: [SENSE_VOICE] (also when empty), [NEMO_TRANSDUCER], [NEMO_CTC], [OMNILINGUAL_CTC] or [QWEN3_ASR]. */
    val kind: String = "",
    /** Peak memory of the app while this model works, measured by its gate (the 60-minute run); null = not measured. */
    val peakRamMb: Int? = null,
    /** A voice's own pace, as its gate measured it (the durations divided by it; 1.0 = the voice as trained). */
    val speed: Double = 1.0,
    /** Minutes this model took for 10 minutes of sound (a voice: of speech) on the gate's runner; null = not timed. */
    val minutesPer10Min: Double? = null,
    /** The page of `docs/perf` its gate is written on ("How we measured"); empty = none. */
    val report: String = "",
    /** The system a [PROGRAM]'s files run on ([OS_LINUX_X64], [OS_WINDOWS_X64]); empty = every system. */
    val os: String = "",
    /** Its figures on a phone once measured; null = not tested on a phone yet. */
    val phone: PhoneFigures? = null,
    /**
     * A voice's short sample (a WAV made from its gate's takes, on the mirror), played in the picker before the voice
     * is downloaded; never one of [files], never in [bytes] or the model's state. Null = none.
     */
    val sample: ModelFile? = null,
) {
    val bytes: Long get() = files.sumOf { it.bytes }

    /** This model with its [phone] figures as its own peak and speed; null until both are measured on a phone. */
    fun onPhone(): OnDeviceModel? {
        val p = phone ?: return null
        val peak = p.peakRamMb ?: return null
        val minutes = p.minutesPer10Min ?: return null
        return copy(peakRamMb = peak, minutesPer10Min = minutes)
    }

    companion object {
        const val ASR = "asr"
        const val VAD = "vad"
        const val OCR = "ocr"
        const val SEPARATION = "separation"
        /** A voice (text to speech); its [kind] is [NARA_MINI]. */
        const val TTS = "tts"
        /** The English lexicon the voices read Latin words with (one file, `<word>` → the voice's phonemes). */
        const val LEXICON = "lexicon"
        const val NARA_MINI = "nara-mini"
        const val SENSE_VOICE = ""
        const val NEMO_TRANSDUCER = "nemo-transducer"
        const val NEMO_CTC = "nemo-ctc"
        const val OMNILINGUAL_CTC = "omnilingual-ctc"
        /** Qwen3-ASR: a conv frontend, an encoder and a decoder, and its tokenizer (`vocab.json`, `merges.txt`) in the model's folder. */
        const val QWEN3_ASR = "qwen3-asr"

        /** The voice-cloning model (VoxCPM2: a backbone and an mmproj file), run by this system's [PROGRAM]. */
        const val CLONE = "clone"
        /** A program the app runs as its own process, like ffmpeg — llama.cpp's `llama-tts` for [CLONE] — packed in one zip per [os]. */
        const val PROGRAM = "program"
        const val VOXCPM2 = "voxcpm2"
        const val OS_LINUX_X64 = "linux-x64"
        const val OS_WINDOWS_X64 = "windows-x64"

        /** Android gets a model whose measured peak memory ([peakRamMb]) is at most this (3 GB); a heavier one is Desktop only. */
        const val ANDROID_MAX_PEAK_MB = 3072
    }
}

/** `config/models.json` → `onDevice`: the pinned engine ([engine], for the report) and its models. */
@Serializable
@SerialName("OnDeviceCatalog")
data class OnDeviceCatalog(
    val engine: String = "",
    val models: List<OnDeviceModel> = emptyList(),
    /** The clone's program is in the app (Android's native library folder), not one of [models]; set by [forPlatform]. */
    @kotlinx.serialization.Transient val bundledProgram: Boolean = false,
) {
    fun forTask(task: String): OnDeviceModel? = models.firstOrNull { it.task == task && it.files.isNotEmpty() }

    /** On-device transcription needs both — the recognizer and the voice-activity model that cuts speech out — or neither (empty). */
    val asrPair: List<OnDeviceModel> get() = asrPairFor(null)

    /**
     * The speech model for [lang]: of those whose gate lists it, the best verdict (default, then pass, then below; the
     * first on a tie), else the first speech model.
     */
    fun asrFor(lang: String?): OnDeviceModel? =
        models.filter { it.task == OnDeviceModel.ASR && it.files.isNotEmpty() && lang != null && lang in it.gate }
            .minByOrNull { OnDeviceOffer.VERDICTS.indexOf(it.gate[lang]).let { i -> if (i < 0) Int.MAX_VALUE else i } } ?: forTask(OnDeviceModel.ASR)

    /**
     * The speech models offered for [lang] (their gate lists it), smallest download first — Light, Balanced, Best. A gate
     * offers at most three per language and platform (it records a model that another option beats on accuracy, size
     * and speed as not offered, and a repo test holds the shipped list to three). Should a list still offer more, the
     * three kept are the best verdicts, then the lowest measured error — never simply the smallest downloads, which
     * would drop the most accurate model without a word.
     */
    fun asrOptions(lang: String?): List<OnDeviceModel> =
        offeredAsr(lang)
            .sortedWith(compareBy<OnDeviceModel>({ OnDeviceOffer.VERDICTS.indexOf(OnDeviceOffer.verdict(it, lang)) }, { m -> lang?.let { m.bench[it]?.error } ?: Double.MAX_VALUE }, { it.bytes }))
            .take(MAX_OPTIONS).sortedBy { it.bytes }

    /** Every speech model whose gate offers it for [lang], untrimmed (the repo test checks there are at most [MAX_OPTIONS]). */
    fun offeredAsr(lang: String?): List<OnDeviceModel> =
        models.filter { it.task == OnDeviceModel.ASR && it.files.isNotEmpty() && OnDeviceOffer.verdict(it, lang) != null }

    /** Speech model [id] where it is offered for [lang]; [asrFor]'s model when [id] is empty or not offered there. */
    fun asrFor(lang: String?, id: String?): OnDeviceModel? =
        id?.takeIf { it.isNotEmpty() }?.let { i -> asrOptions(lang).firstOrNull { it.id == i } } ?: asrFor(lang)

    /** [asrPair] with [asrFor]'s model ([id] = the speech model the user picked for [lang]; empty = the language's own). */
    fun asrPairFor(lang: String?, id: String? = null): List<OnDeviceModel> {
        val asr = asrFor(lang, id) ?: return emptyList()
        val vad = forTask(OnDeviceModel.VAD) ?: return emptyList()
        return listOf(asr, vad)
    }

    /** The voices (text to speech), in list order. */
    val voices: List<OnDeviceModel> get() = models.filter { it.task == OnDeviceModel.TTS && it.files.isNotEmpty() }

    /**
     * The voice for [lang]: of those whose gate lists it, the best verdict (default, then pass, then below; the first
     * on a tie); null when no voice is offered for [lang].
     */
    fun voiceFor(lang: String): OnDeviceModel? =
        voices.filter { OnDeviceOffer.verdict(it, lang) != null }.minByOrNull { OnDeviceOffer.VERDICTS.indexOf(it.gate[lang]) }

    /** Voice [id] and the English lexicon (when listed) — what speaking with it needs; empty when there is no such voice. */
    fun voicePair(id: String): List<OnDeviceModel> =
        voices.firstOrNull { it.id == id }?.let { listOfNotNull(it, forTask(OnDeviceModel.LEXICON)) }.orEmpty()

    /**
     * On-device voice removal needs all three — Spleeter (the separation model with `vocals` and
     * `accompaniment` files), UVR-MDX-Net (the other separation model, one `.onnx`) and the VAD — or none (empty).
     */
    val voiceRemoval: List<OnDeviceModel> get() {
        val sep = models.filter { it.task == OnDeviceModel.SEPARATION && it.files.isNotEmpty() }
        val spleeter = sep.firstOrNull { m -> m.files.any { it.name.startsWith("vocals") } && m.files.any { it.name.startsWith("accompaniment") } } ?: return emptyList()
        val uvr = sep.firstOrNull { m -> m !== spleeter && m.files.count { it.name.endsWith(".onnx") } == 1 } ?: return emptyList()
        val vad = forTask(OnDeviceModel.VAD) ?: return emptyList()
        return listOf(spleeter, uvr, vad)
    }

    /**
     * The models this platform gets: those whose measured peak memory is at most [maxPeakMb] (one not measured counts
     * as light; null = no limit, Desktop) and, of the programs, only those for [os] (this system; null = no filter).
     * [phoneClone] (a phone that [PhoneClone.fits]) keeps the clone model whatever its peak once it has [PhoneFigures],
     * with the phone's figures as its own and the APK's program ([bundledProgram]) instead of a downloaded one.
     */
    fun forPlatform(maxPeakMb: Int?, os: String? = null, phoneClone: Boolean = false): OnDeviceCatalog {
        if (maxPeakMb == null && os == null) return this
        val kept = models.mapNotNull { m ->
            when {
                phoneClone && m.task == OnDeviceModel.CLONE -> m.onPhone()
                (maxPeakMb == null || (m.peakRamMb ?: 0) <= maxPeakMb) && (os == null || m.os.isEmpty() || m.os == os) -> m
                else -> null
            }
        }
        return copy(models = kept, bundledProgram = phoneClone && kept.any { it.task == OnDeviceModel.CLONE })
    }

    /**
     * Voice cloning: the clone model offered for Burmese and the program that runs it ([forPlatform] keeps only this
     * system's), the model alone where the program is in the app ([bundledProgram], a phone), or nothing — on a phone
     * that does not fit or before a phone run, and on a system with no program.
     */
    val clonePair: List<OnDeviceModel> get() {
        val clone = forTask(OnDeviceModel.CLONE)?.takeIf { OnDeviceOffer.verdict(it, "my") != null } ?: return emptyList()
        if (bundledProgram) return listOf(clone)
        val program = forTask(OnDeviceModel.PROGRAM) ?: return emptyList()
        return listOf(clone, program)
    }

    /**
     * Only what can be fetched and stored safely: an https link, a size, a full SHA-256 and a plain file name (no folder,
     * no `..`) for every file, a plain, unique id (the model's folder) and a speed of 0.5 … 2.0. A model with one bad file is dropped whole —
     * half a model cannot run.
     */
    fun safe(): OnDeviceCatalog = copy(
        models = models.filter { m -> SAFE_ID.matches(m.id) && m.id !in OnDeviceModelStore.FOLDERS && m.files.isNotEmpty() && m.files.all(::safeFile) && m.speed in 0.5..2.0 }
            .distinctBy { it.id }.map { m -> if (m.sample == null || safeSample(m.sample)) m else m.copy(sample = null) },
    )

    companion object {
        /** On-device options per use and language besides Gemini: Light, Balanced, Best. */
        const val MAX_OPTIONS = 3
    }
}

private val SAFE_ID = Regex("[a-z0-9][a-z0-9_-]{0,63}(\\.[a-z0-9_-]+)*")
private val SAFE_NAME = Regex("[A-Za-z0-9_-]+(\\.[A-Za-z0-9_-]+)*")
private val SHA256 = Regex("[0-9a-fA-F]{64}")
private const val MAX_MODEL_FILE_BYTES = 4L * 1024 * 1024 * 1024

private fun safeFile(f: ModelFile) = SAFE_NAME.matches(f.name) && f.name.length <= 128 && f.url.startsWith("https://") &&
    f.bytes in 1..MAX_MODEL_FILE_BYTES && SHA256.matches(f.sha256) && (f.mirror == null || f.mirror.startsWith("https://"))

/** A sample is a short WAV: a safe file of at most [MAX_SAMPLE_BYTES]; any other is dropped, its voice kept. */
private fun safeSample(f: ModelFile) = safeFile(f) && f.name.endsWith(".wav") && f.bytes <= MAX_SAMPLE_BYTES
private const val MAX_SAMPLE_BYTES = 2_000_000L

/** Where a model stands on this device. */
enum class ModelState { MISSING, PARTIAL, READY }

/** What [ModelFiles.download] returns. */
sealed interface ModelFetch {
    data object Done : ModelFetch
    /** Network or storage trouble; a part already fetched is kept, so the next try goes on from it. */
    data class Failed(val reason: String) : ModelFetch
    /** The bytes arrived but are not the pinned file: nothing is kept. */
    data class WrongFile(val expected: String, val got: String) : ModelFetch
}

/**
 * The platform side of [OnDeviceModelStore]: a streaming download with resume and SHA-256 (JVM on Android, Windows and
 * Linux — one implementation, `:platform` `JvmModelFiles`), and the deletion of a model's folder.
 */
interface ModelFiles {
    /** Fetches [url] into [to] (via `<to>.part`), checks [bytes] and [sha256], then renames; [progress] gets bytes so far. */
    suspend fun download(url: String, to: String, bytes: Long, sha256: String, progress: (Long) -> Unit): ModelFetch

    /** Deletes [dir] and everything in it; false when something could not be deleted. */
    fun deleteDir(dir: String): Boolean
}

/**
 * On-device models in `<app folder>/models/<id>/`. A model is [ModelState.READY] when every file is there at
 * its pinned size with the `<file>.sha256` mark written after its hash matched — the hash is checked once, at
 * download, not on every start. Same on Android, Windows and Linux (shared Kotlin over [FileSystem] and [ModelFiles]).
 */
class OnDeviceModelStore(private val fs: FileSystem, val root: String, private val files: ModelFiles) {
    fun dir(model: OnDeviceModel): String = joinPath(root, model.id)

    fun path(model: OnDeviceModel, file: ModelFile): String = joinPath(dir(model), file.name)

    /** A folder that cannot be read counts as [ModelState.PARTIAL]: not ready, and the next download repairs it. */
    fun state(model: OnDeviceModel): ModelState {
        if (model.files.isNotEmpty() && model.files.all { ready(model, it) }) return ModelState.READY
        val started = try {
            model.files.any { fs.exists(path(model, it)) || fs.exists(path(model, it) + PART) }
        } catch (e: Exception) {
            true
        }
        return if (started) ModelState.PARTIAL else ModelState.MISSING
    }

    fun ready(models: List<OnDeviceModel>): Boolean = models.isNotEmpty() && models.all { state(it) == ModelState.READY }

    /**
     * Downloads what is missing, one file after another; [progress] gets (bytes done, bytes in all). Storage trouble
     * (no folder, a full disk, a mark that cannot be written) is [ModelFetch.Failed], never an exception.
     */
    suspend fun fetch(model: OnDeviceModel, progress: (Long, Long) -> Unit = { _, _ -> }): ModelFetch = try {
        fs.createDirectories(dir(model))
        var done = 0L
        var result: ModelFetch = ModelFetch.Done
        for (f in model.files) {
            if (!ready(model, f)) {
                val r = download(f, path(model, f)) { progress(done + it, model.bytes) }
                if (r != ModelFetch.Done) { result = r; break }
                fs.writeDurably(path(model, f) + MARK, f.sha256.lowercase().encodeToByteArray())
            }
            done += f.bytes
            progress(done, model.bytes)
        }
        result
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        ModelFetch.Failed(e.message ?: e::class.simpleName ?: "storage error")
    }

    /** Removes the model's folder (the user's Delete in Settings); never touches projects or artifacts. */
    fun delete(model: OnDeviceModel): Boolean = files.deleteDir(dir(model))

    /**
     * The cloned voice's reference clip (16 kHz mono WAV, 10–30 s), in its own folder beside the models: removing the
     * model keeps it; [deleteMyVoice] (Remove on the voice's card) deletes it.
     */
    fun myVoice(): String = joinPath(joinPath(root, MY_VOICE), MY_VOICE_FILE)

    /** The reference clip is here. */
    fun hasMyVoice(): Boolean = try { fs.exists(myVoice()) } catch (_: Exception) { false }

    /** Deletes the reference clip's folder — the cloned voice is gone with it. */
    fun deleteMyVoice(): Boolean = files.deleteDir(joinPath(root, MY_VOICE))

    /** Where [model]'s sample is kept once fetched: `<models>/samples/`, apart from every model's folder. */
    fun samplePath(sample: ModelFile): String = joinPath(joinPath(root, SAMPLES), sample.name)

    /**
     * [model]'s sample on this device, fetched first when it is not here (checked by size and SHA-256, as a model
     * file); null when it has none or it could not be fetched. A model's Remove keeps it (a few hundred KB).
     */
    suspend fun sample(model: OnDeviceModel): String? {
        val f = model.sample ?: return null
        val p = samplePath(f)
        return try {
            if (!ready(p, f)) {
                fs.createDirectories(joinPath(root, SAMPLES))
                if (download(f, p) {} != ModelFetch.Done) return null
                fs.writeDurably(p + MARK, f.sha256.lowercase().encodeToByteArray())
            }
            p
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }

    /**
     * [f] from its [ModelFile.url], then from its [ModelFile.mirror] when that fails (Model mirror); both are checked
     * against the same size and SHA-256, and a part fetched from one goes on from the other, as the bytes are the same.
     */
    private suspend fun download(f: ModelFile, to: String, progress: (Long) -> Unit): ModelFetch {
        val first = files.download(f.url, to, f.bytes, f.sha256, progress)
        val mirror = f.mirror ?: return first
        return if (first == ModelFetch.Done) first else files.download(mirror, to, f.bytes, f.sha256, progress)
    }

    private fun ready(model: OnDeviceModel, f: ModelFile): Boolean = ready(path(model, f), f)

    private fun ready(p: String, f: ModelFile): Boolean = try {
        fs.exists(p) && fs.exists(p + MARK) && fs.size(p) == f.bytes && fs.read(p + MARK).decodeToString().trim() == f.sha256.lowercase()
    } catch (e: Exception) {
        false // unreadable: not ready
    }

    companion object {
        /** The cloned voice's folder (never a model id: [OnDeviceCatalog.safe] drops one). */
        const val MY_VOICE = "my-voice"
        const val MY_VOICE_FILE = "reference.wav"
        /** The voice samples' folder (never a model id either). */
        const val SAMPLES = "samples"
        /** Folders beside the models that no model may take as its id. */
        val FOLDERS = setOf(MY_VOICE, SAMPLES)
        const val PART = ".part"
        const val MARK = ".sha256"
    }
}
