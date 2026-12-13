package io.github.alalkipgen.autoflow.ui.home

import androidx.compose.foundation.layout.*
import androidx.compose.ui.unit.sp
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import io.github.alalkipgen.autoflow.ui.icons.AfIcon
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.DpSize
import io.github.alalkipgen.autoflow.core.model.Mode
import io.github.alalkipgen.autoflow.core.recap.RecapStyle
import io.github.alalkipgen.autoflow.ui.components.*
import io.github.alalkipgen.autoflow.ui.i18n.*
import io.github.alalkipgen.autoflow.ui.icons.AfIcons
import io.github.alalkipgen.autoflow.ui.icons.afTooltip
import io.github.alalkipgen.autoflow.ui.jobs.*
import io.github.alalkipgen.autoflow.ui.media.MediaThumbnails
import io.github.alalkipgen.autoflow.ui.projects.ProjectEntry
import io.github.alalkipgen.autoflow.ui.recap.TargetLengthPicker
import io.github.alalkipgen.autoflow.ui.theme.*

/** Transient wizard state only; the existing Quick Recap engine owns creation and approval. */
private enum class WizardStep { IDLE, LENGTH, STYLE, CONFIRM }

/**
 * Home (DESIGN.md): header, the Quick Recap hero, Continue (the latest project with its
 * thumbnail), Create tiles, quick tools and running jobs. Home never estimates progress: the bar shows only accepted /
 * total shots. [thumbSource] reads a project's recorded source (read-only, off the main thread) for its thumbnail; the
 * frame itself comes from the app cache ([io.github.alalkipgen.autoflow.ui.media.LocalMediaThumbnails]). Jobs uses
 * the identical projection. No background of its own: the shell's ambient shows through.
 */
