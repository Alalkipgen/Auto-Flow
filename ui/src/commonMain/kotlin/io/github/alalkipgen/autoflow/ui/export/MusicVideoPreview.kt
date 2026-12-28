package io.github.alalkipgen.autoflow.ui.export

import io.github.alalkipgen.autoflow.ui.dubbing.nudge
import io.github.alalkipgen.autoflow.ui.dubbing.setPlace
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.alalkipgen.autoflow.core.subtitles.TimeText
import io.github.alalkipgen.autoflow.media.playback.MoviePhase
import io.github.alalkipgen.autoflow.media.playback.MovieRequest
import io.github.alalkipgen.autoflow.media.render.Clip
import io.github.alalkipgen.autoflow.ui.components.*
import io.github.alalkipgen.autoflow.ui.i18n.*
import io.github.alalkipgen.autoflow.ui.icons.AfIcon
import io.github.alalkipgen.autoflow.ui.icons.AfIcons
import io.github.alalkipgen.autoflow.ui.recap.BigPlay
import io.github.alalkipgen.autoflow.ui.recap.PlayCircle
import io.github.alalkipgen.autoflow.ui.recap.PreviewTrack
import io.github.alalkipgen.autoflow.ui.subtitles.BurnFitChips
import io.github.alalkipgen.autoflow.ui.subtitles.BurnedCaption
import io.github.alalkipgen.autoflow.ui.subtitles.SubtitlePlayer
import io.github.alalkipgen.autoflow.ui.theme.AfType
import io.github.alalkipgen.autoflow.ui.theme.AutoFlowColors
import io.github.alalkipgen.autoflow.ui.theme.GlassColors
import io.github.alalkipgen.autoflow.ui.theme.GlassShapes
import io.github.alalkipgen.autoflow.ui.theme.Tone

/**
 * The Music Video before any render — the render's own graph ([ExportModel.musicPreview]) played on one
 * clock: each shot's accepted clip from its start for the shot's length (muted, the render drops the clips' sound),
 * a pending shot as its "#NN — pending" card, the song from 0:00 and the lyric overlays drawn as they will be burned.
 * Nothing is rendered; transitions, the exact fit of each clip and the encode are the render's.
 *
 * Glass look: one blue-tinted glass card — `monitor-play` tile, the
 * hint folded behind ⓘ; the picture (radius 12, soft shadow) with the time as a glass chip, a pending shot as a dark
 * glass card, the big Play while paused; the glass scrubber with a tick per shot (a tap on a tick goes to that shot);
 * "#n · lyric" + the time; −5 s · Play / Pause · +5 s · Fullscreen. Fullscreen opens as a dialog (the picture moves
 * there; the clock, song and lyrics stay the same). Empty = the dashed box.
 */
