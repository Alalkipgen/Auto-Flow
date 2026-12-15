package io.github.alalkipgen.autoflow.ui.dubbing

import io.github.alalkipgen.autoflow.ui.icons.AfIcons
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.alalkipgen.autoflow.core.dubbing.DubExportCheck
import io.github.alalkipgen.autoflow.core.model.DubOriginal
import io.github.alalkipgen.autoflow.core.model.Mode
import io.github.alalkipgen.autoflow.ui.pack.RenderPackageCard
import io.github.alalkipgen.autoflow.ui.pack.RenderPlan
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleDoc
import io.github.alalkipgen.autoflow.media.audio.DubMixer
import io.github.alalkipgen.autoflow.media.render.RenderState
import io.github.alalkipgen.autoflow.ui.components.*
import io.github.alalkipgen.autoflow.ui.i18n.*
import io.github.alalkipgen.autoflow.ui.icons.AfIcon
import io.github.alalkipgen.autoflow.ui.projects.OpenProject
import io.github.alalkipgen.autoflow.ui.theme.AfType
import io.github.alalkipgen.autoflow.ui.theme.AutoFlowColors
import io.github.alalkipgen.autoflow.ui.theme.GlassColors
import kotlinx.coroutines.launch

/**
 * The Export step: the checklist of the three real checks (green rows, or amber with Go to), the
 * options card (the original sound chosen on Voice, whether the Burmese subtitles go in the video — chosen on Style
 *, with Go to Style — and the `.wav` switch), the mix's job card with progress / Cancel, the finished files with Play · Share · Save to Gallery (phone)
 * or Open folder (desktop), and the sticky Make the dubbed video with its reason while a check fails.
 */
