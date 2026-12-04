package io.github.alalkipgen.autoflow.ui.voice

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.alalkipgen.autoflow.core.model.VoiceTool
import io.github.alalkipgen.autoflow.media.render.RenderState
import io.github.alalkipgen.autoflow.ui.components.*
import io.github.alalkipgen.autoflow.ui.i18n.*
import io.github.alalkipgen.autoflow.ui.icons.AfIcons
import io.github.alalkipgen.autoflow.ui.ondevice.VoiceRemovalCard
import io.github.alalkipgen.autoflow.ui.ondevice.VoiceRemovalStatus
import io.github.alalkipgen.autoflow.ui.recap.RecapModel
import io.github.alalkipgen.autoflow.ui.subtitles.SubProgressCard
import io.github.alalkipgen.autoflow.ui.theme.AutoFlowColors

/**
 * Separate voices and music (F5 U-6b, D-217; the Clean up sound layout): the file card (Purple), the on-device card
 * ([VoiceRemovalCard]: download, memory, ready), the note on the 3 dB, the run (the job card with the bar and Cancel;
 * cancelled amber, failed red with the reason), then the two files — Music & effects and Voices — each with play and
 * Share / Save to Music on a phone, Open folder on a computer.
 */
@Composable
internal fun SplitStep(split: VoiceSplitModel, voice: VoiceTool?, dir: String?, title: String) {
    val s by split.state.collectAsState()
    val runs by split.runs.collectAsState()
    val status by split.removals.status.collectAsState()
    LaunchedEffect(dir, voice?.source, status == VoiceRemovalStatus.Ready) { split.show() }
    val source = voice?.source
    if (source != null) {
        GlassCard(Modifier.testTag("voice-split-file"), tint = AutoFlowColors.Purple, tintAlpha = .12f, gap = 10.dp) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                SoftTile(AfIcons.Regular.FileAudio, AutoFlowColors.Purple, size = 40.dp)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    val name = source.file.substringAfterLast('/')
                    AfText(name, Modifier.semantics { contentDescription = name }, mono = true, bold = true, maxLines = 1, ellipsis = true)
                    AfText(RecapModel.clock(source.durationMs), muted = true, size = 12.sp)
                }
            }
            GlassFact(AfIcons.Regular.Info, My.breakSyllables(tr(UiText.VA_SPLIT_NOTE)), colour = AutoFlowColors.Muted, caption = true)
        }
        VoiceRemovalCard(split.removals, tag = "voice-split-removal")
    }
    if (s.dir != dir || dir == null) return
    s.busy?.let { SubProgressCard(My.breakSyllables(it.text(LocalUiLanguage.current)), "voice-split-busy") }
    val run = runs.lastOrNull { it.output == s.music }
    when (val state = run?.state) {
        is RenderState.Queued, is RenderState.Running -> JobCard(tr(UiText.VA_SPLIT),
            if (state is RenderState.Running) StudioStatus.RUNNING else StudioStatus.QUEUED,
            My.breakSyllables(tr(UiText.VA_SPLITTING, "percent" to ((state as? RenderState.Running)?.fraction ?: 0.0).times(100).toInt())),
            Modifier.testTag("voice-split-job"), progress = (state as? RenderState.Running)?.fraction?.toFloat(), indeterminate = state is RenderState.Queued,
            tile = CardTile(AfIcons.Fill.ArrowsSplit, AutoFlowColors.Purple)) {
            GlassButton(My.breakSyllables(tr(UiText.CANCEL)), split::cancel, Modifier.testTag("voice-split-cancel"), kind = ButtonKind.Danger,
                icon = AfIcons.Regular.Close, small = true)
        }
        is RenderState.Cancelled -> GlassCallout(AfIcons.Fill.Warn, My.breakSyllables(tr(UiText.SUB_BURN_CANCELLED)), AutoFlowColors.Amber,
            textModifier = Modifier.testTag("voice-split-cancelled"))
        is RenderState.Failed -> GlassCallout(AfIcons.Fill.XCircle, My.breakSyllables(tr(UiText.RESULT_DETAIL, "detail" to state.reason)),
            AutoFlowColors.Failed, textModifier = Modifier.testTag("voice-split-failed"))
        else -> {}
    }
    val ready = remember(s, run?.state) { split.ready() }
    if (ready != null) GlassCard(Modifier.testTag("voice-split-result"), tint = AutoFlowColors.Green, tintAlpha = .12f,
        outline = AutoFlowColors.Green.copy(alpha = .45f), outlineWidth = 1.dp, gap = 10.dp) {
        GlassFact(AfIcons.Fill.CheckCircle, My.breakSyllables(tr(UiText.VA_SPLIT_DONE)), colour = AutoFlowColors.Green, iconColour = AutoFlowColors.Green)
        var playing by remember { mutableStateOf<String?>(null) }
        listOf(Triple(UiText.VA_SPLIT_MUSIC, ready.first, "music"), Triple(UiText.VA_SPLIT_VOICES, ready.second, "voices")).forEach { (label, path, key) ->
            Column(Modifier.fillMaxWidth().testTag("voice-split-$key"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    AudioPlayButton(path, playing == path, { playing = if (playing == path) null else path }, glass = true,
                        glassIcon = AfIcons.Fill.Play, playingIcon = AfIcons.Fill.Pause, playingTone = AutoFlowColors.Cyan)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        AfText(My.breakSyllables(tr(label)), weight = FontWeight.Bold)
                        MonoText(path.substringAfterLast('/'), 12.sp, AutoFlowColors.Muted)
                    }
                }
                WrapRow {
                    if (split.sharesFiles) {
                        GlassButton(My.breakSyllables(tr(UiText.SHARE)), { split.share(path, title) }, Modifier.testTag("voice-split-$key-share"),
                            icon = AfIcons.Regular.Share, small = true)
                        GlassButton(My.breakSyllables(tr(UiText.VA_SAVE_MUSIC)), { split.saveToMusic(path) }, Modifier.testTag("voice-split-$key-music"),
                            icon = AfIcons.Regular.MusicNote, small = true)
                    } else GlassButton(My.breakSyllables(tr(UiText.OPEN_FOLDER)), { split.openFolder(path) }, Modifier.testTag("voice-split-$key-folder"),
                        icon = AfIcons.Regular.FolderOpen, small = true)
                }
            }
        }
    }
    s.notice?.let {
        GlassCallout(if (s.ok) AfIcons.Fill.CheckCircle else AfIcons.Fill.Warn, My.breakSyllables(it.text(LocalUiLanguage.current)),
            if (s.ok) AutoFlowColors.Green else AutoFlowColors.Amber, textModifier = Modifier.testTag("voice-split-notice"))
    }
}

/** The sticky bar: Separate, on when the models are ready and nothing is separating. */
@Composable
internal fun SplitSticky(split: VoiceSplitModel, dir: String?) {
    val s by split.state.collectAsState()
    val runs by split.runs.collectAsState()
    val status by split.removals.status.collectAsState()
    val running = s.dir == dir && runs.lastOrNull { it.output == s.music }?.state?.finished == false
    StickyActionBar(primary = StudioAction(My.breakSyllables(tr(UiText.VA_SPLIT_RUN)), { split.split() },
        enabled = status == VoiceRemovalStatus.Ready && !running && (s.busy == null || s.dir != dir), tag = "voice-split-run", icon = AfIcons.Fill.ArrowsSplit))
}
