package io.github.alalkipgen.autoflow.ui.quality

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.alalkipgen.autoflow.core.audio.AudioCheck
import io.github.alalkipgen.autoflow.core.audio.AudioFinding
import io.github.alalkipgen.autoflow.core.hash.Sha256
import io.github.alalkipgen.autoflow.core.audio.AudioMetrics
import io.github.alalkipgen.autoflow.core.quality.ReadBackFinding
import io.github.alalkipgen.autoflow.ui.components.*
import io.github.alalkipgen.autoflow.ui.i18n.*
import io.github.alalkipgen.autoflow.ui.icons.AfIcons
import io.github.alalkipgen.autoflow.ui.theme.AfSize
import io.github.alalkipgen.autoflow.ui.theme.AutoFlowColors
import io.github.alalkipgen.autoflow.ui.theme.GlassShapes

/**
 * The AudioCheck pill (P11-2b): "✓" or "⚠ n" once [file] is measured (asked in the background on first show); a tap
 * opens a glass dialog with each finding in plain words, the measured loudness, peak and length, [extra] (the take's
 * waveform) and ✨ Read back for [readBack] (P11-3b; a read-back that differs counts as one more finding). Nothing
 * shows while the flag is off ([LocalAudioChecks] = null), no ffmpeg is set up or the measurement has not landed.
 * [tag] prefixes the test tags.
 */
@Composable
internal fun AudioCheckPill(projectDir: String?, hash: String, file: String?, tag: String, mix: Boolean = false, labelled: Boolean = false,
    findings: (AudioChecks, AudioMetrics) -> List<AudioFinding>, readBack: ReadBacks.Clip? = null, extra: (@Composable () -> Unit)? = null) {
    val checks = LocalAudioChecks.current
    if (checks == null || projectDir == null || file == null) return
    LaunchedEffect(checks, projectDir, hash, file) { checks.request(projectDir, hash, file) }
    val readBacks = LocalReadBacks.current
    LaunchedEffect(readBacks, projectDir, readBack?.hash) { readBack?.let { readBacks?.load(projectDir, listOf(it.hash)) } }
    val heard = readBacks?.heard?.collectAsState()?.value
    val measured by checks.measured.collectAsState()
    val m = measured[AudioChecks.Key(projectDir, hash)] ?: return
    val list = findings(checks, m)
    // P11-3b: a read-back that differs from the text counts like one more finding.
    val differs = remember(heard, projectDir, readBack) { readBack != null && readBacks?.result(projectDir, readBack)?.let { it.finding != ReadBackFinding.SAME } == true }
    val count = list.size + if (differs) 1 else 0
    val language = LocalUiLanguage.current
    var open by remember(projectDir, hash) { mutableStateOf(false) }
    val title = tr(UiText.AUDIO_CHECK)
    val summary = if (count == 0) tr(UiText.AUDIO_OK) else tr(UiText.V3_ATTENTION_COUNT, "n" to count)
    val pill = @Composable {
        Box(Modifier.testTag(tag).sizeIn(minWidth = AfSize.Touch, minHeight = AfSize.Touch).clip(GlassShapes.Pill8)
            .clickable(role = Role.Button, onClickLabel = title) { open = true }
            .semantics(mergeDescendants = true) { contentDescription = "$title: $summary" }, contentAlignment = Alignment.Center) {
            GlassPill(if (count == 0) "✓" else "⚠ $count")
        }
    }
    if (labelled) WrapRow { AfText(My.breakSyllables(title), Modifier.align(Alignment.CenterVertically), muted = true); pill() } else pill()
    if (!open) return
    GlassDialog({ open = false }, AfIcons.Fill.Wave, if (count == 0) AutoFlowColors.Green else AutoFlowColors.Amber, title,
        Modifier.testTag("$tag-dialog"), footer = {
            GlassDialogButtons(GlassDialogAction(tr(UiText.CLOSE), { open = false }, tag = "$tag-close"))
        }) {
        if (list.isEmpty()) GlassFact(AfIcons.Fill.CheckCircle, tr(UiText.AUDIO_OK), iconColour = AutoFlowColors.Green, textModifier = Modifier.testTag("$tag-ok"))
        list.forEach { f ->
            GlassFact(AfIcons.Fill.Warn, AudioChecks.text(f, language, mix), iconColour = AutoFlowColors.Amber,
                textModifier = Modifier.testTag("$tag-${f.kind.name.lowercase()}"))
        }
        val row = @Composable { label: UiText, value: String, rowTag: String ->
            Row(Modifier.fillMaxWidth().testTag("$tag-row-$rowTag"), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                AfText(My.breakSyllables(tr(label)), Modifier.weight(1f))
                GlassRowValue(value)
            }
        }
        m.lufs?.let { row(UiText.AUDIO_LOUDNESS, "${one(it)} LUFS", "lufs") }
        m.truePeakDb?.let { row(UiText.AUDIO_PEAK_LEVEL, "${one(it)} dBTP", "peak") }
        row(UiText.LENGTH, tr(UiText.AUDIO_SECONDS, "s" to one(m.durationSec)), "length")
        extra?.invoke()
        readBack?.let { ReadBackSection(projectDir, it, tag) }
    }
}

/**
 * The export's mix check (P11-2b): the finished [file] as a MIX against its loudness [targetLufs] (no speech rules),
 * kept under the project's `.cache/audio-check/` by a hash of the file and [stamp] (exports are not artifacts).
 */
@Composable
internal fun MixCheck(projectDir: String?, file: String?, stamp: String, targetLufs: Double?, tag: String) {
    if (file == null) return
    val hash = remember(file, stamp) { AudioChecks.MIX + Sha256.hex("$file|$stamp".encodeToByteArray()).take(24) }
    AudioCheckPill(projectDir, hash, file, tag, mix = true, labelled = true, findings = { c, m ->
        c.findings(m, mix = true, targetLufs = targetLufs ?: AudioCheck.DEFAULT_TARGET_LUFS)
    })
}

private fun one(v: Double): String = (kotlin.math.round(v * 10) / 10).toString()