@Composable
fun HomeScreen(
    onNewRecap: () -> Unit = {},
    onNewMusicVideo: () -> Unit = {},
    onQuickRecapStart: (targetMs: Long, style: RecapStyle) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier,
    onOpenSettings: () -> Unit = {},
    /** The AI warning (no key, [providerWarning]); null = AI is ready and Home shows no AI line. */
    aiWarning: String? = null,
    notice: String? = null,
    /** A newer version; [onOpenUpdate] updates (Android) or opens the Download Page, [onDismissUpdate] = Later for that version. */
    update: io.github.alalkipgen.autoflow.ui.settings.UpdateNotice? = null,
    /** Under the notice: One-tap update's progress or failure, else the release's What's new; null = nothing. */
    updateLine: String? = null,
    onOpenUpdate: () -> Unit = {},
    onDismissUpdate: () -> Unit = {},
    recent: List<ProjectEntry> = emptyList(),
    onOpenProject: (dir: String) -> Unit = {},
    jobs: List<JobRow> = rememberJobRows(),
    onViewJobs: () -> Unit = {},
    continueStep: String? = null,
    continueProjectPath: String? = null,
    backHandler: @Composable (Boolean, () -> Unit) -> Unit = { _, _ -> },
    jobActions: io.github.alalkipgen.autoflow.ui.jobs.JobsActions? = null,
    /** Opens the picker for a new Subtitles project; null = no tile (Home shows working tools only). */
    onNewSubtitles: (() -> Unit)? = null,
    /** Opens the Voice & Audio chooser; null = no tile. */
    onNewVoice: (() -> Unit)? = null,
    /** Opens the picker for a new Dubbing project; null = no tile. */
    onNewDubbing: (() -> Unit)? = null,
    /** "All" + `caret-right` beside Continue. */
    onOpenProjects: () -> Unit = {},
    /** A project's thumbnail source by folder; null = placeholders only. */
    thumbSource: (suspend (dir: String) -> MediaThumbnails.Source?)? = null,
    /**
     * Quick Recap with "Watch the video" picked — offered on the Style step while this is set (no flag
     * any more; off until the user picks it).
     */
    onQuickRecapWatchStart: ((targetMs: Long, style: RecapStyle) -> Unit)? = null,
    /** Quick Subtitles — pick a video, one Quick card; null = not offered here (it cannot run end to end). */
    onQuickSubtitles: (() -> Unit)? = null,
    /** Quick Dub — the same with the voices and the dubbed video; null = not offered here. */
    onQuickDub: (() -> Unit)? = null,
) {
    val watchStart = onQuickRecapWatchStart
    BoxWithConstraints(modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        // Desktop Home (DESIGN.md): from AfDesktop.HomeWide the hero shares its row with the Jobs column, Continue shows up
        // to 4 cards and the tiles form one row; below it the phone column (centred ≤ 720 dp).
        val wide = maxWidth >= AfDesktop.HomeWide
        val running = jobs.filter { it.running }
        val jobCard: @Composable (Int, JobRow) -> Unit = { i, row ->
            JobItemCard(row, thumbSource, Modifier.testTag("home-job-$i")) {
                if (row.canCancel && jobActions?.canCancel(row) == true) {
                    GlassButton(tr(UiText.CANCEL), { jobActions.cancel(row) }, Modifier.testTag("home-job-cancel-$i"), kind = ButtonKind.Danger, small = true)
                }
            }
        }
        GlassScrollColumn(Modifier.widthIn(max = if (wide) AfDesktop.HomeMax else AfSize.ContentMax).fillMaxSize().testTag("home-scroll"),
            PaddingValues(screenPadding), Arrangement.spacedBy(if (wide) AfDesktop.PaneGap else GlassShapes.SectionGap)) {
            HomeHeader(onOpenSettings)
            // No provider line while AI is ready; otherwise one warning button that opens Settings.
            aiWarning?.let {
                GlassButton(My.breakSyllables(it), onOpenSettings, Modifier.testTag("home-ai-warning"), icon = AfIcons.Regular.Warn,
                    small = true, trailingIcon = AfIcons.Regular.CaretRight, accent = AutoFlowColors.WarningText)
            }
            notice?.let { AfText(My.breakSyllables(it), color = AutoFlowColors.Failed) }
            update?.let { u ->
                io.github.alalkipgen.autoflow.ui.components.WrapRow(spacing = 8.dp) {
                    GlassButton(My.breakSyllables(tr(UiText.UPDATE_AVAILABLE, "version" to u.version)), onOpenUpdate, Modifier.testTag("home-update"),
                        icon = AfIcons.Regular.DownloadSimple, small = true, trailingIcon = AfIcons.Regular.ArrowSquareOut)
                    GlassButton(tr(UiText.UPDATE_LATER), onDismissUpdate, Modifier.testTag("home-update-later"), small = true)
                }
                updateLine?.let { AfText(My.breakSyllables(it), Modifier.testTag("home-update-line"), muted = true) }
            }
            if (wide && running.isNotEmpty()) HeroRow({ QuickRecapWizardCard(onQuickRecapStart, onNewRecap, backHandler, wide = true, watchStart = watchStart) }) {
                HomeSection(tr(UiText.JOB_RUNNING), Modifier.testTag("home-running"), { SeeAll(onViewJobs, "home-view-jobs") }) {
                    running.take(AfDesktop.HomeJobs).forEachIndexed { i, row -> jobCard(i, row) }
                }
            // Phone and desktop: the hero spans the column, edge to edge with Continue and Create.
            } else QuickRecapWizardCard(onQuickRecapStart, onNewRecap, backHandler, wide, watchStart = watchStart)
            if (onQuickSubtitles != null || onQuickDub != null) QuickToolsCard(onQuickSubtitles, onQuickDub)
            val latest = recent.maxByOrNull { it.lastOpenedAt }
            if (latest == null) AfText(My.breakSyllables(tr(UiText.HOME_EMPTY)), muted = true)
            else HomeSection(tr(UiText.V3_CONTINUE), Modifier.testTag("home-continue"), { SeeAll(onOpenProjects, "home-all-projects") }) {
                val step = continueStep.takeIf { latest.path == continueProjectPath }
                if (wide) ContinueRow(recent.sortedByDescending { it.lastOpenedAt }, step, onOpenProject, thumbSource)
                else ContinueCard(latest, step, onOpenProject, thumbSource)
            }
            val recap: Tile = { m, stacked -> HomeTile(Mode.MOVIE_RECAP, tr(UiText.MOVIE_RECAP),
                tr(UiText.HOME_RECAP_CAPTION), onNewRecap, m.testTag("home-new-recap"), stacked) }
            val mv: Tile = { m, stacked -> HomeTile(Mode.MUSIC_VIDEO, tr(UiText.MUSIC_VIDEO),
                tr(UiText.HOME_MV_CAPTION), onNewMusicVideo, m.testTag("home-new-mv"), stacked) }
            val dub: Tile? = onNewDubbing?.let { go -> { m, stacked -> HomeTile(Mode.DUBBING, tr(UiText.V3_DUBBING),
                tr(UiText.HOME_DUB_CAPTION), go, m.testTag("home-dubbing"), stacked) } }
            val voice: Tile? = onNewVoice?.let { go -> { m, stacked -> HomeTile(Mode.VOICE_AUDIO, tr(UiText.V3_VOICE_AUDIO),
                tr(UiText.HOME_VOICE_CAPTION), go, m.testTag("home-voice-tool"), stacked) } }
            val subs: Tile? = onNewSubtitles?.let { go -> { m, stacked -> HomeTile(Mode.SUBTITLES, tr(UiText.V3_SUBTITLES),
                tr(UiText.HOME_SUBS_CAPTION), go, m.testTag("home-subtitles-tool"), stacked) } }
            // Home shows working tools only — a tool that cannot run here has no tile (no Planned
            // placeholder), and the phone's Quick tools heading goes with its last tile.
            val create = listOfNotNull(recap, mv, dub)
            val quick = listOfNotNull(voice, subs)
            if (wide) HomeSection(tr(UiText.CREATE)) { TileGrid(5, create + quick) }
            else {
                HomeSection(tr(UiText.CREATE)) { TileGrid(3, create) }
                if (quick.isNotEmpty()) HomeSection(tr(UiText.V3_QUICK_TOOLS), Modifier.testTag("home-quick-tools-tiles")) { TileGrid(2, quick) }
            }
            if (!wide && running.isNotEmpty()) HomeSection(tr(UiText.JOB_RUNNING), Modifier.testTag("home-running"),
                { SeeAll(onViewJobs, "home-view-jobs") }) {
                running.forEachIndexed { i, row -> jobCard(i, row) }
            }
        }
    }
}


