package io.github.alalkipgen.autoflow.ui.ondevice

import io.github.alalkipgen.autoflow.core.ondevice.ModelFetch
import io.github.alalkipgen.autoflow.core.ondevice.ModelState
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceCatalog
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceEngines
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModel
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModelStore
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceOcr
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceOffer
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceSpeech
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.coroutines.cancellation.CancellationException

/** Where a set of on-device models stands on this device. */
sealed interface ModelSetStatus {
    /** This build has no on-device engine, or the model list has no such set: nothing to offer. */
    data object Unavailable : ModelSetStatus

    /** Not (all) here: [bytes] still to fetch of [total]; [started] = a part was fetched before. */
    data class NeedsDownload(val bytes: Long, val total: Long, val started: Boolean) : ModelSetStatus

    data class Downloading(val done: Long, val total: Long) : ModelSetStatus

    /** The last download stopped ([reason]); a part fetched is kept for the next try. */
    data class DownloadFailed(val reason: String, val total: Long) : ModelSetStatus

    data object Ready : ModelSetStatus
}

/**
 * A set of on-device models fetched only when the user asks ([download], with progress; a failed fetch keeps what was
 * fetched), the same on Android, Windows and Linux. [status] says what can be offered now; null [store] = this build
 * cannot run on-device models.
 */
open class OnDeviceModelSet(
    private val store: OnDeviceModelStore?,
    private val list: () -> List<OnDeviceModel>,
    private val scope: CoroutineScope,
) {
    private val _status = MutableStateFlow<ModelSetStatus>(ModelSetStatus.Unavailable)
    val status: StateFlow<ModelSetStatus> = _status.asStateFlow()
    private var job: Job? = null

    /** The models as the model list names them now (empty = not offered). */
    val models: List<OnDeviceModel> get() = if (store == null) emptyList() else list()

    /** The set can be offered here (downloaded or not). */
    val offered: Boolean get() = models.isNotEmpty()

    /**
     * The models are here, as last read ([refresh]: at start, after a download, on opening a card that offers them) —
     * no file is read, so screens can ask on every frame.
     */
    val ready: Boolean get() = _status.value == ModelSetStatus.Ready

    init { refresh() }

    /** Reads the model files again (on opening a card that offers them); a running download keeps its state. */
    fun refresh(): ModelSetStatus {
        if (job?.isActive == true) return _status.value
        return check().also { _status.value = it }
    }

    private fun check(): ModelSetStatus {
        val s = store ?: return ModelSetStatus.Unavailable
        val set = models.takeIf { it.isNotEmpty() } ?: return ModelSetStatus.Unavailable
        val states = set.map(s::state)
        if (states.all { it == ModelState.READY }) return ModelSetStatus.Ready
        val left = set.filterIndexed { i, _ -> states[i] != ModelState.READY }.sumOf { it.bytes }
        return ModelSetStatus.NeedsDownload(left, set.sumOf { it.bytes }, states.any { it == ModelState.PARTIAL })
    }

    /** Fetches what is missing, one model after another; a second call while one runs does nothing. */
    fun download(): Job? {
        val s = store ?: return null
        val set = models.takeIf { it.isNotEmpty() } ?: return null
        if (job?.isActive == true) return null
        val total = set.sumOf { it.bytes }
        _status.value = ModelSetStatus.Downloading(0, total)
        return scope.launch {
            try {
                var before = 0L
                for (m in set) {
                    if (s.state(m) == ModelState.READY) { before += m.bytes; continue }
                    val r = withContext(Dispatchers.Default) { s.fetch(m) { done, _ -> _status.value = ModelSetStatus.Downloading(before + done, total) } }
                    if (r != ModelFetch.Done) {
                        _status.value = ModelSetStatus.DownloadFailed(reason(r), total)
                        return@launch
                    }
                    before += m.bytes
                }
                _status.value = check()
            } catch (e: CancellationException) {
                _status.value = check() // a stopped download shows what is on disk, not "Downloading"
                throw e
            } catch (e: Exception) {
                _status.value = ModelSetStatus.DownloadFailed(e.message ?: e::class.simpleName ?: "error", total)
            }
        }.also { job = it }
    }

    private fun reason(r: ModelFetch): String = when (r) {
        is ModelFetch.Failed -> r.reason
        is ModelFetch.WrongFile -> "the downloaded file is not the pinned one (SHA-256 ${r.got.take(12)}…)"
        ModelFetch.Done -> ""
    }
}

/**
 * Speech to text on the device: SenseVoice + Silero VAD ([OnDeviceCatalog.asrPair], ≈ 230 MB), offered for
 * the languages its gate lists ([OnDeviceOffer]).
 */
class SpeechOnDevice(
    private val store: OnDeviceModelStore?,
    private val catalog: () -> OnDeviceCatalog,
    private val engines: OnDeviceEngines?,
    scope: CoroutineScope,
) : OnDeviceModelSet(store?.takeIf { engines != null }, { catalog().asrPair }, scope) {
    /** [lang]'s verdict (a `transcribe.languages` code) in this build, or null where it is not offered. */
    fun verdict(lang: String?): String? = if (offered) OnDeviceOffer.verdict(catalog().forTask(OnDeviceModel.ASR), lang) else null

    /** The bench score behind [lang]'s verdict, or null where none is pinned. */
    fun score(lang: String?): io.github.alalkipgen.autoflow.core.ondevice.GateScore? = lang?.let { catalog().forTask(OnDeviceModel.ASR)?.bench?.get(it) }

    /** On-device is offered for [lang], as the default or as a choice. */
    fun offers(lang: String?): Boolean = verdict(lang) != null

    /** The engine, null until both models are ready. */
    fun engine(): OnDeviceSpeech? = store?.let { s -> engines?.speech(s, catalog()) }
}

/**
 * Burned-in subtitles read on the device: PP-OCRv5 mobile (≈ 21 MB), offered for the languages its gate lists
 * ([OnDeviceOffer]).
 */
class OcrOnDevice(
    private val store: OnDeviceModelStore?,
    private val catalog: () -> OnDeviceCatalog,
    private val engines: OnDeviceEngines?,
    scope: CoroutineScope,
) : OnDeviceModelSet(store?.takeIf { engines != null }, { listOfNotNull(catalog().forTask(OnDeviceModel.OCR)) }, scope) {
    fun verdict(lang: String?): String? = if (offered) OnDeviceOffer.verdict(catalog().forTask(OnDeviceModel.OCR), lang) else null
    fun gateLanguages(): List<String> = catalog().forTask(OnDeviceModel.OCR)?.gate?.keys?.toList().orEmpty()
    fun offers(lang: String?): Boolean = verdict(lang) != null

    /** The engine, null until its model is ready. */
    fun engine(): OnDeviceOcr? = store?.let { s -> engines?.ocr(s, catalog()) }
}
