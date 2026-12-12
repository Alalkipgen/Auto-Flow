package io.github.alalkipgen.autoflow.ui.ondevice

import io.github.alalkipgen.autoflow.core.ondevice.ModelState
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceCatalog
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModel
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModelStore
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceOffer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Settings → Models → On-device models: every model the list pins, its size and whether it is here; a speech model
 * pinned only for its gate run (no verdict) is listed only once it is on the disk.
 * [remove] deletes one model's folder to free the space; the card that uses it then offers its download again
 * ([changed] lets those cards read their files again). Null [store] = this build has no on-device models.
 */
class OnDeviceModelsManager(
    private val store: OnDeviceModelStore?,
    private val catalog: () -> OnDeviceCatalog,
    private val changed: () -> Unit = {},
) {
    data class Row(val model: OnDeviceModel, val state: ModelState)

    private val _rows = MutableStateFlow<List<Row>>(emptyList())
    val rows: StateFlow<List<Row>> = _rows.asStateFlow()

    /** What the models of the list hold on disk, in bytes (downloaded models only). */
    val usedBytes: Long get() = _rows.value.filter { it.state == ModelState.READY }.sumOf { it.model.bytes }

    val offered: Boolean get() = store != null

    /** Reads every model's files again (on opening the page). */
    fun refresh(): List<Row> {
        val s = store ?: return emptyList<Row>().also { _rows.value = it }
        return catalog().models.map { Row(it, s.state(it)) }
            .filter { it.model.task != OnDeviceModel.ASR || it.model.gate.isNotEmpty() || it.state != ModelState.MISSING }
            .also { _rows.value = it }
    }

    /**
     * The names the About footer credits ("powered by …"): each model of this platform's list that is offered (a gate
     * verdict) or that one uses (VAD, voice removal, the lexicon, the voice program), once each — a voice by its family
     * ("Shoon (Nara Mini)" → "Nara Mini", "My voice (VoxCPM2)" → "VoxCPM2"), any other without its build note
     * ("Nara SAR (int8)" → "Nara SAR"). Empty when this build has no on-device models.
     */
    fun credits(): List<String> {
        if (store == null) return emptyList()
        val chosen = setOf(OnDeviceModel.ASR, OnDeviceModel.OCR, OnDeviceModel.TTS, OnDeviceModel.CLONE)
        return catalog().models.filter { m -> m.task !in chosen || m.gate.keys.any { OnDeviceOffer.verdict(m, it) != null } }
            .map { m -> creditName(m) }.filter { it.isNotBlank() }.distinct()
    }

    /** Deletes [model]'s folder; false when something stayed (a file still in use, as Windows keeps it). */
    fun remove(model: OnDeviceModel): Boolean {
        val s = store ?: return false
        val ok = s.delete(model)
        refresh()
        changed()
        return ok && s.state(model) == ModelState.MISSING
    }
}

/** [m]'s name as the About footer credits it ([OnDeviceModelsManager.credits]). */
internal fun creditName(m: OnDeviceModel): String {
    val name = m.name.ifBlank { m.id }.trim()
    val note = Regex("""^(.*?)\s*\(([^()]*)\)$""").find(name) ?: return name
    val (base, inside) = note.destructured
    return if (m.task == OnDeviceModel.TTS || m.task == OnDeviceModel.CLONE) inside.trim() else base.trim()
}