@Composable
internal fun MusicVideoPreview(model: ExportModel, captions: MvCaptionsModel? = null, player: SubtitlePlayer) {
    val state by model.state.collectAsState()
    LaunchedEffect(model) { model.refresh() }
    // Lines on screen × line length, saved in the project; the Export render uses the same fit.
    var fit by remember(state.projectDir) { mutableStateOf(model.lyricFit()) }
    // The lyric style and place are saved in the project; the preview redraws the render's own overlays.
    val look by model.lyricLook.collectAsState()
    val project by model.projects.collectAsState()
    val brand by model.brand.collectAsState()
    val markImage = remember(look, state.projectDir) {
        model.watermarkBytes(project)?.let { runCatching { io.github.alalkipgen.autoflow.ui.components.decodeImage(it) }.getOrNull() }
    }
    var showSafe by rememberSaveable { mutableStateOf(false) }
    val preview = remember(state.projectDir, state.shots, state.accepted, state.durationMs, state.songFile, state.font,
        state.lyricShots, state.syncedLines, state.timingOutdated, fit, look, project?.project?.lyricTranslations,
        project?.project?.settings?.captionLangs) { model.musicPreview() } ?: return
    val graph = preview.graph
    var hintOpen by rememberSaveable { mutableStateOf(false) }
    val title = tr(UiText.MV_STYLE_PREVIEW)
    GlassCard(Modifier.testTag("mv-preview-card"), tint = GlassColors.ExportBlue, tintAlpha = GlassColors.TintMvPreview, gap = 10.dp) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SoftTile(AfIcons.Fill.MonitorPlay, GlassColors.ExportBlue, size = 30.dp)
            AfText(My.breakSyllables(title), Modifier.weight(1f), type = GlassSectionType, weight = FontWeight.Bold)
            val fold = tr(if (hintOpen) UiText.V3_EXPANDED else UiText.V3_COLLAPSED)
            GlassIconButton(if (hintOpen) AfIcons.Regular.CaretUp else AfIcons.Regular.Info, title, { hintOpen = !hintOpen },
                Modifier.testTag("mv-preview-hint-toggle").semantics { stateDescription = fold }, size = GlassShapes.IconButtonHeader)
        }
        if (hintOpen) AfText(My.breakSyllables(tr(UiText.MV_PREVIEW_HINT)), Modifier.testTag("mv-preview-hint"), muted = true, size = 12.sp)
        if (graph.clips.isEmpty()) {
            Column(Modifier.fillMaxWidth().glassDashedBox().padding(horizontal = 16.dp, vertical = 18.dp).testTag("mv-preview-empty"),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                AfIcon(AfIcons.Duotone.MonitorPlay, tint = GlassColors.ExportBlue, size = 30.dp)
                AfText(My.breakSyllables(tr(UiText.MV_PREVIEW_EMPTY)), muted = true, type = AfType.Caption,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            }
            return@GlassCard
        }
        val starts = remember(graph) { MusicPreviewClock.starts(graph.clips) }
        val duration = graph.durationMs.coerceAtLeast(1)
        var positionMs by remember(graph) { mutableLongStateOf(0L) }
        var playing by remember(graph) { mutableStateOf(false) }
        var seeks by remember(graph) { mutableIntStateOf(0) }
        var failed by remember(graph) { mutableStateOf(emptySet<String>()) }
        var fullscreen by remember(graph) { mutableStateOf(false) }
        LaunchedEffect(graph, playing) {
            if (!playing) return@LaunchedEffect
            var last = withFrameMillis { it }
            while (playing) {
                val now = withFrameMillis { it }
                positionMs = (positionMs + (now - last)).coerceAtMost(duration)
                last = now
                if (positionMs >= duration) playing = false
            }
        }
        val index = MusicPreviewClock.index(starts, positionMs)
        val clip = graph.clips[index]
        val file = clip.artifact?.let { preview.files[it] }
        val video = file != null && file !in failed
        val aspect = graph.output.width.toFloat() / graph.output.height
        val lyric = graph.overlays.firstOrNull { positionMs >= it.startMs && positionMs < it.endMs }?.text?.replace("\n", " ")?.trim()
        val bar = MvBar(positionMs, duration, playing, index, starts,
            seekTo = { positionMs = it.coerceIn(0, duration); seeks++ },
            toggle = {
                if (!playing && positionMs >= duration) { positionMs = 0; seeks++ }
                playing = !playing
            })
        // The picture lives in one place: the card, or the Fullscreen window (a new player there, same clock).
        val picture: @Composable (Modifier) -> Unit = { modifier ->
            Box(modifier, contentAlignment = Alignment.Center) {
                if (video) key(index, seeks) {
                    // The clip starts where the clock is inside its shot; a scrub or the next shot makes a new one.
                    val from = remember { clip.trimInMs + (positionMs - starts[index]).coerceAtLeast(0) }
                    player(file!!, MovieRequest(from, seeks.toLong(), playing = playing, muted = true), Modifier.fillMaxSize()) {
                        if (it.phase == MoviePhase.FAILED) failed = failed + file
                    }
                } else PendingCard(if (file != null) My.breakSyllables(tr(UiText.SUB_PREVIEW_UNAVAILABLE)) else clip.label.ifBlank { "—" })
                val mark = graph.layers.firstOrNull { it.id == "watermark" }
                if (mark != null && markImage != null) MvWatermark(mark.rect, markImage)
                if (showSafe) SafeAreaGuide(io.github.alalkipgen.autoflow.media.render.SafeArea.of(graph.output))
                BurnedCaption(graph.overlays, positionMs, graph.output.width, graph.output.height, "mv-preview-lyric", all = true,
                    onNudge = if (io.github.alalkipgen.autoflow.ui.dubbing.CaptionPlaceEdit.tool == "mv") { dx, dy -> model.nudge(dx, dy) } else null)
                if (!playing && video && io.github.alalkipgen.autoflow.ui.dubbing.CaptionPlaceEdit.tool != "mv")
                    Box(Modifier.testTag("mv-preview-big-play")) { BigPlay(bar.toggle) }
            }
        }
        val viewport = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp().value }.takeIf { it > 0f } ?: 600f
        BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            val width = minOf(maxWidth.value, viewport * (if (aspect > 1f) .45f else .55f) * aspect)
            val shape = RoundedCornerShape(12.dp)
            Box(Modifier.width(width.dp).aspectRatio(aspect).shadow(6.dp, shape).clip(shape).background(Color.Black)
                .border(1.dp, GlassColors.MvFrameEdge, shape).testTag("mv-preview-video"), contentAlignment = Alignment.Center) {
                if (!fullscreen) picture(Modifier.fillMaxSize())
                AfText("#${index + 1} · ${TimeText.show(positionMs)} / ${TimeText.show(duration)}", Modifier.align(Alignment.TopStart).padding(8.dp)
                    .clip(RoundedCornerShape(8.dp)).background(GlassColors.MvTimeChip).padding(horizontal = 8.dp, vertical = 3.dp)
                    .testTag("mv-preview-time"), mono = true, size = 11.5.sp, color = Color.White, weight = FontWeight.Bold)
            }
        }
        // The song's volume and fades as the export mixes them (the preview cannot go above 100 %).
        val sound = graph.audio
        val gain = (sound?.volume?.toFloat() ?: 1f) * MusicPreviewClock.fade(positionMs, duration, sound?.fadeInMs ?: 0, sound?.fadeOutMs ?: 0)
        preview.song?.let { song -> key(song) { PreviewTrack(song, positionMs, playing, 1f, gain.coerceIn(0f, 1f), loop = false) } }
        Scrubber(bar)
        ShotLine(bar, lyric)
        Controls(bar, Modifier.padding(horizontal = 4.dp)) {
            GlassIconButton(AfIcons.Regular.CornersOut, tr(UiText.PREVIEW_FULLSCREEN), { fullscreen = true },
                Modifier.testTag("mv-preview-fullscreen"), size = GlassShapes.IconButtonHeader)
        }
        Column(Modifier.fillMaxWidth().testTag("mv-lyric-fit"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            BurnFitChips(fit, { model.setLyricFit(it); fit = model.lyricFit() }, "mv-lyric-fit", glass = true)
        }
        MvLyricStyle(model, look, state.projectDir, showSafe) { showSafe = it }
        captions?.let { MvCaptionLangs(it, project) }
        MvCards(model, look, state.projectDir, state.syncedLines > 0)
        MvSongSound(model, look, state.projectDir)
        // The Dubbing Brand Kit and Watermark cards, saved in this project's settings.
        project?.let { o ->
            val said = brand.takeIf { it.dir == o.dir } ?: MvBrandUi()
            io.github.alalkipgen.autoflow.ui.dubbing.DubBrandKitCard(model, o, true, said.kitNotice, said.kitOk, tag = "mv",
                hint = UiText.MV_KIT_HINT, none = UiText.MV_KIT_NONE)
            io.github.alalkipgen.autoflow.ui.dubbing.DubWatermarkCard(model, o, true, said.markNotice, said.markOk, tag = "mv",
                hint = UiText.MV_WATERMARK_HINT)
        }
        if (fullscreen) MvFullscreen(bar, aspect, picture) { fullscreen = false }
    }
}

