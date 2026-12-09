package io.github.alalkipgen.autoflow.ui.ondevice

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.alalkipgen.autoflow.core.ondevice.VoiceRemoval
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
 * The on-device voice-removal card for every screen that offers it: what is downloaded and how
 * big (the three models with their licences — UVR credited), Download / the rest / Try again with real progress, a
 * device with too little free memory said plainly with Check again, and "Ready on this device". Nothing when this build
 * has no on-device engine ([VoiceRemovalStatus.Unavailable]). Opening it reads the files and free memory again.
 */
@Composable
fun VoiceRemovalCard(removals: VoiceRemovals, modifier: Modifier = Modifier, tag: String = "voice-removal") {
    LaunchedEffect(Unit) { removals.refresh() }
    val status by removals.status.collectAsState()
    if (status == VoiceRemovalStatus.Unavailable) return
    GlassCard(modifier.fillMaxWidth().testTag(tag), gap = 10.dp) {
        // What is downloaded (each model with its licence) sits behind the header's ⓘ, in every state; the card shows the state.
        GlassCardHeader(My.breakSyllables(tr(UiText.OD_VR_TITLE)), { SoftTile(AfIcons.Fill.Cpu, AutoFlowColors.Purple, size = 30.dp) },
            end = { GlassInfoButton(tr(UiText.OD_VR_TITLE), Modifier.testTag("$tag-models-info")) { Models(removals, tag) } })
        when (val s = status) {
            VoiceRemovalStatus.Ready -> GlassFact(AfIcons.Fill.CheckCircle, My.breakSyllables(tr(UiText.OD_READY)), Modifier.testTag("$tag-ready"),
                colour = AutoFlowColors.Green, iconColour = AutoFlowColors.Green)
            is VoiceRemovalStatus.NeedsDownload -> {
                GlassButton(My.breakSyllables(tr(if (s.bytes < s.total) UiText.OD_DOWNLOAD_REST else UiText.OD_DOWNLOAD, "size" to sizeText(s.bytes))),
                    { removals.download() }, Modifier.fillMaxWidth().testTag("$tag-download"), kind = ButtonKind.Primary, icon = AfIcons.Regular.DownloadSimple)
            }
            is VoiceRemovalStatus.Downloading -> {
                GlassProgress(if (s.total > 0) (s.done.toFloat() / s.total).coerceIn(0f, 1f) else null, Modifier.testTag("$tag-progress"))
                GlassFact(AfIcons.Regular.DownloadSimple, My.breakSyllables(tr(UiText.OD_DOWNLOADING, "done" to sizeText(s.done), "total" to sizeText(s.total))),
                    caption = true)
            }
            is VoiceRemovalStatus.DownloadFailed -> {
                GlassCallout(AfIcons.Fill.XCircle, My.breakSyllables(tr(UiText.OD_DOWNLOAD_FAILED, "detail" to s.reason)), AutoFlowColors.Failed,
                    textModifier = Modifier.testTag("$tag-failed"))
                GlassButton(My.breakSyllables(tr(UiText.RETRY)), { removals.download() }, Modifier.testTag("$tag-retry"), icon = AfIcons.Regular.DownloadSimple,
                    small = true)
            }
            is VoiceRemovalStatus.LowMemory -> {
                GlassCallout(AfIcons.Fill.Warn, My.breakSyllables(tr(UiText.OD_LOW_MEMORY, "free" to sizeText(s.free), "need" to sizeText(VoiceRemoval.MEMORY_BYTES))),
                    AutoFlowColors.Amber, textModifier = Modifier.testTag("$tag-low-memory"))
                GlassButton(My.breakSyllables(tr(UiText.OD_CHECK_AGAIN)), { removals.refresh() }, Modifier.testTag("$tag-check"), small = true)
            }
            VoiceRemovalStatus.Unavailable -> {}
        }
    }
}

/** "Downloads once (83 MB): Spleeter 2-stem (int8) · MIT, UVR-MDX-Net 9482 · MIT (credit: Ultimate Vocal Remover), …" */
@Composable
private fun Models(removals: VoiceRemovals, tag: String) {
    val models = removals.models
    val names = models.joinToString(", ") { m -> listOf(m.name.ifBlank { m.id }, m.license).filter { it.isNotBlank() }.joinToString(" · ") }
    InfoParagraph(tr(UiText.OD_VR_MODELS, "size" to sizeText(models.sumOf { it.bytes }), "names" to names), modifier = Modifier.testTag("$tag-models"))
}

/** 82 777 325 → "83 MB", 2 451 000 000 → "2.5 GB" (decimal units, as the stores and phones show them). */
internal fun sizeText(bytes: Long): String = when {
    bytes >= 999_500_000L -> "${(bytes + 50_000_000L) / 100_000_000L / 10.0} GB"
    bytes >= 999_500L -> "${(bytes + 500_000L) / 1_000_000L} MB"
    else -> "${(bytes.coerceAtLeast(0) + 500L) / 1_000L} KB"
}
