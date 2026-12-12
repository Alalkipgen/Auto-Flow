package io.github.alalkipgen.autoflow.ui.voice

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import io.github.alalkipgen.autoflow.ui.components.AfIconButton
import io.github.alalkipgen.autoflow.ui.components.AfText
import io.github.alalkipgen.autoflow.ui.components.playToEnd
import io.github.alalkipgen.autoflow.ui.components.rememberClipPlayer
import io.github.alalkipgen.autoflow.ui.ondevice.ModelSetStatus
import io.github.alalkipgen.autoflow.ui.theme.AfType
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModel
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModelStore
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceOffer
import io.github.alalkipgen.autoflow.core.recap.VoiceLock
import io.github.alalkipgen.autoflow.ui.components.ButtonKind
import io.github.alalkipgen.autoflow.ui.components.GlassButton
import io.github.alalkipgen.autoflow.ui.components.GlassCallout
import io.github.alalkipgen.autoflow.ui.components.GlassCard
import io.github.alalkipgen.autoflow.ui.components.GlassCardHeader
import io.github.alalkipgen.autoflow.ui.components.GlassFact
import io.github.alalkipgen.autoflow.ui.components.GlassFilterChip
import io.github.alalkipgen.autoflow.ui.components.GlassProgress
import io.github.alalkipgen.autoflow.ui.components.GlassSwitchRow
import io.github.alalkipgen.autoflow.ui.components.SoftTile
import io.github.alalkipgen.autoflow.ui.components.WrapRow
import io.github.alalkipgen.autoflow.ui.i18n.LocalUiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.My
import io.github.alalkipgen.autoflow.ui.i18n.UiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.i18n.tr
import io.github.alalkipgen.autoflow.ui.icons.AfIcons
import io.github.alalkipgen.autoflow.ui.ondevice.MyVoice
import io.github.alalkipgen.autoflow.ui.ondevice.OnDeviceModelsCard
import io.github.alalkipgen.autoflow.ui.ondevice.VoicesOnDevice
import io.github.alalkipgen.autoflow.ui.ondevice.sizeText
import io.github.alalkipgen.autoflow.ui.theme.AutoFlowColors
import kotlin.math.roundToLong

/** Burmese voices on this device (Nara Mini) in the voice-lock pickers: free and offline, next to the Edge and Gemini voices. */
object OnDeviceVoices {
    /** [VoiceLock.provider] of an on-device lock; its model is the voice's id in the model list, its voice the voice's name. */
    const val PROVIDER = "on-device"

    /** An on-device job's pace (lines a minute): nothing is sent, so only the device's own speed limits it. */
    const val RPM = 120

    /** The lock a voice chip sets. */
    fun lock(m: OnDeviceModel): VoiceLock = VoiceLock(PROVIDER, m.id, name(m), "my")

    /** [VoiceLock.voice] of the cloned voice's lock ("My voice"); its model is the clone model's id. */
    const val CLONE_VOICE = OnDeviceModelStore.MY_VOICE

    /** The cloned voice's pace (lines a minute): one take at a time, each about ten times as long as its speech. */
    const val CLONE_RPM = 1

    /** The lock the My voice chip sets. */
    fun cloneLock(m: OnDeviceModel): VoiceLock = VoiceLock(PROVIDER, m.id, CLONE_VOICE, "my")

    /** [lock] is the cloned voice. */
    fun isClone(lock: VoiceLock?): Boolean = lock?.provider == PROVIDER && lock.voice == CLONE_VOICE

    /** "Shoon · Nara Mini" / "My voice · VoxCPM2", in [language] for the cloned voice. */
    fun label(lock: VoiceLock, language: UiLanguage): String =
        if (isClone(lock)) "${UiText.OD_MY_VOICE.text(language)} · VoxCPM2" else "${lock.voice} · Nara Mini"

    /** "Shoon" from "Shoon (Nara Mini)". */
    fun name(m: OnDeviceModel): String = m.name.substringBefore(" (").ifBlank { m.id }

    /** The app's [VoicesOnDevice] when the app's modules are running (null in a build or test without them). */
    fun installed(): VoicesOnDevice? =
        runCatching { org.koin.mp.KoinPlatformTools.defaultContext().getOrNull()?.getOrNull<VoicesOnDevice>() }.getOrNull()

    /** The app's [MyVoice] (the cloned voice's clip) when the app's modules are running. */
    fun myVoice(): MyVoice? =
        runCatching { org.koin.mp.KoinPlatformTools.defaultContext().getOrNull()?.getOrNull<MyVoice>() }.getOrNull()
}

/** A voice that costs nothing — Edge or on this device: no Gemini cost, no token budget. */
fun freeVoice(lock: VoiceLock?): Boolean = lock?.provider == EdgeVoices.PROVIDER || lock?.provider == OnDeviceVoices.PROVIDER

/**
 * The voices on this device for Burmese, best verdict first (a choice under the bar says so): a tap locks to that voice.
 * The picked voice shows its download card until it is here — one voice downloaded at a time. My voice, the cloned
 * voice, comes last where this system offers it (always ⚠); picked, it shows [MyVoiceCard] with its own download card.
 * Nothing when this build offers none ([voices] null or no voice listed).
 */