@Composable
internal fun ExportStep(model: DubExportModel, open: OpenProject?, doc: SubtitleDoc, go: (DubStep) -> Unit, wide: Boolean = false,
    preview: @Composable () -> Unit = {}) {
    val all by model.state.collectAsState()
    val runs by model.runs.collectAsState()
    val s = all.takeIf { it.dir == open?.dir } ?: DubExportUi()
    val check = remember(open?.project, doc) { model.check(open, doc) }
    // Coverage, from the timelines and each take's AudioCheck (asked here).
    val audio = io.github.alalkipgen.autoflow.ui.quality.LocalAudioChecks.current
    val measured = audio?.measured?.collectAsState()?.value
    val coverage = remember(open?.project, doc, measured) { model.coverage(open, doc) }
    LaunchedEffect(open?.dir, open?.project?.dubbing?.takes, audio, coverage != null) {
        if (audio != null && open != null && coverage != null) audio.requestArtifacts(open.dir, model.coverageTakes(open, doc))
    }
    val spoken = remember(doc) { model.spokenLines(doc) }
    val run = remember(runs, s.runs) { model.current() }
    val tool = open?.project?.dubbing
    // Desktop: the checklist, options and package on the left; the preview and the job / done card on the right.
    val left = @Composable { modifier: Modifier -> Column(modifier.paneScroll(rememberScrollState()).padding(screenPadding).testTag("dub-export"),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (!wide) preview() // Scrolls with the step
            if (check != null) Checklist(check, spoken, go)
            if (coverage != null) CoverageCard(coverage, go)
            // UI clean-up 4: when the picture is copied or made again lives behind the card's ⓘ.
            val optionsTitle = tr(UiText.DUB_STEP_EXPORT)
            TileCard(My.breakSyllables(optionsTitle), CardTile(AfIcons.Fill.SlidersHorizontal, AutoFlowColors.Purple),
                Modifier.testTag("dub-export-options"), action = {
                    GlassInfoButton(optionsTitle, Modifier.testTag("dub-export-info")) { InfoParagraph(tr(UiText.DUB_EXPORT_KEEPS)) }
                }) {
                val original = tool?.original ?: DubOriginal()
                val mute = original.mode == DubOriginal.MUTE
                val remove = original.mode == DubOriginal.REMOVE
                val percent = kotlin.math.round(original.volume * 100).toInt()
                val level = originalLabel(original.mode, percent)
                // Lowered only while the Burmese voice speaks (chosen on Style).
                GlassFact(if (mute) AfIcons.Regular.SpeakerMuted else if (remove) AfIcons.Regular.Eraser else AfIcons.Regular.SpeakerLow,
                    My.breakSyllables(tr(UiText.DUB_ORIGINAL) + ": " + (if (original.ducked) tr(UiText.DUB_EXPORT_DUCKED, "original" to level) else level)),
                    textModifier = Modifier.testTag("dub-export-original"))
                // Remove needs the voice-removal models here before Export (else the original plays lowered).
                if (remove) model.removals?.takeIf { it.models.isNotEmpty() }?.let {
                    io.github.alalkipgen.autoflow.ui.ondevice.VoiceRemovalCard(it, tag = "dub-export-remove-models")
                }
                Divider()
                // The Burmese subtitles (and the boxes) are chosen on Style; here only what was chosen, and the way back there.
                val burn = tool?.burnSubtitles == true
                GlassFact(AfIcons.Regular.Subtitles, My.breakSyllables(tr(if (burn) UiText.DUB_BURN_ON else UiText.DUB_BURN_OFF)),
                    textModifier = Modifier.testTag("dub-export-burn"))
                // The boxes chosen on Style (blur / colour), counted.
                val boxes = tool?.masks.orEmpty().size
                GlassFact(AfIcons.Regular.EyeSlash, My.breakSyllables(if (boxes > 0) tr(UiText.DUB_EXPORT_BOXES, "n" to boxes) else tr(UiText.DUB_EXPORT_NO_BOXES)),
                    textModifier = Modifier.testTag("dub-export-boxes"))
                // The watermark chosen on Style, where and how wide.
                val mark = tool?.watermark
                GlassFact(AfIcons.Regular.Image, My.breakSyllables(if (mark != null) tr(UiText.DUB_EXPORT_WATERMARK, "where" to mark.anchor.uiLabel(),
                    "n" to io.github.alalkipgen.autoflow.core.dubbing.DubMarks.width(mark.widthPercent)) else tr(UiText.DUB_EXPORT_NO_WATERMARK)),
                    textModifier = Modifier.testTag("dub-export-watermark"))
                // The background music chosen on Style, and how loud.
                val music = tool?.music
                GlassFact(AfIcons.Regular.MusicNote, My.breakSyllables(if (music != null) tr(UiText.DUB_EXPORT_MUSIC,
                    "name" to music.name.ifBlank { music.file.substringAfterLast('/') }, "volume" to bgmVolumeLabel(music.volume))
                    else tr(UiText.DUB_EXPORT_NO_MUSIC)), textModifier = Modifier.testTag("dub-export-music"))
                GlassButton(My.breakSyllables(tr(UiText.DUB_GO_TO, "step" to tr(UiText.DUB_STEP_STYLE))), { go(DubStep.STYLE) },
                    Modifier.padding(start = 25.dp).testTag("dub-export-go-style"), icon = DubStep.STYLE.icon,
                    trailingIcon = AfIcons.Regular.ArrowRight, enabled = !s.busy)
                Divider()
                // Original · 1080p · 720p (short side); a size that is not smaller than the video is greyed out.
                open?.let { o -> o.project.subtitles?.video?.let { v -> DubSizeChoice(model, o, v.width, v.height, !s.busy) } }
                Divider()
                GlassSwitchRow(My.breakSyllables(tr(UiText.DUB_SAVE_WAV)), s.wav, { model.setWav(it) }, Modifier.testTag("dub-save-wav"),
                    icon = AfIcons.Regular.FileAudio, enabled = !s.busy)
            }
            s.removeFallback?.takeIf { s.dir == open?.dir }?.let {
                GlassCallout(AfIcons.Fill.Warn, My.breakSyllables(it.text(LocalUiLanguage.current)), AutoFlowColors.Amber,
                    textModifier = Modifier.testTag("dub-export-remove-fallback"))
            }
            if (run != null && !wide) Progress(model, s, run.kind, run.state)
            // This export's choices and script in a render package, to render it elsewhere (the caption style,
            // size included, travels in the project itself).
            RenderPackageCard({ dubPlan(model, open, doc) }, tile = CardTile(AfIcons.Fill.Box, GlassColors.ExportTeal))
            // Shorts cut from the finished dub, so they speak Burmese.
            io.github.alalkipgen.autoflow.ui.export.ShortsExportCard()
            s.notice?.let {
                val tone = if (s.ok) AutoFlowColors.Green else AutoFlowColors.Amber
                GlassCallout(if (s.ok) AfIcons.Fill.CheckCircle else AfIcons.Fill.Warn, My.breakSyllables(it.text(LocalUiLanguage.current)), tone,
                    textModifier = Modifier.testTag("dub-export-notice"))
            }
        } }
    Column(if (wide) Modifier.fillMaxSize() else Modifier.widthIn(max = 900.dp).fillMaxSize()) {
        if (wide) DubPanes({ left(Modifier.fillMaxSize()) }, {
            preview()
            if (run != null) Progress(model, s, run.kind, run.state)
        }, Modifier.weight(1f))
        else left(Modifier.fillMaxWidth().weight(1f))
        val blocked = check != null && !check.ok
        StickyActionBar(StudioAction(My.breakSyllables(tr(UiText.DUB_EXPORT_GO)), { model.start(doc) }, enabled = check?.ok == true && !s.busy,
            tag = "dub-export-go", icon = AfIcons.Regular.Export), glass = true,
            caption = if (blocked) My.breakSyllables(tr(UiText.V3_DUB_EXPORT_REASON)) else null,
            captionIcon = if (blocked) AfIcons.Regular.Warn else null, captionColour = if (blocked) AutoFlowColors.Amber else null,
            captionTag = if (blocked) "dub-export-reason" else null)
    }
}

