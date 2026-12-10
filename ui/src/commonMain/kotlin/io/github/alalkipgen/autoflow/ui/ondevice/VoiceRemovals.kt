package io.github.alalkipgen.autoflow.ui.ondevice

import io.github.alalkipgen.autoflow.core.hash.Sha256
import io.github.alalkipgen.autoflow.core.ondevice.ModelFetch
import io.github.alalkipgen.autoflow.core.ondevice.ModelState
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceCatalog
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModel
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModelStore
import io.github.alalkipgen.autoflow.core.ondevice.VoiceRemoval
import io.github.alalkipgen.autoflow.media.audio.VoiceRemovalJob
import io.github.alalkipgen.autoflow.media.render.MediaTaskJob
import io.github.alalkipgen.autoflow.media.render.MemoryReader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.coroutines.cancellation.CancellationException

/** Where on-device voice removal stands on this device. */
sealed interface VoiceRemovalStatus {
    /** This build has no on-device engine, or the model list has no voice-removal set: nothing to offer. */
    data object Unavailable : VoiceRemovalStatus

    /** The models are not (all) here: [bytes] still to fetch of [total]; [started] = a part was fetched before. */
    data class NeedsDownload(val bytes: Long, val total: Long, val started: Boolean) : VoiceRemovalStatus

    data class Downloading(val done: Long, val total: Long) : VoiceRemovalStatus

    /** The last download stopped ([reason]); a part fetched is kept for the next try. */
    data class DownloadFailed(val reason: String, val total: Long) : VoiceRemovalStatus

    /** The models are here, but the device has [free] bytes of memory now, less than [VoiceRemoval.MEMORY_BYTES]. */
    data class LowMemory(val free: Long) : VoiceRemovalStatus

    data object Ready : VoiceRemovalStatus
}

/**
 * On-device voice removal for the screens that offer it (Dubbing's "Remove the original voices", Recap's music
 * bed, Voice & Audio's Vocals / Music) — shared Kotlin, the same on Android, Windows and Linux. The three models
 * ([OnDeviceCatalog.voiceRemoval]: Spleeter, UVR-MDX-Net 9482, Silero VAD — ≈ 83 MB) are fetched only when the user
 * asks ([download]); [status] says what can be offered now, including a device with too little free memory
 * ([MemoryReader]; unknown = allowed). [task] makes the render-queue task for a source once everything is ready.
 */
class VoiceRemovals(
    /** Null when this build cannot run on-device models (no `ModelFiles` bound). */
    private val store: OnDeviceModelStore?,
    private val catalog: () -> OnDeviceCatalog,
    private val memory: MemoryReader?,
    private val scope: CoroutineScope,
) {
    private val _status = MutableStateFlow<VoiceRemovalStatus>(VoiceRemovalStatus.Unavailable)
    val status: StateFlow<VoiceRemovalStatus> = _status.asStateFlow()
    private var job: Job? = null

    /** The models as the model list names them now (empty = not offered). */
    val models: List<OnDeviceModel> get() = if (store == null) emptyList() else catalog().voiceRemoval

    init { refresh() }

    /** Reads the model files and free memory again (on opening a screen that offers it); a running download keeps its state. */
    fun refresh(): VoiceRemovalStatus {
        if (job?.isActive == true) return _status.value
        return check().also { _status.value = it }
    }

    private fun check(): VoiceRemovalStatus {
        val s = store ?: return VoiceRemovalStatus.Unavailable
        val set = models.takeIf { it.isNotEmpty() } ?: return VoiceRemovalStatus.Unavailable
        val total = set.sumOf { it.bytes }
        val states = set.map(s::state)
        if (states.any { it != ModelState.READY }) {
            val left = set.filterIndexed { i, _ -> states[i] != ModelState.READY }.sumOf { it.bytes }
            return VoiceRemovalStatus.NeedsDownload(left, total, states.any { it == ModelState.PARTIAL })
        }
        val free = memory?.availableBytes()
        return if (free != null && free < VoiceRemoval.MEMORY_BYTES) VoiceRemovalStatus.LowMemory(free) else VoiceRemovalStatus.Ready
    }

    /** Fetches what is missing, one model after another, with progress; a second call while one runs does nothing. */
    fun download(): Job? {
        val s = store ?: return null
        val set = models.takeIf { it.isNotEmpty() } ?: return null
        if (job?.isActive == true) return null
        val total = set.sumOf { it.bytes }
        _status.value = VoiceRemovalStatus.Downloading(0, total)
        return scope.launch {
            try {
                var before = 0L
                for (m in set) {
                    val r = withContext(Dispatchers.Default) { s.fetch(m) { done, _ -> _status.value = VoiceRemovalStatus.Downloading(before + done, total) } }
                    if (r != ModelFetch.Done) {
                        _status.value = VoiceRemovalStatus.DownloadFailed(reason(r), total)
                        return@launch
                    }
                    before += m.bytes
                }
                _status.value = check()
            } catch (e: CancellationException) {
                _status.value = check() // a stopped download shows what is on disk, not "Downloading"
                throw e
            } catch (e: Exception) {
                _status.value = VoiceRemovalStatus.DownloadFailed(e.message ?: e::class.simpleName ?: "error", total)
            }
        }.also { job = it }
    }

    /**
     * The voice-removal task for [source] (project-relative or absolute, [sourceBytes] long, [durationMs] of sound) at
     * the depth that passed the voice removal gate ([VoiceRemoval.OFFERED_DB]); null unless the models are ready. Free memory is checked again
     * when the task runs.
     */
    fun task(source: String, sourceBytes: Long, durationMs: Long, leadMs: Long = 0): MediaTaskJob? {
        val s = store ?: return null
        val set = models.takeIf { it.size == 3 && s.ready(it) } ?: return null
        val (spleeter, uvr, vad) = set
        fun file(m: OnDeviceModel, pick: (String) -> Boolean) = m.files.firstOrNull { pick(it.name) }?.let { s.path(m, it) }
        val paths = VoiceRemovalJob.Models(
            file(spleeter) { it.startsWith("vocals") } ?: return null,
            file(spleeter) { it.startsWith("accompaniment") } ?: return null,
            file(uvr) { it.endsWith(".onnx") } ?: return null,
            file(vad) { it.endsWith(".onnx") } ?: return null,
        )
        val key = Sha256.hex(set.flatMap { m -> m.files.map { it.sha256.lowercase() } }.joinToString(",").encodeToByteArray()).take(16)
        return VoiceRemovalJob.task(source, sourceBytes, durationMs, paths, key, VoiceRemoval.OFFERED_DB, leadMs)
    }

    private fun reason(r: ModelFetch): String = when (r) {
        is ModelFetch.Failed -> r.reason
        is ModelFetch.WrongFile -> "the downloaded file is not the pinned one (SHA-256 ${r.got.take(12)}…)"
        ModelFetch.Done -> ""
    }
}
