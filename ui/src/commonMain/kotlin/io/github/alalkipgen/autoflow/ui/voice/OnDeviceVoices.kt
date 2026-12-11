package io.github.alalkipgen.autoflow.ui.voice

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModel
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceOffer
import io.github.alalkipgen.autoflow.core.recap.VoiceLock
import io.github.alalkipgen.autoflow.ui.components.GlassFilterChip
import io.github.alalkipgen.autoflow.ui.components.WrapRow
import io.github.alalkipgen.autoflow.ui.i18n.My
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.i18n.tr
import io.github.alalkipgen.autoflow.ui.ondevice.OnDeviceModelsCard
import io.github.alalkipgen.autoflow.ui.ondevice.VoicesOnDevice

/** Burmese voices on this device (Nara Mini) in the voice-lock pickers: free and offline, next to the Edge and Gemini voices. */
object OnDeviceVoices {
    /** [VoiceLock.provider] of an on-device lock; its model is the voice's id in the model list, its voice the voice's name. */
    const val PROVIDER = "on-device"

    /** An on-device job's pace (lines a minute): nothing is sent, so only the device's own speed limits it. */
    const val RPM = 120

    /** The lock a voice chip sets. */
    fun lock(m: OnDeviceModel): VoiceLock = VoiceLock(PROVIDER, m.id, name(m), "my")

    /** "Shoon" from "Shoon (Nara Mini)". */
    fun name(m: OnDeviceModel): String = m.name.substringBefore(" (").ifBlank { m.id }

    /** The app's [VoicesOnDevice] when the app's modules are running (null in a build or test without them). */
    fun installed(): VoicesOnDevice? =
        runCatching { org.koin.mp.KoinPlatformTools.defaultContext().getOrNull()?.getOrNull<VoicesOnDevice>() }.getOrNull()
}

/** A voice that costs nothing — Edge or on this device: no Gemini cost, no token budget. */
fun freeVoice(lock: VoiceLock?): Boolean = lock?.provider == EdgeVoices.PROVIDER || lock?.provider == OnDeviceVoices.PROVIDER

/**
 * The voices on this device for Burmese, best verdict first (a choice under the bar says so): a tap locks to that voice.
 * The picked voice shows its download card until it is here — one voice downloaded at a time. Nothing when this build
 * offers none ([voices] null or no voice listed).
 */
@Composable
fun OnDeviceVoiceChips(lock: VoiceLock?, enabled: Boolean, tag: String, voices: VoicesOnDevice? = remember { OnDeviceVoices.installed() },
    onPick: (VoiceLock) -> Unit) {
    val set = voices ?: return
    val choices = remember(set) { set.choices() }
    if (choices.isEmpty()) return
    InfoLabel(tr(UiText.OD_VOICES_SHORT), tr(UiText.OD_VOICES_INFO), "$tag-info-device")
    WrapRow {
        choices.forEach { m ->
            val on = lock?.provider == OnDeviceVoices.PROVIDER && lock.model == m.id
            val label = OnDeviceVoices.name(m) + if (m.gate["my"] == OnDeviceOffer.BELOW) " · ⚠ ${tr(UiText.OD_VOICE_LESS_CLEAR)}" else ""
            GlassFilterChip(My.breakSyllables(label), on, { onPick(OnDeviceVoices.lock(m)) }, Modifier.testTag("$tag-device-${m.id}"), enabled = enabled)
        }
    }
    val picked = lock?.takeIf { it.provider == OnDeviceVoices.PROVIDER && choices.any { m -> m.id == it.model } }
    LaunchedEffect(picked?.model) { set.use(picked?.model) }
    if (picked != null) OnDeviceModelsCard(set, tr(UiText.OD_VOICE_TITLE, "name" to picked.voice), tag = "$tag-device-models")
}