/**
 * Video size (docs/specs/dubbing.md, Export): Original · W×H, 1080p, 720p as chips (short side, aspect kept); a
 * choice that would not make the video smaller is greyed out. Saved in the project, so a render package keeps it.
 */
@Composable
private fun DubSizeChoice(model: DubExportModel, open: OpenProject, width: Int, height: Int, enabled: Boolean) {
    val chosen = model.videoSize(open).takeIf { io.github.alalkipgen.autoflow.core.dubbing.DubSize.smaller(width, height, it) }
        ?: io.github.alalkipgen.autoflow.core.dubbing.DubSize.ORIGINAL
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        AfText(My.breakSyllables(tr(UiText.DUB_VIDEO_SIZE)), type = AfType.Caption, muted = true)
        WrapRow {
            io.github.alalkipgen.autoflow.core.dubbing.DubSize.CHOICES.forEach { side ->
                val label = if (side == io.github.alalkipgen.autoflow.core.dubbing.DubSize.ORIGINAL)
                    tr(UiText.DUB_SIZE_ORIGINAL, "size" to (if (width > 0 && height > 0) "$width×$height" else "—")) else "${side}p"
                val can = side == io.github.alalkipgen.autoflow.core.dubbing.DubSize.ORIGINAL ||
                    io.github.alalkipgen.autoflow.core.dubbing.DubSize.smaller(width, height, side)
                io.github.alalkipgen.autoflow.ui.recap.RecapChip(My.breakSyllables(label), chosen == side, { if (enabled && can) model.setVideoSize(side) },
                    Modifier.testTag("dub-size-$side"), enabled = enabled && can)
            }
        }
        AfText(My.breakSyllables(model.outSize(open)?.let { (w, h) -> tr(UiText.DUB_SIZE_SMALLER, "size" to "$w×$h") } ?: tr(UiText.DUB_SIZE_KEPT)),
            Modifier.testTag("dub-size-note"), type = AfType.Caption, muted = true)
    }
}

/** The White .08 1 dp line between rows. */
@Composable
private fun Divider() = Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = .08f)))