/** The watermark where the export draws it — the rect's top-left, its width, the image's own aspect. */
@Composable
private fun BoxScope.MvWatermark(rect: List<Float>, image: androidx.compose.ui.graphics.ImageBitmap) {
    BoxWithConstraints(Modifier.matchParentSize().testTag("mv-preview-watermark")) {
        val (x, y, w, h) = rect
        androidx.compose.foundation.Image(image, null, Modifier.offset(maxWidth * x, maxHeight * y).size(maxWidth * w, maxHeight * h),
            alpha = io.github.alalkipgen.autoflow.core.dubbing.DubMarks.OPACITY, contentScale = androidx.compose.ui.layout.ContentScale.FillBounds)
    }
}

/**
 * The lyric style in a collapsed box — the Recap / Dubbing caption look and size (the same options and
 * saved style), Bottom / Middle / Top, and the safe-area guide. Every change is saved and drawn on the preview at once.
 */
@Composable
private fun MvLyricStyle(model: ExportModel, look: Int, projectKey: String?, showSafe: Boolean, onSafe: (Boolean) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    val style = remember(look, projectKey) { model.currentStyle() }
    val position = remember(look, projectKey) { model.lyricPosition() }
    GlassCollapsible(tr(UiText.MV_LYRIC_STYLE), open, { open = !open }, Modifier.testTag("mv-lyric-style")) {
        io.github.alalkipgen.autoflow.ui.dubbing.DubCaptionLook(model, style, true, projectKey, tag = "mv")
        io.github.alalkipgen.autoflow.ui.dubbing.DubCaptionSize(model, style, true, projectKey, tag = "mv")
        io.github.alalkipgen.autoflow.ui.dubbing.DubOptionLabel(tr(UiText.POSITION))
        WrapRow {
            listOf(io.github.alalkipgen.autoflow.core.model.LyricPosition.BOTTOM to UiText.MV_LYRIC_BOTTOM,
                io.github.alalkipgen.autoflow.core.model.LyricPosition.MIDDLE to UiText.MV_LYRIC_MIDDLE,
                io.github.alalkipgen.autoflow.core.model.LyricPosition.TOP to UiText.MV_LYRIC_TOP).forEach { (p, label) ->
                io.github.alalkipgen.autoflow.ui.dubbing.DubOptionChip(tr(label), position == p, { model.setLyricPosition(p) }, "mv-lyric-pos-${p.name}", true)
            }
        }
        // The lyric position above is the anchor; the nudges and drag move the lyrics from it.
        io.github.alalkipgen.autoflow.ui.dubbing.CaptionPlaceControls((style.place ?: io.github.alalkipgen.autoflow.core.recap.CaptionPlace.DEFAULT).copy(anchor = position),
            { model.setPlace(it.copy(anchor = io.github.alalkipgen.autoflow.core.model.LyricPosition.BOTTOM)) }, true, "mv", anchors = false)
        // UI clean-up 4: the rule lives behind ⓘ at the end of its switch row.
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            GlassSwitchRow(My.breakSyllables(tr(UiText.MV_SAFE_AREA)), showSafe, onSafe, Modifier.weight(1f).testTag("mv-safe-area-toggle"))
            GlassInfoButton(tr(UiText.MV_SAFE_AREA), Modifier.testTag("mv-safe-area-info")) { InfoParagraph(tr(UiText.MV_SAFE_AREA_HINT)) }
        }
    }
}

