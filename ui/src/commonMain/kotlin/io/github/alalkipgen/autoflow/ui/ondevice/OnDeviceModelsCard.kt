package io.github.alalkipgen.autoflow.ui.ondevice

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.alalkipgen.autoflow.core.ondevice.DeviceCheck
import io.github.alalkipgen.autoflow.core.ondevice.DeviceFit
import io.github.alalkipgen.autoflow.core.ondevice.Fit
import io.github.alalkipgen.autoflow.ui.components.ButtonKind
import io.github.alalkipgen.autoflow.ui.components.GlassButton
import io.github.alalkipgen.autoflow.ui.components.GlassCallout
import io.github.alalkipgen.autoflow.ui.components.GlassCard
import io.github.alalkipgen.autoflow.ui.components.GlassCardHeader
import io.github.alalkipgen.autoflow.ui.components.GlassFact
import io.github.alalkipgen.autoflow.ui.components.GlassInfoButton
import io.github.alalkipgen.autoflow.ui.components.InfoParagraph
import io.github.alalkipgen.autoflow.ui.components.GlassProgress
import io.github.alalkipgen.autoflow.ui.components.SoftTile
import io.github.alalkipgen.autoflow.ui.i18n.My
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.i18n.tr
import io.github.alalkipgen.autoflow.ui.icons.AfIcons
import io.github.alalkipgen.autoflow.ui.theme.AutoFlowColors

/**
 * The on-device models card of a Source card choice: [title]; behind the ⓘ what is downloaded and how big (each model
 * with its licence) and each gated model's Detail sheet ([ModelDetail]); Download / the rest / Try again with real
 * progress, and "Ready on this device". Before a download it says how the set fits this device
 * ([OnDeviceModelSet.deviceCheck]); not enough memory or space turns Download off.
 * Nothing when this build cannot offer the set. Opening it reads the files again.
 */
@Composable
fun OnDeviceModelsCard(set: OnDeviceModelSet, title: String, modifier: Modifier = Modifier, tag: String = "on-device-models") {
    LaunchedEffect(Unit) { set.refresh() }
    val status by set.status.collectAsState()
    if (status == ModelSetStatus.Unavailable) return
    val check = remember(status) { set.deviceCheck() }
    val low = remember(status) { set.lowMemoryNow() }
    val off = check?.fit?.downloadOff == true
    GlassCard(modifier.fillMaxWidth().testTag(tag), gap = 10.dp) {
        // What is downloaded (each model with its licence) sits behind the header's ⓘ, in every state; the card shows the state.
        GlassCardHeader(My.breakSyllables(title), { SoftTile(AfIcons.Fill.Cpu, AutoFlowColors.Purple, size = 30.dp) },
            end = { GlassInfoButton(title, Modifier.testTag("$tag-models-info")) {
                Models(set, tag)
                set.models.filter { it.bench.isNotEmpty() || it.minutesPer10Min != null || it.phone != null }.forEach { ModelDetail(it, check, tag) }
            } })
        when (val s = status) {
            ModelSetStatus.Ready -> {
                GlassFact(AfIcons.Fill.CheckCircle, My.breakSyllables(tr(UiText.OD_READY)), Modifier.testTag("$tag-ready"),
                    colour = AutoFlowColors.Green, iconColour = AutoFlowColors.Green)
                low?.let { (free, need) ->
                    GlassFact(AfIcons.Fill.Warn, My.breakSyllables(tr(UiText.OD_DEVICE_LOW_NOW, "free" to sizeText(free), "need" to sizeText(need))),
                        iconColour = AutoFlowColors.Amber, caption = true, textModifier = Modifier.testTag("$tag-low-now"))
                }
            }
            is ModelSetStatus.NeedsDownload -> {
                check?.let { DeviceLine(it, tag) }
                GlassButton(My.breakSyllables(tr(if (s.bytes < s.total) UiText.OD_DOWNLOAD_REST else UiText.OD_DOWNLOAD, "size" to sizeText(s.bytes))),
                    { set.download() }, Modifier.fillMaxWidth().testTag("$tag-download"), kind = ButtonKind.Primary, enabled = !off,
                    icon = AfIcons.Regular.DownloadSimple)
            }
            is ModelSetStatus.Downloading -> {
                GlassProgress(if (s.total > 0) (s.done.toFloat() / s.total).coerceIn(0f, 1f) else null, Modifier.testTag("$tag-progress"))
                GlassFact(AfIcons.Regular.DownloadSimple, My.breakSyllables(tr(UiText.OD_DOWNLOADING, "done" to sizeText(s.done), "total" to sizeText(s.total))),
                    caption = true)
            }
            is ModelSetStatus.DownloadFailed -> {
                GlassCallout(AfIcons.Fill.XCircle, My.breakSyllables(tr(UiText.OD_DOWNLOAD_FAILED, "detail" to s.reason)), AutoFlowColors.Failed,
                    textModifier = Modifier.testTag("$tag-failed"))
                check?.let { DeviceLine(it, tag) }
                GlassButton(My.breakSyllables(tr(UiText.RETRY)), { set.download() }, Modifier.testTag("$tag-retry"), enabled = !off,
                    icon = AfIcons.Regular.DownloadSimple, small = true)
            }
            ModelSetStatus.Unavailable -> {}
        }
    }
}

/** "Downloads once (230 MB): SenseVoice Small (int8) · FunASR Model License 1.1, Silero VAD · MIT. Nothing is uploaded." */
@Composable
private fun Models(set: OnDeviceModelSet, tag: String) {
    val models = set.models
    val names = models.joinToString(", ") { m -> listOf(m.name.ifBlank { m.id }, m.license).filter { it.isNotBlank() }.joinToString(" · ") }
    InfoParagraph(tr(UiText.OD_VR_MODELS, "size" to sizeText(models.sumOf { it.bytes }), "names" to names), modifier = Modifier.testTag("$tag-models"))
}

/** "This device — 4 GB RAM, 2 cores: may be slow"; a fit with nothing known says nothing. */
@Composable
internal fun DeviceLine(c: DeviceCheck, tag: String) {
    val facts = listOfNotNull(c.device.ramBytes?.let { tr(UiText.OD_DEVICE_RAM, "size" to sizeText(it)) },
        c.device.cores?.let { tr(UiText.OD_DEVICE_CORES, "n" to it.toString()) }).joinToString(", ")
    if (c.fit == Fit.FITS && facts.isEmpty()) return
    val text = when (c.fit) {
        Fit.FITS -> tr(UiText.OD_DEVICE_FITS, "facts" to facts)
        Fit.SLOW -> tr(UiText.OD_DEVICE_SLOW, "facts" to facts)
        Fit.NO_MEMORY -> tr(UiText.OD_DEVICE_NO_MEMORY, "facts" to facts, "need" to sizeText(c.needRamBytes ?: 0))
        Fit.NO_STORAGE -> tr(UiText.OD_DEVICE_NO_STORAGE, "need" to sizeText((c.left * DeviceFit.SPARE_STORAGE).toLong()),
            "free" to sizeText(c.device.freeBytes ?: 0))
    }
    val (icon, colour) = when (c.fit) {
        Fit.FITS -> AfIcons.Fill.CheckCircle to AutoFlowColors.Green
        Fit.SLOW -> AfIcons.Fill.Warn to AutoFlowColors.Amber
        Fit.NO_MEMORY, Fit.NO_STORAGE -> AfIcons.Fill.XCircle to AutoFlowColors.Failed
    }
    GlassFact(icon, My.breakSyllables(text), iconColour = colour, caption = true, textModifier = Modifier.testTag("$tag-device-${c.fit.name.lowercase()}"))
}