private typealias Tile = @Composable (Modifier, stacked: Boolean) -> Unit

/**
 * Desktop top row: the Jobs column ([AfDesktop.DetailPane], at most half the row) on the right, the hero takes the rest and
 * is at least as tall (its content centred), so the two panes end on one line.
 */
@Composable
private fun HeroRow(hero: @Composable () -> Unit, side: @Composable () -> Unit) {
    Layout({ Box(propagateMinConstraints = true) { hero() }; Box { side() } }) { (heroPart, sidePart), c ->
        val gap = AfDesktop.PaneGap.roundToPx()
        val sideWidth = AfDesktop.DetailPane.roundToPx().coerceAtMost((c.maxWidth - gap) / 2).coerceAtLeast(0)
        val sidePlaced = sidePart.measure(Constraints.fixedWidth(sideWidth))
        val heroWidth = (c.maxWidth - sideWidth - gap).coerceAtLeast(0)
        val heroPlaced = heroPart.measure(Constraints(heroWidth, heroWidth, sidePlaced.height, Constraints.Infinity))
        layout(c.maxWidth, maxOf(heroPlaced.height, sidePlaced.height)) {
            heroPlaced.place(0, 0); sidePlaced.place(heroWidth + gap, 0)
        }
    }
}

/** 44 dp filled spark tile, "Auto Flow" and the 40 dp glass gear (Settings); no greeting line. */
@Composable
private fun HomeHeader(onOpenSettings: () -> Unit) {
    Row(Modifier.fillMaxWidth().testTag("home-header"), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(AfSpace.M)) {
        FilledTile(AfIcons.Fill.Spark, AutoFlowColors.PrimaryFill, size = AfSize.Tile)
        AfText(tr(UiText.V3_APP_NAME), Modifier.weight(1f), type = AfType.ScreenTitle)
        GlassIconButton(AfIcons.Regular.Gear, tr(UiText.SETTINGS_TITLE), onOpenSettings, Modifier.testTag("home-settings"),
            size = GlassShapes.IconButtonHeader)
    }
}