/**
 * The song in a collapsed box — fade in, fade out (Off / 1 / 2 / 3 s), volume (50–150 %) and a
 * dissolve at section changes that keeps every shot on its song time. Saved at once; the preview plays it so.
 */
@Composable
private fun MvSongSound(model: ExportModel, look: Int, projectKey: String?) {
    var open by rememberSaveable { mutableStateOf(false) }
    val s = remember(look, projectKey) { model.songSound() }
    GlassCollapsible(tr(UiText.MV_SONG_SOUND), open, { open = !open }, Modifier.testTag("mv-song-sound")) {
        val fades = listOf(0, 1_000, 2_000, 3_000)
        val off = tr(UiText.MV_FADE_OFF)
        fun label(ms: Int) = if (ms == 0) off else "${ms / 1000} s"
        io.github.alalkipgen.autoflow.ui.dubbing.DubOptionLabel(tr(UiText.MV_FADE_IN))
        WrapRow { fades.forEach { ms -> io.github.alalkipgen.autoflow.ui.dubbing.DubOptionChip(label(ms), s.songFadeInMs == ms, { model.setSongFadeIn(ms) }, "mv-fade-in-$ms", true) } }
        io.github.alalkipgen.autoflow.ui.dubbing.DubOptionLabel(tr(UiText.MV_FADE_OUT))
        WrapRow { fades.forEach { ms -> io.github.alalkipgen.autoflow.ui.dubbing.DubOptionChip(label(ms), s.songFadeOutMs == ms, { model.setSongFadeOut(ms) }, "mv-fade-out-$ms", true) } }
        io.github.alalkipgen.autoflow.ui.dubbing.DubOptionLabel(tr(UiText.MV_SONG_VOLUME))
        WrapRow {
            listOf(50, 75, 100, 125, 150).forEach { pc ->
                io.github.alalkipgen.autoflow.ui.dubbing.DubOptionChip("$pc %", kotlin.math.round(s.songVolume * 100).toInt() == pc,
                    { model.setSongVolume(pc / 100.0) }, "mv-volume-$pc", true)
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            GlassSwitchRow(My.breakSyllables(tr(UiText.MV_SECTION_DISSOLVE)), s.sectionDissolve, { model.setSectionDissolve(it) },
                Modifier.weight(1f).testTag("mv-dissolve"))
            GlassInfoButton(tr(UiText.MV_SECTION_DISSOLVE), Modifier.testTag("mv-dissolve-info")) { InfoParagraph(tr(UiText.MV_SECTION_DISSOLVE_HINT)) }
        }
    }
}

/**
 * The title card and end card (plain text, saved with Save; empty = none) and line karaoke (only with
 * synced timings — the next line waits dimmed under the sung one). The preview and the export draw them the same.
 */
@Composable
private fun MvCards(model: ExportModel, look: Int, projectKey: String?, synced: Boolean) {
    var open by rememberSaveable { mutableStateOf(false) }
    val s = remember(look, projectKey) { model.songSound() }
    var title by remember(look, projectKey) { mutableStateOf(s.titleCard) }
    var end by remember(look, projectKey) { mutableStateOf(s.endCard) }
    GlassCollapsible(tr(UiText.MV_CARDS), open, { open = !open }, Modifier.testTag("mv-cards")) {
        io.github.alalkipgen.autoflow.ui.dubbing.DubOptionLabel(tr(UiText.MV_TITLE_CARD))
        AfTextField(title, { title = it }, tr(UiText.MV_TITLE_CARD), Modifier.fillMaxWidth().testTag("mv-title-card"), mono = false, glass = true)
        io.github.alalkipgen.autoflow.ui.dubbing.DubOptionLabel(tr(UiText.MV_END_CARD))
        AfTextField(end, { end = it }, tr(UiText.MV_END_CARD), Modifier.fillMaxWidth().testTag("mv-end-card"), mono = false, glass = true)
        // UI clean-up 4: one ⓘ for the box (where the cards show, how karaoke looks); "needs timing" stays on screen.
        WrapRow {
            GlassButton(tr(UiText.SAVE), { model.setCards(title, end) }, Modifier.testTag("mv-cards-save"), small = true,
                enabled = title.trim() != s.titleCard || end.trim() != s.endCard)
            GlassInfoButton(tr(UiText.MV_CARDS), Modifier.testTag("mv-cards-info")) {
                InfoParagraph(tr(UiText.MV_CARDS_HINT), tr(UiText.MV_TITLE_CARD))
                InfoParagraph(tr(UiText.MV_KARAOKE_HINT), tr(UiText.MV_KARAOKE))
            }
        }
        GlassSwitchRow(My.breakSyllables(tr(UiText.MV_KARAOKE)), s.karaoke && synced, { model.setKaraoke(it) },
            Modifier.testTag("mv-karaoke"), enabled = synced)
        // Word karaoke: the sung lyrics only (hidden while a translation shows).
        if (s.captionLangs == io.github.alalkipgen.autoflow.core.lyrics.CaptionLangs.ORIGINAL)
            io.github.alalkipgen.autoflow.ui.dubbing.WordKaraokeSwitch(s.wordKaraoke && synced, { model.setWordKaraoke(it) }, "mv", enabled = synced)
        if (!synced) AfText(My.breakSyllables(tr(UiText.MV_KARAOKE_NEEDS_TIMING)), muted = true, size = 12.sp)
    }
}

/** The safe area drawn on the picture (a thin dashed-look frame); lyrics are always placed inside it. */
@Composable
private fun BoxScope.SafeAreaGuide(insets: io.github.alalkipgen.autoflow.media.render.SafeArea.Insets) {
    BoxWithConstraints(Modifier.matchParentSize()) {
        Box(Modifier.padding(start = maxWidth * insets.side, end = maxWidth * insets.side, top = maxHeight * insets.top,
            bottom = maxHeight * insets.bottom).fillMaxSize().border(1.dp, Color.White.copy(alpha = .55f), RoundedCornerShape(4.dp))
            .testTag("mv-safe-area"))
    }
}

/** One recomposition's clock for the card and Fullscreen: position, length, play state, the current shot, the shot starts. */
private class MvBar(val positionMs: Long, val durationMs: Long, val playing: Boolean, val index: Int, val starts: List<Long>,
    val seekTo: (Long) -> Unit, val toggle: () -> Unit) {
    val ticks: List<Float> get() = starts.map { it.toFloat() / durationMs }
}

/** A shot with no accepted video (or one that cannot play): a dark glass card centred (Duotone `film-slate` = AfIcons `Film`, + its label). */
@Composable
private fun PendingCard(label: String) {
    Box(Modifier.fillMaxSize().background(Brush.radialGradient(listOf(GlassColors.MvPendingGlow, GlassColors.MvPendingDeep))),
        contentAlignment = Alignment.Center) {
        val shape = RoundedCornerShape(12.dp)
        // Above the centre, so a two-line lyric burned at the bottom stays clear of it.
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 40.dp).clip(shape).background(GlassColors.MvPendingFill).border(1.dp, GlassColors.MvPendingBorder, shape)
            .padding(horizontal = 16.dp, vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            AfIcon(AfIcons.Duotone.Film, tint = AutoFlowColors.Purple, size = 24.dp)
            AfText(label, Modifier.testTag("mv-preview-card-label"), color = Color.White, size = 13.sp, weight = FontWeight.Bold,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        }
    }
}

/**
 * The glass scrubber with one tick per shot; a tap within 12 dp of a tick goes to that shot's start, a drag scrubs as
 * before. Each tick is also a "#n" button for TalkBack / tests (`mv-preview-tick-<n>`), with no pointer input of its own.
 */
@Composable
private fun Scrubber(bar: MvBar, modifier: Modifier = Modifier) {
    var trackPx by remember { mutableIntStateOf(0) }
    val near = with(LocalDensity.current) { 12.dp.toPx() }
    val ticks = bar.ticks
    Box(modifier.fillMaxWidth().onSizeChanged { trackPx = it.width }) {
        AfScrubber(bar.positionMs.toFloat() / bar.durationMs, tr(UiText.SUB_PLAYHEAD), { bar.seekTo((it * bar.durationMs).toLong()) },
            Modifier.fillMaxWidth().touchOverflow(horizontal = 12.dp, vertical = 4.dp).testTag("mv-preview-scrubber"), glass = true, ticks = ticks,
            onTap = { f ->
                // touchOverflow widens the scrubber 12 dp past each side, so its track spans this box edge to edge.
                val track = trackPx.coerceAtLeast(1).toFloat()
                val hit = ticks.indices.minByOrNull { kotlin.math.abs(ticks[it] - f) }?.takeIf { kotlin.math.abs(ticks[it] - f) * track <= near }
                bar.seekTo(if (hit != null) bar.starts[hit] else (f * bar.durationMs).toLong())
            })
        TickTargets(bar)
    }
}

/** Zero-input nodes over the ticks (the track spans the box: the scrubber's 12 dp insets sit in its touch overflow). */
@Composable
private fun BoxScope.TickTargets(bar: MvBar) {
    Layout({
        bar.starts.forEachIndexed { i, start ->
            val label = "#${i + 1} · ${TimeText.show(start)}"
            Box(Modifier.size(24.dp, 48.dp).testTag("mv-preview-tick-${i + 1}").semantics {
                role = Role.Button
                contentDescription = label
                onClick(label) { bar.seekTo(start); true }
            })
        }
    }, Modifier.matchParentSize()) { measurables, constraints ->
        val track = constraints.maxWidth.coerceAtLeast(1)
        val placeables = measurables.map { it.measure(Constraints()) }
        layout(constraints.maxWidth, constraints.maxHeight) {
            placeables.forEachIndexed { i, p ->
                val x = (bar.ticks[i] * track).toInt() - p.width / 2
                p.place(x.coerceIn(0, (constraints.maxWidth - p.width).coerceAtLeast(0)), (constraints.maxHeight - p.height) / 2)
            }
        }
    }
}

/** "#n · lyric" (the line burned now, if any) left, the mono time right; the time goes under a long line (never a cut word). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ShotLine(bar: MvBar, lyric: String?) {
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalArrangement = Arrangement.spacedBy(4.dp),
        itemVerticalAlignment = Alignment.CenterVertically) {
        AfText(My.breakSyllables("#${bar.index + 1}" + (lyric?.takeIf { it.isNotBlank() }?.let { " · $it" } ?: "")),
            Modifier.padding(end = 8.dp).testTag("mv-preview-shot"), size = 12.5.sp, weight = FontWeight.Bold)
        TimeLine(bar)
    }
}

@Composable
private fun TimeLine(bar: MvBar, modifier: Modifier = Modifier) =
    AfText("${TimeText.show(bar.positionMs)} / ${TimeText.show(bar.durationMs)}", modifier, mono = true, size = 12.sp, color = AutoFlowColors.Muted)

/** −5 s · Play / Pause (48 dp primary circle) · +5 s · [middle] (Fullscreen landscape: scrubber, time, chip) · [last]. */
@Composable
private fun Controls(bar: MvBar, modifier: Modifier = Modifier, middle: (@Composable RowScope.() -> Unit)? = null, last: @Composable () -> Unit) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        GlassIconButton(AfIcons.Regular.ClockCounterClockwise, tr(UiText.BACK_FIVE_SECONDS), { bar.seekTo(bar.positionMs - 5_000) },
            Modifier.testTag("mv-preview-back"), size = GlassShapes.IconButtonHeader)
        PlayCircle(bar.playing, bar.toggle, "mv-preview-play", tr(if (bar.playing) UiText.SUB_PAUSE else UiText.SUB_PLAY))
        GlassIconButton(AfIcons.Regular.ClockClockwise, tr(UiText.FORWARD_FIVE_SECONDS), { bar.seekTo(bar.positionMs + 5_000) },
            Modifier.testTag("mv-preview-forward"), size = GlassShapes.IconButtonHeader)
        if (middle != null) middle() else Spacer(Modifier.weight(1f))
        last()
    }
}

