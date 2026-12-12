package io.github.alalkipgen.autoflow.ui.ondevice

import io.github.alalkipgen.autoflow.core.ondevice.DeviceCheck
import io.github.alalkipgen.autoflow.core.ondevice.DeviceFit
import io.github.alalkipgen.autoflow.core.ondevice.DeviceInfo
import io.github.alalkipgen.autoflow.core.ondevice.DeviceReader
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
 * cannot run on-device models. [device] reads this device for [deviceCheck] (null = not judged).
 */
open class OnDeviceModelSet(
    private val store: OnDeviceModelStore?,
    private val list: () -> List<OnDeviceModel>,
    private val scope: CoroutineScope,
    private val device: DeviceReader? = null,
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

    /**
     * How the set fits this device (RAM against its measured peak, cores, free space for what is left), while it still
     * needs a download; null when it is here, downloading, or this build cannot tell. A check with
     * [io.github.alalkipgen.autoflow.core.ondevice.Fit.downloadOff] keeps [download] from starting.
     */
    fun deviceCheck(): DeviceCheck? {
        val s = store ?: return null
        val d = device ?: return null
        val set = models.takeIf { it.isNotEmpty() } ?: return null
        val left = when (val st = _status.value) {
            is ModelSetStatus.NeedsDownload -> st.bytes
            is ModelSetStatus.DownloadFailed -> set.filter { s.state(it) != ModelState.READY }.sumOf { it.bytes }
            else -> return null
        }
        return DeviceFit.check(runCatching { d.read(s.root) }.getOrDefault(DeviceInfo()), set, left)
    }

    /**
     * The set is here but this device has less memory free right now than its measured peak (a phone with other apps
     * open): the card asks to close other apps before a long run. The free memory and the need, or null.
     */
    fun lowMemoryNow(): Pair<Long, Long>? {
        val s = store ?: return null
        val d = device ?: return null
        val set = models.takeIf { it.isNotEmpty() && _status.value == ModelSetStatus.Ready } ?: return null
        val info = runCatching { d.read(s.root) }.getOrNull() ?: return null
        if (!DeviceFit.lowNow(info, set)) return null
        return (info.availBytes ?: return null) to (DeviceFit.needRamBytes(set) ?: return null)
    }

    /** Fetches what is missing, one model after another; a second call while one runs does nothing. */
    fun download(): Job? {
        val s = store ?: return null
        val set = models.takeIf { it.isNotEmpty() } ?: return null
        if (job?.isActive == true) return null
        if (deviceCheck()?.fit?.downloadOff == true) return null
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
 * Speech to text on the device: the language's speech model + Silero VAD ([OnDeviceCatalog.asrPairFor] — SenseVoice,
 * ≈ 230 MB, where no better model is listed), offered for the languages a gate lists ([OnDeviceOffer]); up to three
 * speech models per language ([options]: Light, Balanced, Best). The card's language and picked model ([use]) decide
 * which pair the status and the download are about.
 */
class SpeechOnDevice private constructor(
    private val store: OnDeviceModelStore?,
    private val catalog: () -> OnDeviceCatalog,
    private val engines: OnDeviceEngines?,
    scope: CoroutineScope,
    private val picked: Picked,
    device: DeviceReader?,
) : OnDeviceModelSet(store?.takeIf { engines != null }, { catalog().asrPairFor(picked.lang, picked.model) }, scope, device) {
    constructor(store: OnDeviceModelStore?, catalog: () -> OnDeviceCatalog, engines: OnDeviceEngines?, scope: CoroutineScope,
        device: DeviceReader? = null) : this(store, catalog, engines, scope, Picked(), device)

    private class Picked { var lang: String? = null; var model: String? = null }

    /** The language the card is about now and its picked speech model (null = the language's own); read again on a change. */
    fun use(lang: String?, model: String? = null) {
        if (picked.lang == lang && picked.model == model) return
        picked.lang = lang
        picked.model = model
        refresh()
    }

    /** The speech models offered for [lang] in this build, smallest first (Light, Balanced, Best); empty where none is. */
    fun options(lang: String?): List<OnDeviceModel> = if (offered) catalog().asrOptions(lang) else emptyList()

    /** The speech model [lang] is heard with: [model] where it is offered there, else the language's own; null = none here. */
    fun model(lang: String?, model: String? = null): OnDeviceModel? = if (offered) catalog().asrFor(lang, model) else null

    /** [lang]'s verdict with [model] (null = the language's own) in this build, or null where it is not offered. */
    fun verdict(lang: String?, model: String? = null): String? = if (offered) OnDeviceOffer.verdict(catalog().asrFor(lang, model), lang) else null

    /** The bench score behind [lang]'s verdict with [model], or null where none is pinned. */
    fun score(lang: String?, model: String? = null): io.github.alalkipgen.autoflow.core.ondevice.GateScore? =
        lang?.let { catalog().asrFor(it, model)?.bench?.get(it) }

    /** On-device is offered for [lang], as the default or as a choice. */
    fun offers(lang: String?): Boolean = verdict(lang) != null

    /** The engine for [lang] with [model], null until its pair is ready. */
    fun engine(lang: String? = picked.lang, model: String? = picked.model.takeIf { lang == picked.lang }): OnDeviceSpeech? =
        store?.let { s -> engines?.speech(s, catalog(), lang, model) }

    /** [lang]'s pair with [model] is downloaded (nothing is loaded to answer). */
    fun readyFor(lang: String?, model: String? = null): Boolean = engines != null && store?.ready(catalog().asrPairFor(lang, model)) == true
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
    device: DeviceReader? = null,
) : OnDeviceModelSet(store?.takeIf { engines != null }, { listOfNotNull(catalog().forTask(OnDeviceModel.OCR)) }, scope, device) {
    fun verdict(lang: String?): String? = if (offered) OnDeviceOffer.verdict(catalog().forTask(OnDeviceModel.OCR), lang) else null
    fun gateLanguages(): List<String> = catalog().forTask(OnDeviceModel.OCR)?.gate?.keys?.toList().orEmpty()
    fun offers(lang: String?): Boolean = verdict(lang) != null

    /** The engine, null until its model is ready. */
    fun engine(): OnDeviceOcr? = store?.let { s -> engines?.ocr(s, catalog()) }
}

/**
 * Burmese voices on the device (Nara Mini, ≈ 190 MB a voice): the voices a gate lists for Burmese ([choices], best
 * verdict first), one downloaded at a time — the picked one ([use]) with the English lexicon its Latin words use. The
 * cloned voice ([clone], "My voice") is apart from them: its model and this system's program (on a phone that fits,
 * after a phone run: the app's own) and never a voice the app picks by itself.
 */
class VoicesOnDevice private constructor(
    private val store: OnDeviceModelStore?,
    private val catalog: () -> OnDeviceCatalog,
    private val engines: OnDeviceEngines?,
    scope: CoroutineScope,
    private val picked: Picked,
    device: DeviceReader?,
) : OnDeviceModelSet(store?.takeIf { engines != null }, { picked.id?.let { pairFor(catalog(), it) }.orEmpty() }, scope, device) {
    constructor(store: OnDeviceModelStore?, catalog: () -> OnDeviceCatalog, engines: OnDeviceEngines?, scope: CoroutineScope,
        device: DeviceReader? = null) : this(store, catalog, engines, scope, Picked(), device)

    private class Picked { var id: String? = null }

    /** The voice the picker is about now (an on-device lock's model); the status is read again when it changes. */
    fun use(id: String?) {
        if (picked.id == id) return
        picked.id = id
        refresh()
    }

    /** The voices offered for [lang] in this build, best verdict first (list order on a tie). */
    fun choices(lang: String = "my"): List<OnDeviceModel> =
        if (store == null || engines == null) emptyList()
        else catalog().voices.filter { OnDeviceOffer.verdict(it, lang) != null }.sortedBy { OnDeviceOffer.VERDICTS.indexOf(it.gate[lang]) }

    /** The cloned voice runs with the app's own program on a phone ([OnDeviceCatalog.bundledProgram]), its figures the phone run's. */
    val onPhone: Boolean get() = catalog().bundledProgram

    /** Voice [m]'s sample on this device, fetched first (a few hundred KB); null when it has none or it could not be fetched. */
    suspend fun sample(m: OnDeviceModel): String? = store?.sample(m)

    /** Voice [id], loaded; null until its files are downloaded. */
    fun voice(id: String): io.github.alalkipgen.autoflow.core.ondevice.OnDeviceVoice? = store?.let { s -> engines?.voice(s, catalog(), id) }

    /**
     * The cloned voice offered for [lang] in this build: its model where the gate lists [lang] and this system has its
     * program (Desktop, Linux or Windows on x64; a phone that fits once tested on a phone); null elsewhere. Never among
     * [choices]: only the user picks it.
     */
    fun clone(lang: String = "my"): OnDeviceModel? =
        if (store == null || engines == null) null
        else catalog().clonePair.firstOrNull()?.takeIf { OnDeviceOffer.verdict(it, lang) != null }

    /**
     * Voice [id] and its lexicon are downloaded (nothing is loaded to answer); for the cloned voice, its model and
     * program and the reference clip.
     */
    fun readyFor(id: String): Boolean {
        val s = store ?: return false
        if (engines == null) return false
        val clone = catalog().clonePair
        return if (clone.firstOrNull()?.id == id) s.ready(clone) && s.hasMyVoice() else s.ready(catalog().voicePair(id))
    }

    private companion object {
        /** What voice [id] needs: the cloned voice's model and program, else the voice and its lexicon. */
        fun pairFor(catalog: OnDeviceCatalog, id: String): List<OnDeviceModel> =
            catalog.clonePair.takeIf { it.firstOrNull()?.id == id } ?: catalog.voicePair(id)
    }
}