/**
 * The checklist card: list-checks tile Green when all three pass (Ready to export) or Amber (Before the
 * export:), the k / 3 pill, then one row per check: green check-circle, or amber warning with the reason and Go to.
 */
@Composable
private fun Checklist(check: DubExportCheck, spoken: Int, go: (DubStep) -> Unit) {
    val rows = listOf(
        CheckRow("approval", check.approved, UiText.V3_DUB_CHECK_APPROVED, tr(UiText.DUB_LOCK_NOT_APPROVED), DubStep.SCRIPT),
        CheckRow("voice", check.noVoice.isEmpty(), UiText.V3_DUB_CHECK_VOICED, tr(UiText.DUB_EXPORT_NO_VOICE, "n" to check.noVoice.size), DubStep.VOICE),
        CheckRow("long", check.tooLong.isEmpty(), UiText.V3_DUB_CHECK_FITS, tr(UiText.DUB_SHORTEN_N, "n" to check.tooLong.size), DubStep.VOICE),
    )
    val passed = rows.count { it.ok }
    val tone = if (check.ok) AutoFlowColors.Green else AutoFlowColors.Amber
    val card = @Composable {
        TileCard(My.breakSyllables(tr(if (check.ok) UiText.V3_DUB_READY else UiText.DUB_EXPORT_NOT_READY)), CardTile(AfIcons.Fill.Jobs, tone),
            Modifier.testTag("dub-export-checks"), action = {
                io.github.alalkipgen.autoflow.ui.shots.TonePill(tone, if (check.ok) AfIcons.Fill.CheckCircle else AfIcons.Fill.Warn, "$passed/${rows.size}")
            }) {
            rows.forEachIndexed { i, row ->
                if (i > 0) Divider()
                if (row.ok) Row(Modifier.fillMaxWidth().heightIn(min = 32.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    AfIcon(AfIcons.Fill.CheckCircle, tint = AutoFlowColors.Green, size = 18.dp)
                    AfText(My.breakSyllables(if (row.key == "voice") tr(row.okText, "n" to spoken) else tr(row.okText)),
                        Modifier.weight(1f).testTag("dub-export-check-${row.key}"))
                } else Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth().heightIn(min = 32.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        AfIcon(AfIcons.Fill.Warn, tint = AutoFlowColors.Amber, size = 18.dp)
                        AfText(My.breakSyllables(row.why), Modifier.weight(1f).testTag("dub-export-block-${row.key}"), color = AutoFlowColors.Amber)
                    }
                    GlassButton(My.breakSyllables(tr(UiText.DUB_GO_TO, "step" to tr(row.to.text))), { go(row.to) },
                        Modifier.padding(start = 28.dp).testTag("dub-export-go-${row.key}"), icon = row.to.icon,
                        trailingIcon = AfIcons.Regular.ArrowRight)
                }
            }
        }
    }
    if (check.ok) card() else Box(Modifier.testTag("dub-export-blocks")) { card() }
}

private class CheckRow(val key: String, val ok: Boolean, val okText: UiText, val why: String, val to: DubStep)

/** "3, 7, 12" — the first [max] line numbers, then "…". */
private fun lineList(f: List<io.github.alalkipgen.autoflow.core.dubbing.DubCoverageFinding>, max: Int = 6): String =
    f.map { it.n }.distinct().sorted().let { n -> n.take(max).joinToString(", ") + if (n.size > max) ", …" else "" }

private fun seconds(ms: Long): String = (kotlin.math.round(ms / 100.0) / 10.0).toString()

/**
 * Dub coverage card, under the checklist: green when the dub covers the original, amber with what
 * was found — the original's spoken lines without a dub line (Go to Script), voices running into the next (Go to Voice),
 * and, while the original is ducked, where it comes back up (Go to Style) — with the line numbers. Warn only: Make the
 * dubbed video stays as the checklist says. The caption says how many voices AudioCheck placed.
 */