/** A section title (14 sp bold, with an optional "All" + `caret-right`) over its cards, 8 dp apart. */
@Composable
private fun HomeSection(title: String, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(GlassShapes.InSection)) {
        GlassSectionHeader(title, action = action)
        content()
    }
}

@Composable
private fun SeeAll(onClick: () -> Unit, tag: String) =
    GlassButton(tr(UiText.HOME_SEE_ALL), onClick, Modifier.testTag(tag), kind = ButtonKind.Text, small = true, trailingIcon = AfIcons.Regular.CaretRight)

/**
 * The latest project, on a glass card tinted with its own frame: thumbnail 96 × 60 with its recorded duration, title,
 * mode, the resume step, progress only from accepted / total shots, and the 40 dp play circle (Resume, tag
 * `recent-<name>`); a tap anywhere on the card opens it too.
 */
@Composable
private fun ContinueCard(entry: ProjectEntry, step: String?, onOpen: (String) -> Unit,
    thumbSource: (suspend (String) -> MediaThumbnails.Source?)?) {
    val source by produceState<MediaThumbnails.Source?>(null, entry.path, entry.lastOpenedAt, thumbSource) {
        value = thumbSource?.invoke(entry.path)
    }
    var art by remember(source) { mutableStateOf<ImageBitmap?>(null) }
    val thumb = @Composable {
        MediaThumb(source, entry.mode.icon(duotone = true), Modifier.glassThumb(), size = AfSize.ThumbContinue, durationMs = source?.durationMs,
            onImage = { art = it })
    }
    val resume = @Composable {
        PlayCircle(tr(UiText.HOME_RESUME, "name" to entry.name), { onOpen(entry.path) }, Modifier.testTag("recent-${entry.name}"))
    }
    val facts = @Composable { m: Modifier ->
        Column(m, verticalArrangement = Arrangement.spacedBy(AfSpace.Xs)) {
            AfText(entry.name, Modifier.semantics { contentDescription = entry.name }, type = AfType.RowTitle, maxLines = 1, ellipsis = true)
            GlassModeChip(entry.mode, Modifier.testTag("home-mode-${entry.mode.name}"))
            step?.let { AfText(My.breakSyllables(it), Modifier.testTag("home-continue-step"), color = glassCaptionColour(art), type = AfType.Caption) }
            // An empty bar (nothing accepted yet) looks broken, so the bar starts with the first accepted shot.
            if (entry.totalShots > 0 && entry.acceptedShots > 0) GlassProgress(entry.acceptedShots.coerceAtMost(entry.totalShots) / entry.totalShots.toFloat())
        }
    }
    // The whole card opens the project (a click layer under the content, so the texts stay separate nodes); the
    // round play button is the explicit Resume.
    Box(Modifier.fillMaxWidth()) {
        GlassCard(Modifier.matchParentSize().semantics { contentDescription = entry.name }, onClick = { onOpen(entry.path) }, thumbnail = art) {}
        BoxWithConstraints(Modifier.padding(GlassShapes.CardPadding)) {
            val gap = AfSpace.M
            // Large fonts: the thumbnail and play share the first row and the text gets the full width.
            if (maxWidth - AfSize.ThumbContinue.width - GlassShapes.PlayCircle - gap * 2 >= AfSize.TileCardMin * LocalDensity.current.fontScale) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(gap)) {
                    thumb(); facts(Modifier.weight(1f)); resume()
                }
            } else Column(verticalArrangement = Arrangement.spacedBy(gap)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    thumb(); resume()
                }
                facts(Modifier.fillMaxWidth())
            }
        }
    }
}