@Composable
fun OnDeviceVoiceChips(lock: VoiceLock?, enabled: Boolean, tag: String, voices: VoicesOnDevice? = remember { OnDeviceVoices.installed() },
    myVoice: MyVoice? = remember { OnDeviceVoices.myVoice() }, onPick: (VoiceLock) -> Unit) {
    val set = voices ?: return
    val choices = remember(set) { set.choices() }
    val clone = remember(set) { set.clone()?.takeIf { myVoice != null } }
    if (choices.isEmpty() && clone == null) return
    InfoLabel(tr(UiText.OD_VOICES_SHORT), tr(UiText.OD_VOICES_INFO), "$tag-info-device")
    WrapRow {
        choices.forEach { m ->
            val on = lock?.provider == OnDeviceVoices.PROVIDER && lock.model == m.id
            val label = OnDeviceVoices.name(m) + if (m.gate["my"] == OnDeviceOffer.BELOW) " · ⚠ ${tr(UiText.OD_VOICE_LESS_CLEAR)}" else ""
            GlassFilterChip(My.breakSyllables(label), on, { onPick(OnDeviceVoices.lock(m)) }, Modifier.testTag("$tag-device-${m.id}"), enabled = enabled)
        }
        if (clone != null) {
            val on = OnDeviceVoices.isClone(lock) && lock?.model == clone.id
            GlassFilterChip(My.breakSyllables("${tr(UiText.OD_MY_VOICE)} · ⚠ ${tr(UiText.OD_VOICE_LESS_CLEAR)}"), on, { onPick(OnDeviceVoices.cloneLock(clone)) },
                Modifier.testTag("$tag-device-my-voice"), enabled = enabled)
        }
    }
    val picked = lock?.takeIf { it.provider == OnDeviceVoices.PROVIDER && (choices.any { m -> m.id == it.model } || (clone != null && it.model == clone.id)) }
    LaunchedEffect(picked?.model) { set.use(picked?.model) }
    when {
        picked == null -> {}
        clone != null && picked.model == clone.id && myVoice != null -> MyVoiceCard(set, clone, myVoice, "$tag-my-voice")
        else -> {
            choices.firstOrNull { it.id == picked.model }?.let { m -> VoiceSampleRow(set, m, "$tag-sample") }
            OnDeviceModelsCard(set, tr(UiText.OD_VOICE_TITLE, "name" to picked.voice), tag = "$tag-device-models")
        }
    }
}

/**
 * "▶ Hear Shoon before you download: a short sample (404 KB)" while the picked voice is not here: the first tap fetches
 * the sample (checked like a model file, kept), then it plays; a failed fetch says so and the next tap tries again.
 * [example] (the cloned voice's, labeled as an example) shows its own words and stays once the model is here.
 */
@Composable
internal fun VoiceSampleRow(set: VoicesOnDevice, m: OnDeviceModel, tag: String, example: Boolean = false) {
    val sample = m.sample ?: return
    val status by set.status.collectAsState()
    if (status == ModelSetStatus.Unavailable || (status == ModelSetStatus.Ready && !example)) return
    val scope = rememberCoroutineScope()
    var path by remember(m.id) { mutableStateOf<String?>(null) }
    var playing by remember(m.id) { mutableStateOf(false) }
    var busy by remember(m.id) { mutableStateOf(false) }
    var failed by remember(m.id) { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().testTag(tag), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val p = path
        if (playing && p != null) SamplePlaying(p, "$tag-stop") { playing = false }
        else AfIconButton(AfIcons.Fill.Play, tr(UiText.OD_VOICE_SAMPLE_PLAY), {
            failed = false
            if (p != null) playing = true
            else scope.launch {
                busy = true
                val got = set.sample(m)
                busy = false
                if (got == null) failed = true else { path = got; playing = true }
            }
        }, Modifier.testTag("$tag-play"), enabled = !busy)
        val text = when {
            failed -> tr(UiText.OD_VOICE_SAMPLE_FAILED)
            example -> tr(UiText.MY_VOICE_EXAMPLE, "size" to sizeText(sample.bytes))
            else -> tr(UiText.OD_VOICE_SAMPLE, "name" to OnDeviceVoices.name(m), "size" to sizeText(sample.bytes))
        }
        AfText(My.breakSyllables(text), Modifier.weight(1f).testTag("$tag-text"), muted = !failed, color = if (failed) AutoFlowColors.Amber else null,
            type = AfType.Caption)
    }
}

/** The sample playing, with Stop; "Playback is not available here" for two seconds where nothing can play it. */
@Composable
private fun SamplePlaying(path: String, tag: String, done: () -> Unit) {
    val player = rememberClipPlayer(path)
    if (player == null) {
        AfText(tr(UiText.PLAYBACK_UNAVAILABLE), Modifier.testTag("$tag-unavailable"), muted = true, type = AfType.Caption)
        LaunchedEffect(path) { kotlinx.coroutines.delay(2_000); done() }
        return
    }
    LaunchedEffect(player) { playToEnd(player); done() }
    AfIconButton(AfIcons.Fill.Square, tr(UiText.AUDIO_STOP), { player.pause(); done() }, Modifier.testTag(tag), selected = true)
}