@Composable
private fun CoverageCard(r: io.github.alalkipgen.autoflow.core.dubbing.DubCoverageReport, go: (DubStep) -> Unit) {
    val rows = listOfNotNull(
        CheckRow("dubbed", r.notDubbed.isEmpty(), UiText.COVERAGE_DUBBED,
            tr(UiText.COVERAGE_NOT_DUBBED, "n" to r.notDubbed.size, "lines" to lineList(r.notDubbed)), DubStep.SCRIPT),
        CheckRow("overlap", r.overlaps.isEmpty(), UiText.COVERAGE_NO_OVERLAP,
            tr(UiText.COVERAGE_OVERLAP, "n" to r.overlaps.size, "s" to seconds(r.overlaps.maxOfOrNull { it.ms } ?: 0), "lines" to lineList(r.overlaps)), DubStep.VOICE),
        r.leaks?.let { leaks -> CheckRow("leak", leaks.isEmpty(), UiText.COVERAGE_NO_LEAK,
            tr(UiText.COVERAGE_LEAK, "n" to leaks.size, "s" to seconds(leaks.sumOf { it.ms }), "lines" to lineList(leaks)), DubStep.STYLE) },
    )
    val passed = rows.count { it.ok }
    val tone = if (r.clean) AutoFlowColors.Green else AutoFlowColors.Amber
    TileCard(My.breakSyllables(tr(UiText.COVERAGE_TITLE)), CardTile(AfIcons.Fill.Wave, tone), Modifier.testTag("dub-coverage"), action = {
        io.github.alalkipgen.autoflow.ui.shots.TonePill(tone, if (r.clean) AfIcons.Fill.CheckCircle else AfIcons.Fill.Warn, "$passed/${rows.size}")
    }) {
        rows.forEachIndexed { i, row ->
            if (i > 0) Divider()
            if (row.ok) Row(Modifier.fillMaxWidth().heightIn(min = 32.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                AfIcon(AfIcons.Fill.CheckCircle, tint = AutoFlowColors.Green, size = 18.dp)
                AfText(My.breakSyllables(tr(row.okText)), Modifier.weight(1f).testTag("dub-coverage-ok-${row.key}"))
            } else Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth().heightIn(min = 32.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    AfIcon(AfIcons.Fill.Warn, tint = AutoFlowColors.Amber, size = 18.dp)
                    AfText(My.breakSyllables(row.why), Modifier.weight(1f).testTag("dub-coverage-warn-${row.key}"), color = AutoFlowColors.Amber)
                }
                GlassButton(My.breakSyllables(tr(UiText.DUB_GO_TO, "step" to tr(row.to.text))), { go(row.to) },
                    Modifier.padding(start = 28.dp).testTag("dub-coverage-go-${row.key}"), icon = row.to.icon,
                    trailingIcon = AfIcons.Regular.ArrowRight)
            }
        }
        Divider()
        AfText(My.breakSyllables(tr(UiText.COVERAGE_MEASURED, "m" to r.measured, "n" to r.voices)), Modifier.testTag("dub-coverage-measured"),
            muted = true, type = AfType.Caption)
    }
}

/** One finished file: 17 dp Muted icon + its name in mono, Muted. */
@Composable
private fun FileFact(icon: ImageVector, text: String, tag: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        AfIcon(icon, Modifier.padding(top = 3.dp), tint = AutoFlowColors.Muted, size = 17.dp)
        Box(Modifier.weight(1f).testTag(tag)) { MonoText(text, 12.5.sp, AutoFlowColors.Muted) }
    }
}