/**
 * Desktop Continue: the most recent projects as glass thumbnail cards in one row — as many as fit
 * [AfDesktop.ContinueCardMin] × the font scale, at most 4. A card opens its project (tag `recent-<name>`); the first
 * (latest) card carries the step text and the `home-mode-<MODE>` tag. The click layer sits under the content, so
 * the texts stay separate nodes.
 */
@Composable
private fun ContinueRow(entries: List<ProjectEntry>, step: String?, onOpen: (String) -> Unit,
    thumbSource: (suspend (String) -> MediaThumbnails.Source?)?) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val gap = GlassShapes.BetweenCards
        val columns = ((maxWidth + gap) / (AfDesktop.ContinueCardMin * LocalDensity.current.fontScale + gap)).toInt().coerceIn(1, 4)
        val card = (maxWidth - gap * (columns - 1)) / columns
        val pad = GlassShapes.CardPadding
        val thumb = DpSize(card - pad * 2, (card - pad * 2) * 9f / 16f)
        Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(gap)) {
            entries.take(columns).forEachIndexed { i, entry ->
                val source by produceState<MediaThumbnails.Source?>(null, entry.path, entry.lastOpenedAt, thumbSource) {
                    value = thumbSource?.invoke(entry.path)
                }
                var art by remember(source) { mutableStateOf<ImageBitmap?>(null) }
                val label = tr(UiText.HOME_RESUME, "name" to entry.name)
                Box(Modifier.width(card).fillMaxHeight()) {
                    GlassCard(Modifier.matchParentSize().afTooltip(label).semantics { contentDescription = label }
                        .testTag("recent-${entry.name}"), onClick = { onOpen(entry.path) }, thumbnail = art) {}
                    Column(Modifier.padding(pad), verticalArrangement = Arrangement.spacedBy(AfSpace.S)) {
                        MediaThumb(source, entry.mode.icon(duotone = true), Modifier.glassThumb(), size = thumb, durationMs = source?.durationMs,
                            onImage = { art = it })
                        AfText(entry.name, Modifier.semantics { contentDescription = entry.name }, type = AfType.RowTitle, maxLines = 1, ellipsis = true)
                        GlassModeChip(entry.mode, if (i == 0) Modifier.testTag("home-mode-${entry.mode.name}") else Modifier)
                        if (i == 0) step?.let {
                            AfText(My.breakSyllables(it), Modifier.testTag("home-continue-step"), color = glassCaptionColour(art), type = AfType.Caption)
                        }
                        // As on the phone, no empty bar before the first accepted shot.
                        if (entry.totalShots > 0 && entry.acceptedShots > 0) GlassProgress(entry.acceptedShots.coerceAtMost(entry.totalShots) / entry.totalShots.toFloat())
                    }
                }
            }
        }
    }
}

/**
 * Equal tiles in rows, 10 dp apart: as many columns (≤ [max]) as fit [AfSize.TileCardMin] × the font scale; every
 * tile of a row is as tall as the tallest. A tile is `stacked` (icon over the text) unless it is twice that minimum wide.
 */