/**
 * My voice, picked: what it is, an example of a cloned voice (until the user's own clip is ready), and its cost in size,
 * memory and speed; the consent switch ("This is my voice, or I have
 * permission to use it."), which alone turns on Choose a clip; the clip kept (its length) with Remove, which deletes
 * the clip; then the model's download card ([OnDeviceModelsCard], with its Detail sheet
 * and this device's fit). The warning line stays in every state.
 */
@Composable
internal fun MyVoiceCard(set: VoicesOnDevice, clone: OnDeviceModel, voice: MyVoice, tag: String) {
    LaunchedEffect(Unit) { voice.refresh() }
    val state by voice.state.collectAsState()
    var consent by remember { mutableStateOf(false) }
    var removeFailed by remember { mutableStateOf(false) }
    val title = tr(UiText.MY_VOICE_TITLE)
    GlassCard(Modifier.fillMaxWidth().testTag(tag), gap = 10.dp) {
        GlassCardHeader(My.breakSyllables(title), { SoftTile(AfIcons.Fill.UserSound, AutoFlowColors.Purple, size = 30.dp) })
        GlassFact(AfIcons.Fill.Info, My.breakSyllables(tr(UiText.MY_VOICE_INFO)), Modifier.testTag("$tag-info"), caption = true)
        if (state !is MyVoice.State.Ready) VoiceSampleRow(set, clone, "$tag-example", example = true)
        val cost = arrayOf("size" to sizeText(set.models.sumOf { it.bytes }),
            "memory" to sizeText((clone.peakRamMb ?: 0) * 1_000_000L), "min" to (clone.minutesPer10Min ?: 0.0).roundToLong().toString())
        // On a phone the figures are the phone run's (the catalog's onPhone()), so the text names that phone.
        val heavy = if (set.onPhone) tr(UiText.MY_VOICE_HEAVY_PHONE, *cost, "device" to clone.phone?.device.orEmpty()) else tr(UiText.MY_VOICE_HEAVY, *cost)
        GlassCallout(AfIcons.Fill.Warn, My.breakSyllables(heavy), AutoFlowColors.Amber, textModifier = Modifier.testTag("$tag-heavy"))
        GlassCallout(AfIcons.Fill.Warn, My.breakSyllables(tr(UiText.MY_VOICE_WARNING)), AutoFlowColors.Amber, textModifier = Modifier.testTag("$tag-warning"))
        when (val s = state) {
            is MyVoice.State.Ready -> {
                GlassFact(AfIcons.Fill.CheckCircle, My.breakSyllables(tr(UiText.MY_VOICE_READY, "seconds" to s.seconds)), Modifier.testTag("$tag-ready"),
                    colour = AutoFlowColors.Green, iconColour = AutoFlowColors.Green)
                if (removeFailed) GlassCallout(AfIcons.Fill.XCircle, My.breakSyllables(tr(UiText.MY_VOICE_REMOVE_FAILED)), AutoFlowColors.Failed,
                    textModifier = Modifier.testTag("$tag-remove-failed"))
                GlassButton(My.breakSyllables(tr(UiText.MY_VOICE_REMOVE)), { removeFailed = !voice.remove(); set.refresh() },
                    Modifier.testTag("$tag-remove"), kind = ButtonKind.Danger, icon = AfIcons.Regular.Trash, small = true)
            }
            MyVoice.State.Working -> {
                GlassProgress(null, Modifier.testTag("$tag-working"))
                GlassFact(AfIcons.Regular.FileAudio, My.breakSyllables(tr(UiText.MY_VOICE_WORKING)), caption = true)
            }
            is MyVoice.State.Failed -> GlassCallout(AfIcons.Fill.XCircle, My.breakSyllables(s.notice.text(LocalUiLanguage.current)),
                AutoFlowColors.Failed, textModifier = Modifier.testTag("$tag-failed"))
            MyVoice.State.None -> GlassFact(AfIcons.Regular.FileAudio, My.breakSyllables(tr(UiText.MY_VOICE_NEEDS_CLIP)), Modifier.testTag("$tag-none"), caption = true)
        }
        if (state != MyVoice.State.Working) {
            GlassSwitchRow(My.breakSyllables(tr(UiText.MY_VOICE_CONSENT)), consent, { consent = it }, Modifier.testTag("$tag-consent"))
            GlassButton(My.breakSyllables(tr(if (state is MyVoice.State.Ready) UiText.MY_VOICE_CHOOSE_AGAIN else UiText.MY_VOICE_CHOOSE)),
                { voice.dismiss(); voice.choose(consent) }, Modifier.fillMaxWidth().testTag("$tag-choose"),
                kind = if (state is MyVoice.State.Ready) ButtonKind.Secondary else ButtonKind.Primary, enabled = consent, icon = AfIcons.Regular.FileAudio)
        }
    }
    OnDeviceModelsCard(set, tr(UiText.OD_VOICE_TITLE, "name" to tr(UiText.OD_MY_VOICE)), tag = "$tag-models")
}
