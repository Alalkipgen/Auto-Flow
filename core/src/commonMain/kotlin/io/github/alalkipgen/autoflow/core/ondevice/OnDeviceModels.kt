package io.github.alalkipgen.autoflow.core.ondevice

import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.core.io.joinPath
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** One file of an [OnDeviceModel]: where it is mirrored (M-4), its size and its SHA-256 (R-7: pinned). */
@Serializable
@SerialName("ModelFile")
data class ModelFile(val name: String, val url: String, val bytes: Long, val sha256: String)

/**
 * A model the on-device engine runs (F3, D-194 / D-205): downloaded on demand, never in the APK. [task] is
 * [OnDeviceModel.ASR], [OnDeviceModel.VAD], [OnDeviceModel.OCR] (F4b) or [OnDeviceModel.SEPARATION] (F3d); [languages]
 * are the sources it may transcribe or read (ISO codes, `yue` for Cantonese); [license] and [source] are shown beside it
 * (the SenseVoice terms ask for the source and the model name).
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
) {
    val bytes: Long get() = files.sumOf { it.bytes }

    companion object {
        const val ASR = "asr"
        const val VAD = "vad"
        const val OCR = "ocr"
        const val SEPARATION = "separation"
    }
}

/** `config/models.json` → `onDevice`: the pinned engine ([engine], for the report) and its models. */
@Serializable
@SerialName("OnDeviceCatalog")
data class OnDeviceCatalog(val engine: String = "", val models: List<OnDeviceModel> = emptyList()) {
    fun forTask(task: String): OnDeviceModel? = models.firstOrNull { it.task == task && it.files.isNotEmpty() }

    /** On-device transcription needs both — the recognizer and the voice-activity model that cuts speech out (F3) — or neither (empty). */
    val asrPair: List<OnDeviceModel> get() {
        val asr = forTask(OnDeviceModel.ASR) ?: return emptyList()
        val vad = forTask(OnDeviceModel.VAD) ?: return emptyList()
        return listOf(asr, vad)
    }

    /**
     * On-device voice removal (F5 U-6a, D-217) needs all three — Spleeter (the separation model with `vocals` and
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
     * Only what can be fetched and stored safely: an https link, a size, a full SHA-256 and a plain file name (no folder,
     * no `..`) for every file, and a plain, unique id (the model's folder). A model with one bad file is dropped whole —
     * half a model cannot run.
     */
    fun safe(): OnDeviceCatalog = copy(
        models = models.filter { m -> SAFE_ID.matches(m.id) && m.files.isNotEmpty() && m.files.all(::safeFile) }
            .distinctBy { it.id },
    )
}

private val SAFE_ID = Regex("[a-z0-9][a-z0-9_-]{0,63}(\\.[a-z0-9_-]+)*")
private val SAFE_NAME = Regex("[A-Za-z0-9_-]+(\\.[A-Za-z0-9_-]+)*")
private val SHA256 = Regex("[0-9a-fA-F]{64}")
private const val MAX_MODEL_FILE_BYTES = 4L * 1024 * 1024 * 1024

private fun safeFile(f: ModelFile) = SAFE_NAME.matches(f.name) && f.name.length <= 128 && f.url.startsWith("https://") &&
    f.bytes in 1..MAX_MODEL_FILE_BYTES && SHA256.matches(f.sha256)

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
 * On-device models in `<app folder>/models/<id>/` (M-4, F3). A model is [ModelState.READY] when every file is there at
 * its pinned size with the `<file>.sha256` mark written after its hash matched — the hash is checked once, at
 * download, not on every start. Same on Android, Windows and Linux (shared Kotlin over [FileSystem] and [ModelFiles]).
 */
class OnDeviceModelStore(private val fs: FileSystem, val root: String, private val files: ModelFiles) {
    fun dir(model: OnDeviceModel): String = joinPath(root, model.id)

    fun path(model: OnDeviceModel, file: ModelFile): String = joinPath(dir(model), file.name)

    fun state(model: OnDeviceModel): ModelState {
        if (model.files.isNotEmpty() && model.files.all { ready(model, it) }) return ModelState.READY
        val started = model.files.any { fs.exists(path(model, it)) || fs.exists(path(model, it) + PART) }
        return if (started) ModelState.PARTIAL else ModelState.MISSING
    }

    fun ready(models: List<OnDeviceModel>): Boolean = models.isNotEmpty() && models.all { state(it) == ModelState.READY }

    /** Downloads what is missing, one file after another; [progress] gets (bytes done, bytes in all). */
    suspend fun fetch(model: OnDeviceModel, progress: (Long, Long) -> Unit = { _, _ -> }): ModelFetch {
        fs.createDirectories(dir(model))
        var done = 0L
        for (f in model.files) {
            if (!ready(model, f)) {
                val r = files.download(f.url, path(model, f), f.bytes, f.sha256) { progress(done + it, model.bytes) }
                if (r != ModelFetch.Done) return r
                fs.writeDurably(path(model, f) + MARK, f.sha256.lowercase().encodeToByteArray())
            }
            done += f.bytes
            progress(done, model.bytes)
        }
        return ModelFetch.Done
    }

    /** Removes the model's folder (the user's Delete in Settings); never touches projects or artifacts. */
    fun delete(model: OnDeviceModel): Boolean = files.deleteDir(dir(model))

    private fun ready(model: OnDeviceModel, f: ModelFile): Boolean {
        val p = path(model, f)
        if (!fs.exists(p) || !fs.exists(p + MARK) || fs.size(p) != f.bytes) return false
        return fs.read(p + MARK).decodeToString().trim() == f.sha256.lowercase()
    }

    companion object {
        const val PART = ".part"
        const val MARK = ".sha256"
    }
}