/**
 * Fullscreen: black, the picture centred, nothing over it but the burned lyric.
 * Portrait = picture · scrubber · time + "#n" chip · controls with exit; landscape = the picture fills the height above
 * one bar (controls, scrubber, time, chip, exit).
 */
@Composable
private fun MvFullscreen(bar: MvBar, aspect: Float, picture: @Composable (Modifier) -> Unit, onExit: () -> Unit) {
    Dialog(onDismissRequest = onExit, properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false)) {
        val exit: @Composable () -> Unit = {
            GlassIconButton(AfIcons.Regular.CornersIn, tr(UiText.PREVIEW_EXIT_FULLSCREEN), onExit, Modifier.testTag("mv-preview-fullscreen-exit"),
                size = GlassShapes.IconButtonHeader, selected = true)
        }
        val chip: @Composable () -> Unit = { ToneChip("#${bar.index + 1}", Tone.Primary, Modifier.testTag("mv-preview-fullscreen-shot")) }
        BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black).testTag("mv-preview-fullscreen-window")) {
            val high = maxHeight
            val frame = Modifier.clip(RoundedCornerShape(12.dp)).background(Color.Black)
            if (maxWidth > maxHeight) Column(Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    picture(frame.fillMaxHeight().aspectRatio(aspect, matchHeightConstraintsFirst = true))
                }
                Spacer(Modifier.height(6.dp))
                Controls(bar, Modifier.padding(horizontal = 4.dp), middle = {
                    Scrubber(bar, Modifier.weight(1f))
                    TimeLine(bar)
                    chip()
                }, last = exit)
                Spacer(Modifier.height(4.dp))
            } else Column(Modifier.fillMaxSize().padding(8.dp), verticalArrangement = Arrangement.Center) {
                val cap = (high - 200.dp).coerceAtLeast(120.dp)
                Box(Modifier.fillMaxWidth().heightIn(max = cap), contentAlignment = Alignment.Center) {
                    picture(frame.fillMaxWidth().aspectRatio(aspect))
                }
                Spacer(Modifier.height(6.dp))
                Scrubber(bar)
                @OptIn(ExperimentalLayoutApi::class)
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalArrangement = Arrangement.spacedBy(6.dp),
                    itemVerticalAlignment = Alignment.CenterVertically) {
                    TimeLine(bar, Modifier.padding(end = 8.dp))
                    chip()
                }
                Spacer(Modifier.height(10.dp))
                Controls(bar, Modifier.padding(horizontal = 4.dp), last = exit)
            }
        }
    }
}

/** Shots are joined with cuts only, so each clip starts where the one before it ends. */
internal object MusicPreviewClock {
    /** Each clip's start on the output clock: a crossfade (section dissolve) starts the clip that much earlier. */
    fun starts(clips: List<Clip>): List<Long> =
        clips.indices.runningFold(0L) { at, k -> at + clips[k].durationMs - (clips.getOrNull(k + 1)?.crossfadeMs ?: 0L) }.dropLast(1)

    /** The song's fade in / out gain (0–1) at [positionMs] of a [durationMs] video, as FFmpeg's linear `afade`. */
    fun fade(positionMs: Long, durationMs: Long, inMs: Int, outMs: Int): Float {
        val a = if (inMs > 0) (positionMs.toFloat() / inMs).coerceIn(0f, 1f) else 1f
        val b = if (outMs > 0) ((durationMs - positionMs).toFloat() / outMs).coerceIn(0f, 1f) else 1f
        return minOf(a, b)
    }
    fun index(starts: List<Long>, positionMs: Long): Int = starts.indexOfLast { it <= positionMs }.coerceAtLeast(0)
}