@Composable
private fun TileGrid(max: Int, tiles: List<Tile>) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val gap = GlassShapes.BetweenCards
        val min = AfSize.TileCardMin * LocalDensity.current.fontScale
        val columns = ((maxWidth + gap) / (min + gap)).toInt().coerceIn(1, max)
        val stacked = (maxWidth - gap * (columns - 1)) / columns < min * 2
        Column(verticalArrangement = Arrangement.spacedBy(gap)) {
            tiles.chunked(columns).forEach { row ->
                Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(gap)) {
                    row.forEach { it(Modifier.weight(1f).fillMaxHeight(), stacked) }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

/**
 * Create / tool tile: a glass card tinted with the mode colour, the 40 dp filled tile (white Fill icon), title and a
 * one-line idea of what it makes ([caption], none on a Quick tool), centred in the row's height. Every tile opens a
 * working tool: a tool that is off has no tile at all instead of the old muted Planned tile. [quick] puts the
 * Lightning badge ([QuickBadge]) in the filled tile's corner.
 */
@Composable
private fun HomeTile(mode: Mode, title: String, caption: String?, onClick: () -> Unit, modifier: Modifier, stacked: Boolean,
    quick: Boolean = false) {
    val texts: @Composable (Modifier) -> Unit = { m ->
        Column(m, verticalArrangement = Arrangement.spacedBy(1.dp)) {
            AfText(My.breakSyllables(title), type = AfType.TileTitle)
            caption?.let { AfText(My.breakSyllables(it), color = AutoFlowColors.Muted, type = AfType.Caption) }
        }
    }
    val tile = @Composable {
        Box {
            FilledTile(mode.fillIcon(), mode.glassColour, size = TileIcon)
            if (quick) QuickBadge(Modifier.align(Alignment.TopEnd).offset(QuickBadgeSize / 3, -QuickBadgeSize / 3))
        }
    }
    GlassCard(modifier, onClick = onClick, tint = mode.glassColour, tintAlpha = GlassColors.TintHomeTile, gap = 10.dp, centred = true) {
        if (stacked) { tile(); texts(Modifier) }
        else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(AfSpace.M)) {
            tile(); texts(Modifier.weight(1f))
        }
    }
}

/**
 * The one Lightning badge both Quick tools share: a 16 dp white disc with the dark Fill `lightning`, ringed in the
 * page colour, on the mode tile's top-right corner. It never reads as Music Video's Draft (Fast), which is always a
 * labelled pill or segment and never a badge on a tile. Decorative: the tile's title says Quick.
 */
@Composable
private fun QuickBadge(modifier: Modifier = Modifier) {
    Box(modifier.size(QuickBadgeSize).clip(CircleShape).background(Color.White).border(1.5.dp, GlassColors.Base, CircleShape)
        .testTag("quick-badge"), contentAlignment = Alignment.Center) {
        AfIcon(AfIcons.Fill.Lightning, tint = GlassColors.Base, size = 10.dp)
    }
}

/**
 * Quick Subtitles and Quick Dub under the Quick Recap hero — each only where it can run end to end here; a tap picks
 * the video and the project opens on its one Quick card. The Subtitles (blue) and Dubbing (amber) tiles with the
 * Lightning badge, titles only: no explanation on Home, the Quick card says it (QUICK_CONFIRM_LEAD).
 */
@Composable
private fun QuickToolsCard(onSubtitles: (() -> Unit)?, onDub: (() -> Unit)?) {
    val subs: Tile? = onSubtitles?.let { go -> { m, stacked -> HomeTile(Mode.SUBTITLES, tr(UiText.QUICK_SUBTITLES), null, go,
        m.testTag("home-quick-subtitles"), stacked, quick = true) } }
    val dub: Tile? = onDub?.let { go -> { m, stacked -> HomeTile(Mode.DUBBING, tr(UiText.QUICK_DUB), null, go,
        m.testTag("home-quick-dub"), stacked, quick = true) } }
    Box(Modifier.fillMaxWidth().testTag("home-quick-tools")) { TileGrid(2, listOfNotNull(subs, dub)) }
}

/** The filled tile on a Home tile (Exact UI v4). */
private val TileIcon = 40.dp

/** The Quick tools' Lightning badge. */
private val QuickBadgeSize = 16.dp

@Composable
private fun QuickRecapWizardCard(onStart: (Long, RecapStyle) -> Unit, onStepByStep: () -> Unit,
    backHandler: @Composable (Boolean, () -> Unit) -> Unit, wide: Boolean, modifier: Modifier = Modifier.fillMaxWidth(),
    watchStart: ((Long, RecapStyle) -> Unit)? = null,
) {
    var step by remember { mutableStateOf(WizardStep.IDLE) }
    var targetMs by remember { mutableStateOf(300_000L) }
    var style by remember { mutableStateOf(RecapStyle.PLAIN) }
    // "Watch the video" (Appendix A `watch_mode`); off unless picked (offered with no flag).
    var watch by remember(watchStart != null) { mutableStateOf(false) }

    backHandler(step != WizardStep.IDLE) { step = WizardStep.entries[(step.ordinal - 1).coerceAtLeast(0)] }
    GlassHero(modifier.testTag("home-quick")) {
        when (step) {
            // Exact UI v4: three items only — the title, Start (primary) and Step by step; the steps after Start are unchanged.
            WizardStep.IDLE -> {
                AfText(My.breakSyllables(tr(UiText.HOME_HERO_TITLE)), Modifier.fillMaxWidth(), color = Color.White, type = GlassSectionType,
                    weight = FontWeight.Bold, textAlign = TextAlign.Center)
                val start = @Composable { m: Modifier ->
                    GlassButton(tr(UiText.HOME_QUICK_START), { step = WizardStep.LENGTH }, m.testTag("home-quick-start"),
                        kind = ButtonKind.Primary, icon = AfIcons.Fill.Spark, small = !wide)
                }
                val stepByStep = @Composable { m: Modifier ->
                    GlassButton(tr(UiText.V3_STEP_BY_STEP), onStepByStep, m.testTag("home-step-by-step"), small = !wide, trailingIcon = AfIcons.Regular.ArrowRight)
                }
                // Desktop: the two buttons side by side at their own width; phone: both full width.
                if (wide) WrapRow(Modifier.align(Alignment.CenterHorizontally)) { start(Modifier); stepByStep(Modifier) }
                else { start(Modifier.fillMaxWidth()); stepByStep(Modifier.fillMaxWidth()) }
            }
            // Each step = the head row (Quick Recap + the three step dots), its label, glass chips, then
            // Cancel / Back (secondary, own width) + the primary (rest of the row, trailing arrow-right; Confirm = sparkle Start).
            WizardStep.LENGTH -> {
                WizardHead(step)
                WizardLabel(tr(UiText.LENGTH))
                // 1 / 3 / 5 / 10 min or Custom (whole minutes, no practical limit).
                TargetLengthPicker(targetMs, { targetMs = it }, "quick-length", { label, selected, onClick, m ->
                    GlassFilterChip(label, selected, onClick, m)
                })
                WizardButtons(tr(UiText.CANCEL), null, { step = WizardStep.IDLE }) {
                    GlassButton(My.breakSyllables(tr(UiText.HOME_NEXT_STYLE)), { step = WizardStep.STYLE }, it.testTag("quick-next-style"),
                        kind = ButtonKind.Primary, trailingIcon = AfIcons.Regular.ArrowRight)
                }
            }
            WizardStep.STYLE -> {
                WizardHead(step)
                WizardLabel(tr(UiText.STYLE))
                WrapRow {
                    GlassFilterChip(styleLabel(RecapStyle.PLAIN, LocalUiLanguage.current), style == RecapStyle.PLAIN, { style = RecapStyle.PLAIN })
                    GlassFilterChip(styleLabel(RecapStyle.COMMENTARY, LocalUiLanguage.current), style == RecapStyle.COMMENTARY,
                        { style = RecapStyle.COMMENTARY })
                }
                // What Watch Mode changes in a quick run (it asks first, the script waits for the approved beats) sits behind its ⓘ.
                if (watchStart != null) GlassSwitchRow(My.breakSyllables(tr(UiText.WATCH_MODE)), watch, { watch = it }, Modifier.testTag("quick-watch"),
                    icon = AfIcons.Regular.Eye, info = {
                        GlassInfoButton(tr(UiText.WATCH_MODE), Modifier.testTag("quick-watch-info")) { InfoParagraph(tr(UiText.WATCH_QUICK_HINT)) }
                    })
                WizardButtons(tr(UiText.BACK), AfIcons.Regular.Back, { step = WizardStep.LENGTH }) {
                    GlassButton(My.breakSyllables(tr(UiText.START)), { step = WizardStep.CONFIRM }, it.testTag("quick-confirm"), kind = ButtonKind.Primary,
                        trailingIcon = AfIcons.Regular.ArrowRight)
                }
            }
            WizardStep.CONFIRM -> {
                WizardHead(step)
                val minLabel = My.minutes(targetMs / 60_000)
                AfText(My.breakSyllables(tr(UiText.HOME_CONFIRM, "minLabel" to (minLabel), "styleLabelstyle" to (styleLabel(style, LocalUiLanguage.current)))),
                    color = Color.White, type = AfType.RowTitle, weight = FontWeight.Bold)
                // What Start really does (a new recap opened at Source) and where the jobs go — two icon rows.
                GlassFact(AfIcons.Regular.Film, My.breakSyllables(tr(UiText.HOME_CONFIRM_HINT)),
                    colour = AutoFlowColors.Text, iconColour = AutoFlowColors.PrimaryText)
                GlassFact(AfIcons.Regular.Jobs, My.breakSyllables(tr(UiText.HOME_BACKGROUND)), colour = AutoFlowColors.Text, iconColour = AutoFlowColors.PrimaryText)
                WizardButtons(tr(UiText.BACK), AfIcons.Regular.Back, { step = WizardStep.STYLE }) {
                    GlassButton(My.breakSyllables(tr(UiText.START)), {
                        if (watch && watchStart != null) watchStart(targetMs, style) else onStart(targetMs, style)
                        step = WizardStep.IDLE
                    }, it.testTag("quick-create"), kind = ButtonKind.Primary, icon = AfIcons.Fill.Spark)
                }
            }
        }
    }
}

/** Quick Recap head: JOB_QUICK_RECAP (14 sp bold) and the three step dots ([quickDots]). */
@Composable
private fun WizardHead(step: WizardStep) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        AfText(My.breakSyllables(tr(UiText.JOB_QUICK_RECAP)), Modifier.weight(1f), color = Color.White, size = 14.sp, bold = true)
        QuickDots(step.ordinal - 1)
    }
}