@Composable
private fun Progress(model: DubExportModel, s: DubExportUi, kind: String, state: RenderState) {
    val scope = rememberCoroutineScope()
    val k = s.runs.size
    val last = k == s.total
    when {
        state is RenderState.Done && last -> GlassCard(tint = AutoFlowColors.Green, tintAlpha = .12f, outline = AutoFlowColors.Green.copy(alpha = .45f),
            outlineWidth = 1.dp, gap = 10.dp) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SoftTile(AfIcons.Fill.CheckCircle, AutoFlowColors.Green, size = 30.dp)
                AfText(My.breakSyllables(tr(UiText.DUB_EXPORT_DONE, "path" to state.output.substringAfterLast('/'))),
                    Modifier.weight(1f).padding(top = 4.dp).testTag("dub-export-done"), type = GlassSectionType, weight = FontWeight.Bold)
            }
            s.srt?.let { FileFact(AfIcons.Regular.Subtitles, tr(UiText.DUB_EXPORT_SRT, "path" to it.substringAfterLast('/')), "dub-export-srt") }
            s.voice?.let { FileFact(AfIcons.Regular.FileAudio, tr(UiText.DUB_EXPORT_WAV, "path" to it.substringAfterLast('/')), "dub-export-wav") }
            io.github.alalkipgen.autoflow.ui.quality.MixCheck(s.dir, state.output, "${state.durationMs}|${state.wallMs}", state.loudness?.targetLufs, "dub-export-audio")
            io.github.alalkipgen.autoflow.ui.export.SyncWarning(remember(state.output, state.wallMs) { model.syncWarning(state.output) }, "dub-export-sync")
            val title = tr(UiText.DUB_STEP_EXPORT)
            WrapRow {
                GlassButton(My.breakSyllables(tr(UiText.PLAY)), { model.open() }, Modifier.testTag("dub-export-play"), kind = ButtonKind.Primary,
                    icon = AfIcons.Fill.Play)
                if (model.sharesFiles) {
                    GlassButton(My.breakSyllables(tr(UiText.SHARE)), { model.share(title) }, Modifier.testTag("dub-export-share"), icon = AfIcons.Regular.Share)
                    GlassButton(My.breakSyllables(tr(UiText.SAVE_GALLERY)), { scope.launch { model.saveToGallery() } }, Modifier.testTag("dub-export-gallery"),
                        icon = AfIcons.Regular.DownloadSimple)
                } else GlassButton(My.breakSyllables(tr(UiText.OPEN_FOLDER)), { model.openFolder() }, Modifier.testTag("dub-export-folder"),
                    icon = AfIcons.Regular.FolderOpen)
            }
        }
        // A cancelled export says Cancelled (the job state), not the Cancel button.
        state is RenderState.Failed || state is RenderState.Cancelled -> GlassCallout(AfIcons.Fill.XCircle, My.breakSyllables(tr(UiText.DUB_EXPORT_STOPPED, "k" to k,
            "detail" to ((state as? RenderState.Failed)?.reason?.let { "$it." } ?: tr(UiText.JOB_CANCELLED) + "."))), AutoFlowColors.Failed,
            textModifier = Modifier.testTag("dub-export-stopped"))
        else -> {
            val what = tr(stepText(kind))
            val fraction = (state as? RenderState.Running)?.fraction ?: if (state is RenderState.Done) 1.0 else 0.0
            JobCard(tr(UiText.DUB_STEP_EXPORT), if (state is RenderState.Queued) StudioStatus.QUEUED else StudioStatus.RUNNING,
                tr(UiText.DUB_EXPORT_STEP, "k" to k, "n" to s.total, "what" to what, "percent" to (fraction * 100).toInt()),
                Modifier.testTag("dub-export-job"), progress = fraction.toFloat(), indeterminate = state is RenderState.Queued,
                tile = CardTile(AfIcons.Fill.Export, AutoFlowColors.Purple)) {
                GlassButton(My.breakSyllables(tr(UiText.CANCEL)), model::cancel, Modifier.testTag("dub-export-cancel"), kind = ButtonKind.Danger,
                    icon = AfIcons.Regular.Close)
            }
        }
    }
}

/** A Dubbing package's `render.json` choices now: lines, line length, `.wav` and the doc the export shows. */
internal fun dubPlan(model: DubExportModel?, open: OpenProject?, doc: SubtitleDoc?): RenderPlan {
    val fit = model?.fit(open)
    val wav = model?.state?.value?.takeIf { it.dir == open?.dir }?.wav == true
    return RenderPlan(mode = Mode.DUBBING, lines = fit?.lines, length = fit?.length?.name, wav = wav,
        docVersion = open?.project?.subtitles?.current?.value, doc = doc)
}