/**
 * Quick Recap step dots (`quick-dots`): Length · Style · Confirm — the current one a 20 dp gradient pill (purple → cyan), the done
 * ones purple, the next ones grey; read as "2 / 3".
 */
@Composable
private fun QuickDots(current: Int) {
    Row(Modifier.testTag("quick-dots").clearAndSetSemantics { contentDescription = "${current + 1} / 3" },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        repeat(3) { k ->
            val shape = RoundedCornerShape(4.dp)
            Box(Modifier.size(if (k == current) 20.dp else 8.dp, 8.dp).clip(shape).then(when {
                k == current -> Modifier.background(Brush.horizontalGradient(listOf(AutoFlowColors.PrimaryText, AutoFlowColors.Cyan)))
                k < current -> Modifier.background(AutoFlowColors.PrimaryText)
                else -> Modifier.background(Color.White.copy(alpha = .22f))
            }))
        }
    }
}

/** Quick Recap step label (LENGTH / STYLE), 12 sp muted. */
@Composable
private fun WizardLabel(text: String) = AfText(My.breakSyllables(text), muted = true, size = 12.sp)

/**
 * Quick Recap buttons: the secondary (Cancel, or Back with arrow-left) at its own width, then [primary] filling the rest of the row.
 * A large font (≥ 1.5) stacks them — the primary full width on top, the secondary under it — so no label is squeezed into
 * a narrow column (a Burmese word would be cut inside a syllable).
 */
@Composable
private fun WizardButtons(secondary: String, icon: androidx.compose.ui.graphics.vector.ImageVector?, onSecondary: () -> Unit,
    primary: @Composable (Modifier) -> Unit) {
    if (androidx.compose.ui.platform.LocalDensity.current.fontScale >= 1.5f) Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        primary(Modifier.fillMaxWidth())
        GlassButton(My.breakSyllables(secondary), onSecondary, Modifier.fillMaxWidth(), icon = icon)
    } else Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        GlassButton(My.breakSyllables(secondary), onSecondary, icon = icon)
        primary(Modifier.weight(1f))
    }
}

/** The saved style remains an enum; project contents are never translated. */
internal fun styleLabel(style: RecapStyle, language: UiLanguage = UiLanguage.ENGLISH): String = when (style) {
    RecapStyle.PLAIN -> UiText.STYLE_PLAIN.text(language)
    RecapStyle.COMMENTARY -> UiText.STYLE_COMMENTARY.text(language)
}
