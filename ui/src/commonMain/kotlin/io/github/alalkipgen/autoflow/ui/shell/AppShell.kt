package io.github.alalkipgen.autoflow.ui.shell

import io.github.alalkipgen.autoflow.ui.components.paneScroll
import io.github.alalkipgen.autoflow.ui.icons.AfIcons
import io.github.alalkipgen.autoflow.ui.icons.AfIcon
import io.github.alalkipgen.autoflow.ui.i18n.*
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.i18n.tr
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.window.Popup
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.alalkipgen.autoflow.ui.components.AfText
import io.github.alalkipgen.autoflow.ui.components.COMPACT_WIDTH
import io.github.alalkipgen.autoflow.ui.components.LocalCompact
import io.github.alalkipgen.autoflow.ui.components.screenPadding
import io.github.alalkipgen.autoflow.ui.input.InputScreen
import io.github.alalkipgen.autoflow.ui.projects.CurrentProject
import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.core.recap.AiJob
import io.github.alalkipgen.autoflow.platform.AppDirs
import io.github.alalkipgen.autoflow.ui.media.thumbSource
import io.github.alalkipgen.autoflow.ui.home.HomeContinueCache
import io.github.alalkipgen.autoflow.ui.home.HomeResume
import io.github.alalkipgen.autoflow.core.recap.AiJobRunner
import io.github.alalkipgen.autoflow.ui.home.HomeScreen
import io.github.alalkipgen.autoflow.ui.jobs.JobsScreen
import io.github.alalkipgen.autoflow.ui.jobs.MusicGeminiJobCard
import io.github.alalkipgen.autoflow.ui.jobs.jobsBadgeValue
import io.github.alalkipgen.autoflow.ui.library.LibraryModel
import io.github.alalkipgen.autoflow.ui.library.LibraryScreen
import io.github.alalkipgen.autoflow.ui.projects.DashboardScreen
import io.github.alalkipgen.autoflow.ui.settings.AppInfo
import io.github.alalkipgen.autoflow.ui.settings.BackupModel
import io.github.alalkipgen.autoflow.ui.settings.ProviderStatusModel
import io.github.alalkipgen.autoflow.ui.settings.SettingsScreen
import io.github.alalkipgen.autoflow.ui.settings.SettingsStore
import io.github.alalkipgen.autoflow.ui.storyboard.StoryboardJobs
import io.github.alalkipgen.autoflow.ui.storyboard.StoryboardScreen
import io.github.alalkipgen.autoflow.ui.theme.AutoFlowColors
import io.github.alalkipgen.autoflow.ui.theme.AutoFlowShapes
import io.github.alalkipgen.autoflow.ui.theme.LocalUiFontFamily
import io.github.alalkipgen.autoflow.ui.theme.UiFont
import io.github.alalkipgen.autoflow.ui.components.AfButton
import io.github.alalkipgen.autoflow.ui.components.ButtonKind
import io.github.alalkipgen.autoflow.ui.components.WrapRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.koin.compose.getKoin
import org.koin.compose.koinInject
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.vector.ImageVector
import io.github.alalkipgen.autoflow.ui.components.GlassButton
import io.github.alalkipgen.autoflow.ui.components.GlassDialog
import io.github.alalkipgen.autoflow.ui.components.GlassDialogAction
import io.github.alalkipgen.autoflow.ui.components.GlassDialogButtons
import io.github.alalkipgen.autoflow.ui.components.GlassDialogSurface
import io.github.alalkipgen.autoflow.ui.components.GlassIconButton
import io.github.alalkipgen.autoflow.ui.components.onSecondaryClick
import io.github.alalkipgen.autoflow.ui.theme.AfType
import io.github.alalkipgen.autoflow.ui.theme.GlassColors
import io.github.alalkipgen.autoflow.ui.theme.GlassShapes

/** The Movie Recap workspace (docs/specs/recap.md §7): sidebar "Mode → Movie Recap", phone More. */
const val RECAP_SCREEN = "Movie Recap"

/** The Subtitles tool (D-77, specs/quick-tools.md §5); its only project screen in both shells. */
const val SUBTITLES_SCREEN = "Subtitles"

/** The Voice & Audio tool (specs/quick-tools.md §6): chooser and tasks on one project screen. */
const val VOICE_SCREEN = "Voice & Audio"

/** Dubbing (specs/dubbing.md §2): five steps on one project screen. */
const val DUBBING_SCREEN = "Dubbing"

/** First Studio v2 project screen per mode (D-77); null when this build has no screen for it. */
internal fun v2EntryScreen(mode: io.github.alalkipgen.autoflow.core.model.Mode): String? = when (mode) {
    io.github.alalkipgen.autoflow.core.model.Mode.MOVIE_RECAP -> "Recap"
    io.github.alalkipgen.autoflow.core.model.Mode.MUSIC_VIDEO -> "Input"
    io.github.alalkipgen.autoflow.core.model.Mode.SUBTITLES -> SUBTITLES_SCREEN
    io.github.alalkipgen.autoflow.core.model.Mode.VOICE_AUDIO -> VOICE_SCREEN
    io.github.alalkipgen.autoflow.core.model.Mode.DUBBING -> DUBBING_SCREEN
}

/** Sidebar sections in pipeline order — docs/DESIGN.md §2. */
val SidebarSections: List<Pair<String, List<String>>> = listOf(
    "Project" to listOf(
        "Dashboard", "Input", "Storyboard", "Shots", "References", "Flow Handoff", "Timeline", "Export",
    ),
    "Mode" to listOf("Music Video", "Movie Recap"),
    "System" to listOf("Settings"),
)

/**
 * Window content wired to the Koin graph (see `uiModule`). Starts on the Dashboard. A window narrower than
 * [COMPACT_WIDTH] (a phone) gets [PhoneShell] with bottom tabs, a wider one [AppShell] with the sidebar
 * (DESIGN.md §2, §4). [backHandler] lets Android's Back button step back (see [backTarget]); the desktop has none.
 */
@Composable
fun App(backHandler: @Composable (enabled: Boolean, onBack: () -> Unit) -> Unit = { _, _ -> }) {
    val model = koinInject<ProviderStatusModel>()
    val status by model.status.collectAsState(model.current())
    val aiWarning by model.warning.collectAsState(model.currentWarning())
    val project by koinInject<CurrentProject>().state.collectAsState()
    val shell = koinInject<ShellModel>()
    val shellState by shell.state.collectAsState(shell.current())
    val jobs = koinInject<StoryboardJobs>()
    var screen by remember { mutableStateOf("Dashboard") }
    // A share from another app (Android share sheet) lands in the Inbox: open it.
    val shared = koinInject<io.github.alalkipgen.autoflow.ui.inbox.SharedInbox>()
    val arrivals = shared.state.collectAsState().value.arrivals
    LaunchedEffect(arrivals) { if (arrivals > 0) screen = "Inbox" }
    val koin = getKoin()
    val appInfo = remember(koin) { koin.getOrNull<AppInfo>() }
    val renderPackages = remember(koin) { koin.getOrNull<io.github.alalkipgen.autoflow.ui.pack.RenderPackageModel>() }
    val mediaThumbnails = remember(koin) { koin.getOrNull<io.github.alalkipgen.autoflow.ui.media.MediaThumbnails>() }
    val audioChecks = remember(koin) { koin.getOrNull<io.github.alalkipgen.autoflow.ui.quality.AudioChecks>() }
    val readBacks = remember(koin) { koin.getOrNull<io.github.alalkipgen.autoflow.ui.quality.ReadBacks>() }
    val dubSpeakers = remember(koin) { koin.getOrNull<io.github.alalkipgen.autoflow.ui.dubbing.DubSpeakersModel>() }
    val watchBeats = remember(koin) { koin.getOrNull<io.github.alalkipgen.autoflow.ui.recap.WatchBeatsModel>() }
    val dubAudit = remember(koin) { koin.getOrNull<io.github.alalkipgen.autoflow.ui.dubbing.DubAuditModel>() }
    val subtitleOcr = remember(koin) { koin.getOrNull<io.github.alalkipgen.autoflow.ui.subtitles.SubtitleOcrModel>() }
    val speechLexicon = remember(koin) { koin.getOrNull<io.github.alalkipgen.autoflow.ui.quality.SpeechLexicon>() }
    val lintChecks = remember(koin) { koin.getOrNull<io.github.alalkipgen.autoflow.ui.quality.LintChecks>() }
    val storyMemory = remember(koin) { koin.getOrNull<io.github.alalkipgen.autoflow.ui.memory.StoryMemoryModel>() }
    val timingStrips = remember(koin) { koin.getOrNull<io.github.alalkipgen.autoflow.ui.quality.TimingStrips>() }
    val lexiconSuggestions = remember(koin) { koin.getOrNull<io.github.alalkipgen.autoflow.ui.quality.LexiconSuggestions>() }
    val manualDesk = remember(koin) { koin.getOrNull<io.github.alalkipgen.autoflow.ai.manual.ManualDesk>() }
    val clipboard = remember(koin) { koin.getOrNull<io.github.alalkipgen.autoflow.platform.Clipboard>() }
    val currentProject = koinInject<CurrentProject>()
    val backup = koinInject<BackupModel>().takeIf { it.available }
    val settingsStore = koinInject<SettingsStore>()
    val settings by settingsStore.state.collectAsState()
    val displayShell = remember(shellState, settings.uiLanguage) { shell.current(UiLanguage.fromCode(settings.uiLanguage)) }
    val bundledFeatures = remember(koin) { koin.get<io.github.alalkipgen.autoflow.ui.settings.BundledConfig>().featuresJson() }
    val features = remember(settings.featureOverrides, bundledFeatures) {
        io.github.alalkipgen.autoflow.core.flags.FeatureFlags.load(bundledFeatures, settings.featureOverrides)
    }
    val fontPaths = settings.fontPaths
    val fs = koinInject<io.github.alalkipgen.autoflow.core.io.FileSystem>()
    val builtInFonts = remember(koin) { koin.getOrNull<io.github.alalkipgen.autoflow.ui.settings.BuiltInFonts>() }
    val uiFont = remember(fontPaths, builtInFonts) { UiFont.load(io.github.alalkipgen.autoflow.ui.settings.BuiltInFonts.withBuiltIns(fontPaths, builtInFonts)) { runCatching { fs.read(it) }.getOrNull() } ?: FontFamily.Default }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val compact = maxWidth < COMPACT_WIDTH
        // MORE is a phone tab; a window widened while on it shows the Dashboard.
        val current = if (!compact && screen == MORE) "Dashboard" else screen
        val back = if (compact) backTarget(current) else null
        backHandler(back != null) { back?.let { screen = it } }
        val top: @Composable () -> Unit = {
            MusicGeminiJobCard(jobs, project, Modifier.fillMaxWidth().padding(screenPadding))
            JobBanner(jobs)
            if (current in ShellModel.SCREEN_STEPS && displayShell.steps.isNotEmpty()) Stepper(displayShell.steps, viewing = ShellModel.SCREEN_STEPS[current])
        }
        val content: @Composable () -> Unit = {
            when (current) {
                "Dashboard" -> DashboardScreen(koinInject(), onOpened = {
                    val mode = currentProject.state.value?.project?.mode
                    screen = when (mode) {
                        io.github.alalkipgen.autoflow.core.model.Mode.MOVIE_RECAP -> RECAP_SCREEN
                        io.github.alalkipgen.autoflow.core.model.Mode.MUSIC_VIDEO, null -> "Input"
                        io.github.alalkipgen.autoflow.core.model.Mode.SUBTITLES -> SUBTITLES_SCREEN
                        io.github.alalkipgen.autoflow.core.model.Mode.VOICE_AUDIO -> VOICE_SCREEN
                        io.github.alalkipgen.autoflow.core.model.Mode.DUBBING -> DUBBING_SCREEN
                    }
                })
                RECAP_SCREEN -> io.github.alalkipgen.autoflow.ui.recap.RecapScreen(koinInject(), onGoToExport = { screen = "Export" })
                SUBTITLES_SCREEN -> io.github.alalkipgen.autoflow.ui.subtitles.SubtitlesScreen(koinInject(), koinInject(), koinInject(), vlcDir = subtitlesVlcDir(), exporter = koinInject(), burner = koinInject(), transcribe = koinInject(), translate = koinInject())
                VOICE_SCREEN -> io.github.alalkipgen.autoflow.ui.voice.VoiceAudioScreen(koinInject(), koinInject(), speak = koinInject(), export = koinInject(), clean = koinInject(), video = koinInject())
                DUBBING_SCREEN -> io.github.alalkipgen.autoflow.ui.dubbing.DubbingScreen(koinInject(), koinInject(), koinInject(), koinInject(), onBack = { screen = "Dashboard" }, vlcDir = subtitlesVlcDir(), transcribe = koinInject(), translate = koinInject(), voice = koinInject(), shorten = koinInject(), export = koinInject())
                "Input" -> InputScreen(koinInject(), koinInject(), onGenerated = { screen = "Storyboard" })
                "Storyboard" -> StoryboardScreen(koinInject(), koinInject(), onGoToInput = { screen = "Input" })
                "Shots" -> io.github.alalkipgen.autoflow.ui.shots.ShotsScreen(koinInject())
                "References" -> {
                    val fs = koinInject<io.github.alalkipgen.autoflow.core.io.FileSystem>()
                    io.github.alalkipgen.autoflow.ui.references.ReferencesScreen(
                        model = koinInject(),
                        readBytes = { path -> try { fs.read(path) } catch (e: Exception) { null } },
                    )
                }
                "Flow Handoff" -> {
                    val fs = koinInject<io.github.alalkipgen.autoflow.core.io.FileSystem>()
                    io.github.alalkipgen.autoflow.ui.handoff.FlowHandoffScreen(
                        model = koinInject(),
                        readBytes = { path -> try { fs.read(path) } catch (e: Exception) { null } },
                    )
                }
                "Inbox" -> io.github.alalkipgen.autoflow.ui.inbox.InboxScreen(koinInject(), shared = koinInject())
                "Export" -> io.github.alalkipgen.autoflow.ui.export.ExportScreen(koinInject())
                "Settings" -> SettingsScreen(koinInject(), info = appInfo, backup = backup, runner = getKoin().getOrNull<AiJobRunner>(),
                    backHandler = backHandler)
                MORE -> MoreScreen(displayShell.locks, onSelect = { screen = it })
                else -> ScreenPlaceholder(current)
            }
        }
        CompositionLocalProvider(io.github.alalkipgen.autoflow.ui.i18n.LocalUiLanguage provides io.github.alalkipgen.autoflow.ui.i18n.UiLanguage.fromCode(settings.uiLanguage), LocalCompact provides compact, LocalUiFontFamily provides uiFont,
            io.github.alalkipgen.autoflow.ui.pack.LocalRenderPackages provides renderPackages,
            io.github.alalkipgen.autoflow.ui.components.LocalMediaThumbnails provides mediaThumbnails,
            io.github.alalkipgen.autoflow.ui.quality.LocalAudioChecks provides audioChecks?.takeIf { features.quality.audioCheck },
            io.github.alalkipgen.autoflow.ui.quality.LocalReadBacks provides readBacks?.takeIf { features.quality.readBack },
            io.github.alalkipgen.autoflow.ui.dubbing.LocalDubSpeakers provides dubSpeakers?.takeIf { features.labs.speakerDub },
            io.github.alalkipgen.autoflow.ui.recap.LocalWatchBeats provides watchBeats,
            io.github.alalkipgen.autoflow.ui.recap.LocalWatchMode provides features.labs.watchMode,
            io.github.alalkipgen.autoflow.ui.recap.LocalHighlights provides (features.labs.highlights && features.labs.watchMode),
            io.github.alalkipgen.autoflow.ui.voice.LocalDenoise provides features.labs.denoise,
            io.github.alalkipgen.autoflow.ui.subtitles.LocalSubtitleOcr provides subtitleOcr?.takeIf { features.labs.ocrSubtitles },
            io.github.alalkipgen.autoflow.ui.dubbing.LocalDubAudit provides dubAudit?.takeIf { features.labs.speakerDub },
            io.github.alalkipgen.autoflow.ui.quality.LocalSpeechLexicon provides speechLexicon?.takeIf { features.quality.numbersAsWords },
            io.github.alalkipgen.autoflow.ui.quality.LocalLintChecks provides lintChecks?.takeIf { features.quality.lint },
            io.github.alalkipgen.autoflow.ui.memory.LocalStoryMemory provides storyMemory?.takeIf { features.prompts.storyMemory },
            io.github.alalkipgen.autoflow.ui.quality.LocalTimingStrips provides timingStrips?.takeIf { features.quality.timingByEye },
            io.github.alalkipgen.autoflow.ui.quality.LocalLexiconSuggestions provides lexiconSuggestions?.takeIf { features.quality.lexiconSuggest }) {
            if (features.studioV2) {
                StudioV2App(
                    aiWarning = aiWarning,
                    projectName = project?.project?.name,
                    windowWidthDp = maxWidth.value,
                    appInfo = appInfo,
                    backup = backup,
                    backHandler = backHandler,
                    subtitlesTool = features.tools.subtitles,
                    voiceTool = features.tools.voiceAudio,
                    dubbingTool = features.labs.dubbing,
                )
            } else if (compact) {
                PhoneShell(status, selected = current, onSelect = { screen = it }, projectName = project?.project?.name,
                    locks = displayShell.locks, top = top, content = content)
            } else {
                AppShell(status, selected = current, onSelect = { screen = it }, projectName = project?.project?.name,
                    locks = displayShell.locks, top = top, content = content)
            }
            // N-14b (labs.manualAi, D-182): a text step waiting for a pasted answer opens the Manual AI dialog, on every screen.
            if (features.labs.manualAi && settings.textService == io.github.alalkipgen.autoflow.ai.registry.AiService.MANUAL) manualDesk?.let { desk ->
                io.github.alalkipgen.autoflow.ui.manual.ManualAiDialog(desk) { clipboard?.copyText(it) is io.github.alalkipgen.autoflow.platform.PlatformResult.Ok }
            }
        }
    }
}

/** Where Studio v2 is: tab, project screen (null = the project list) and whether Settings is open over it. */
data class V2Nav(val dest: StudioV2Dest = StudioV2Dest.HOME, val projectScreen: String? = null, val settings: Boolean = false, val recapStep: io.github.alalkipgen.autoflow.ui.recap.RecapStep = io.github.alalkipgen.autoflow.ui.recap.RecapStep.SOURCE, val createMode: io.github.alalkipgen.autoflow.core.model.Mode? = null, val libraryLexicon: Boolean = false,
    /** The Projects create card is open ("+" or the sidebar's New project). */
    val createOpen: Boolean = false)

/** Android Back in Studio v2: closes Settings, then steps project screen → list, then any tab → Home; null = leave. */
fun v2Back(nav: V2Nav, recap: Boolean): V2Nav? = when {
    nav.settings -> nav.copy(settings = false)
    nav.createMode != null -> nav.copy(createMode = null)
    nav.createOpen && nav.dest == StudioV2Dest.PROJECTS && nav.projectScreen == null -> nav.copy(createOpen = false)
    nav.dest == StudioV2Dest.PROJECTS && nav.projectScreen == "Export" && recap -> nav.copy(projectScreen = "Recap")
    nav.dest == StudioV2Dest.PROJECTS && nav.projectScreen == "Classic Recap" && recap -> nav.copy(projectScreen = "Recap")
    nav.dest == StudioV2Dest.PROJECTS && nav.projectScreen == "Recap" && recap && nav.recapStep.previous() != null -> nav.copy(recapStep = nav.recapStep.previous()!!)
    nav.dest == StudioV2Dest.PROJECTS && nav.projectScreen in MV_CLASSIC_SCREENS && !recap -> nav.copy(projectScreen = MV_CLASSIC)
    nav.dest == StudioV2Dest.PROJECTS && nav.projectScreen == MV_CLASSIC && !recap -> nav.copy(projectScreen = SHOT_SHEET)
    nav.dest == StudioV2Dest.PROJECTS && nav.projectScreen != null -> nav.copy(projectScreen = null)
    nav.dest != StudioV2Dest.HOME -> nav.copy(dest = StudioV2Dest.HOME)
    else -> null
}

/** Tab switches retain the actual open step; selecting Projects again still returns to its list. */
fun v2Select(nav: V2Nav, dest: StudioV2Dest): V2Nav = nav.copy(dest = dest, createMode = null, libraryLexicon = false, createOpen = false,
    projectScreen = if (dest == StudioV2Dest.PROJECTS && nav.dest == dest) null else nav.projectScreen)

/** Preflight changes only transient navigation, never approval, selection IDs or project data. */
internal fun v2PreflightFix(nav: V2Nav, step: io.github.alalkipgen.autoflow.ui.recap.RecapStep): V2Nav =
    nav.copy(dest = StudioV2Dest.PROJECTS, projectScreen = "Recap", recapStep = step)

/** Music Video in Studio v2 (5B-12): one shot sheet instead of the Storyboard / Shots / References / Flow Handoff tabs. */
const val SHOT_SHEET = "Shot sheet"

/** The classic Music Video steps, kept for one release behind this entry (like Classic Recap, D-41). */
const val MV_CLASSIC = "Classic steps"
/** F-6: the Music Video Preview page (no render). */
const val MV_PREVIEW = "Preview"
val MV_CLASSIC_SCREENS = listOf("Storyboard", "Shots", "References", "Flow Handoff")

/** Project screens reachable in Studio v2, per project mode. */
fun v2ProjectScreens(recap: Boolean): List<String> =
    if (recap) listOf("Recap", "Export") else listOf("Input", SHOT_SHEET, "Inbox", MV_PREVIEW, "Export", MV_CLASSIC)

/**
 * Studio v2 root (5A-6): Home · Projects · Library · Jobs with adaptive shell.
 * Bottom nav < 600 dp, rail ≥ 600 dp, three-pane ≥ 840 dp.
 */
@Composable
private fun StudioV2App(
    aiWarning: String?,
    projectName: String?,
    windowWidthDp: Float,
    appInfo: AppInfo?,
    backup: BackupModel?,
    backHandler: @Composable (enabled: Boolean, onBack: () -> Unit) -> Unit,
    subtitlesTool: Boolean = false,
    voiceTool: Boolean = false,
    dubbingTool: Boolean = false,
) {
    val rows = io.github.alalkipgen.autoflow.ui.jobs.rememberJobRows()
    val badge = jobsBadgeValue(rows)
    var nav by remember { mutableStateOf(V2Nav()) }
    var showExitDialog by remember { mutableStateOf(false) }
    val currentProject = koinInject<io.github.alalkipgen.autoflow.ui.projects.CurrentProject>()
    val open by currentProject.state.collectAsState()
    val isRecap = open?.project?.mode == io.github.alalkipgen.autoflow.core.model.Mode.MOVIE_RECAP
    val fs = koinInject<FileSystem>()
    val dirs = koinInject<AppDirs>()
    val continueCache = remember(fs, dirs) { HomeContinueCache(fs, dirs.root) }
    var lastSeen by remember(continueCache) { mutableStateOf<HomeResume?>(null) }
    LaunchedEffect(continueCache) {
        snapshotFlow {
            if (nav.dest == StudioV2Dest.PROJECTS && !nav.settings && nav.createMode == null) {
                open?.let { HomeResume.from(it, nav) }
            } else null
        }.collect { hint ->
            if (hint != null && hint != lastSeen) {
                lastSeen = hint
                withContext(Dispatchers.Default) { continueCache.write(hint) }
            }
        }
    }
    val scope = rememberCoroutineScope()
    // Bug fix: share-sheet → Inbox navigate (D-52)
    val shared = koinInject<io.github.alalkipgen.autoflow.ui.inbox.SharedInbox>()
    val arrivals by shared.state.collectAsState()
    androidx.compose.runtime.LaunchedEffect(arrivals.arrivals) {
        if (arrivals.arrivals > 0) nav = V2Nav(StudioV2Dest.PROJECTS, "Inbox")
    }
    val back = v2Back(nav, isRecap)
    // Bug fix: Home Back → "Exit app?" dialog instead of immediate exit (D-52)
    backHandler(true) {
        if (back != null) nav = back
        else showExitDialog = true
    }
    fun openProjectScreen(screen: String?) { nav = V2Nav(StudioV2Dest.PROJECTS, screen,
        recapStep = if (screen == "Export" && isRecap) io.github.alalkipgen.autoflow.ui.recap.RecapStep.STYLE else io.github.alalkipgen.autoflow.ui.recap.RecapStep.SOURCE) }

    val content: @Composable () -> Unit = {
        if (nav.settings) {
            // P9-17a: Settings draws its own Panel bar (back + title) and steps back from its pages first.
            SettingsScreen(koinInject(), info = appInfo, backup = backup, runner = getKoin().getOrNull<AiJobRunner>(),
                onOpenLexicon = { nav = nav.copy(settings = false, dest = StudioV2Dest.LIBRARY, libraryLexicon = true) },
                onBack = { nav = nav.copy(settings = false) }, backHandler = backHandler)
        } else when (nav.dest) {
            StudioV2Dest.HOME -> {
                val dashboard = koinInject<io.github.alalkipgen.autoflow.ui.projects.DashboardModel>()
                val dashboardState by dashboard.state.collectAsState()
                val subtitlesModel = koinInject<io.github.alalkipgen.autoflow.ui.subtitles.SubtitlesModel>()
                val subtitlesState by subtitlesModel.state.collectAsState()
                val voiceModel = koinInject<io.github.alalkipgen.autoflow.ui.voice.VoiceAudioModel>()
                val recent = dashboardState.rows.filterNot { it.missing }.map { it.entry }
                val latest = recent.maxByOrNull { it.lastOpenedAt }
                val cached = remember(continueCache, latest?.path, latest?.mode) {
                    latest?.let { continueCache.read(it.path, it.mode) }
                }
                val active = open?.takeIf { latest != null && it.dir == latest.path && it.project.mode == latest.mode }
                val visibleRoute = active?.let { HomeResume.from(it, nav) }
                val resume = visibleRoute ?: listOfNotNull(lastSeen, cached).firstOrNull {
                    latest != null && it.path == latest.path && it.step.mode == latest.mode && (active == null || it.belongsTo(active))
                }
                val store = koinInject<io.github.alalkipgen.autoflow.core.store.ProjectStore>()
                val homeThumbSource: suspend (String) -> io.github.alalkipgen.autoflow.ui.media.MediaThumbnails.Source? =
                    remember(store) { { dir -> store.thumbSource(dir) } }
                HomeScreen(
                    onNewRecap = { nav = V2Nav(StudioV2Dest.PROJECTS, createMode = io.github.alalkipgen.autoflow.core.model.Mode.MOVIE_RECAP) },
                    onNewMusicVideo = { nav = V2Nav(StudioV2Dest.PROJECTS, createMode = io.github.alalkipgen.autoflow.core.model.Mode.MUSIC_VIDEO) },
                    onQuickRecapStart = { targetMs, style ->
                        if (dashboard.createQuickRecap(targetMs, style)) openProjectScreen("Recap")
                    },
                    // P13-7: offered only with labs.watchMode on (HomeScreen reads LocalWatchMode) and a Beats model.
                    onQuickRecapWatchStart = io.github.alalkipgen.autoflow.ui.recap.LocalWatchBeats.current?.let { { targetMs: Long, style: io.github.alalkipgen.autoflow.core.recap.RecapStyle ->
                        if (dashboard.createQuickRecap(targetMs, style, watch = true)) openProjectScreen("Recap")
                    } },
                    onOpenSettings = { nav = nav.copy(settings = true) },
                    aiWarning = aiWarning,
                    notice = subtitlesState.notice?.takeIf { subtitlesState.dir == null }?.text(LocalUiLanguage.current)
                        ?: dashboardState.notice?.text(LocalUiLanguage.current) ?: dashboardState.message,
                    jobs = rows,
                    jobActions = io.github.alalkipgen.autoflow.ui.jobs.rememberJobsActions(scope),
                    onViewJobs = { nav = v2Select(nav, StudioV2Dest.JOBS) },
                    onOpenProjects = { nav = v2Select(nav, StudioV2Dest.PROJECTS) },
                    thumbSource = homeThumbSource,
                    backHandler = backHandler,
                    continueProjectPath = resume?.path,
                    continueStep = resume?.step?.let { target ->
                        target.recap?.let { tr(UiText.V3_STEP, "step" to tr(it.textKey), "n" to it.ordinal + 1, "total" to io.github.alalkipgen.autoflow.ui.recap.RecapStep.entries.size) }
                            ?: My.screen(target.screen)
                    },
                    recent = recent,
                    onNewSubtitles = if (subtitlesTool) {
                        { subtitlesModel.start { openProjectScreen(SUBTITLES_SCREEN) } }
                    } else null,
                    onNewDubbing = if (dubbingTool) {
                        { subtitlesModel.start(dubbing = true) { openProjectScreen(DUBBING_SCREEN) } }
                    } else null,
                    onNewVoice = if (voiceTool) {
                        { voiceModel.begin(); openProjectScreen(VOICE_SCREEN) }
                    } else null,
                    onOpenProject = { dir ->
                        if (visibleRoute?.path == dir) nav = v2Select(nav, StudioV2Dest.PROJECTS)
                        else if (dashboard.open(dir)) {
                            val project = currentProject.state.value
                            val target = resume?.takeIf { project != null && it.belongsTo(project) }
                            if (target != null) nav = target.step.nav()
                            else project?.project?.mode?.let(::v2EntryScreen)?.let { openProjectScreen(it) }
                        }
                    },
                )
            }
            StudioV2Dest.PROJECTS -> {
                val screen = nav.projectScreen
                if (screen == null) {
                    val store = koinInject<io.github.alalkipgen.autoflow.core.store.ProjectStore>()
                    val projectThumbSource: suspend (String) -> io.github.alalkipgen.autoflow.ui.media.MediaThumbnails.Source? =
                        remember(store) { { dir -> store.thumbSource(dir) } }
                    // Desktop D2: "Show in folder" in the detail pane (no file manager where files are shared instead).
                    val share = getKoin().getOrNull<io.github.alalkipgen.autoflow.platform.FileShare>()?.takeIf { !it.sharesFiles }
                    val showFolder: ((String) -> String?)? = remember(share) {
                        share?.let { s -> { dir: String ->
                            when (val r = s.openFolder(dir)) {
                                is io.github.alalkipgen.autoflow.platform.PlatformResult.Ok -> null
                                is io.github.alalkipgen.autoflow.platform.PlatformResult.Unsupported -> r.reason
                                is io.github.alalkipgen.autoflow.platform.PlatformResult.Failed -> r.reason
                            }
                        } }
                    }
                    DashboardScreen(koinInject(), createMode = nav.createMode, onCreateModeChange = { nav = nav.copy(createMode = it) },
                        createOpen = nav.createOpen, onCreateOpenChange = { nav = nav.copy(createOpen = it) },
                        jobs = rows, thumbSource = projectThumbSource, onShowFolder = showFolder, onOpened = {
                        val mode = currentProject.state.value?.project?.mode
                        mode?.let(::v2EntryScreen)?.let { openProjectScreen(it) }
                    })
                } else {
                    Column(Modifier.fillMaxSize()) {
                        if (screen == VOICE_SCREEN) {
                            io.github.alalkipgen.autoflow.ui.voice.VoiceAudioScreen(koinInject(), koinInject(), onBack = { openProjectScreen(null) },
                                speak = koinInject(), export = koinInject(), clean = koinInject(), video = koinInject())
                        } else if (open?.project?.mode == io.github.alalkipgen.autoflow.core.model.Mode.DUBBING && screen == DUBBING_SCREEN) {
                            io.github.alalkipgen.autoflow.ui.dubbing.DubbingScreen(koinInject(), koinInject(), koinInject(), koinInject(), onBack = { openProjectScreen(null) }, vlcDir = subtitlesVlcDir(), transcribe = koinInject(), translate = koinInject(), voice = koinInject(), shorten = koinInject(), export = koinInject())
                        } else if (open?.project?.mode == io.github.alalkipgen.autoflow.core.model.Mode.SUBTITLES && screen == SUBTITLES_SCREEN) {
                            io.github.alalkipgen.autoflow.ui.subtitles.SubtitlesScreen(koinInject(), koinInject(), koinInject(), vlcDir = subtitlesVlcDir(), exporter = koinInject(), burner = koinInject(), transcribe = koinInject(), translate = koinInject(), onBack = { openProjectScreen(null) }, backHandler = backHandler)
                        } else if (isRecap && screen in listOf("Recap", "Export")) {
                            val nativeBlocks = screen == "Export" || screen == "Recap" && nav.recapStep in listOf(
                                io.github.alalkipgen.autoflow.ui.recap.RecapStep.SOURCE,
                                io.github.alalkipgen.autoflow.ui.recap.RecapStep.STORY, io.github.alalkipgen.autoflow.ui.recap.RecapStep.VOICE,
                                io.github.alalkipgen.autoflow.ui.recap.RecapStep.STYLE)
                            if (!nativeBlocks) {
                            io.github.alalkipgen.autoflow.ui.components.WrapRow {
                                io.github.alalkipgen.autoflow.ui.components.AfButton(tr(UiText.PROJECTS_BACK), { openProjectScreen(null) }, Modifier.heightIn(min = 48.dp))
                                projectName?.let { AfText(it, bold = true) }
                            }
                            io.github.alalkipgen.autoflow.ui.recap.RecapStepHeader(
                                if (screen == "Export") io.github.alalkipgen.autoflow.ui.recap.RecapStep.EXPORT else nav.recapStep,
                                onBack = { nav = v2Back(nav, true) ?: nav },
                                onNext = {
                                    val next = nav.recapStep.next()
                                    if (next == io.github.alalkipgen.autoflow.ui.recap.RecapStep.EXPORT) nav = nav.copy(projectScreen = "Export")
                                    else if (next != null) nav = nav.copy(recapStep = next)
                                },
                                onClassic = { nav = nav.copy(projectScreen = "Classic Recap") },
                            )
                            }
                            Box(Modifier.fillMaxWidth().weight(1f)) {
                                if (screen == "Recap") io.github.alalkipgen.autoflow.ui.recap.StudioRecapScreen(koinInject(), nav.recapStep, windowWidthDp,
                                    onGoToExport = { nav = nav.copy(projectScreen = "Export", recapStep = io.github.alalkipgen.autoflow.ui.recap.RecapStep.STYLE) },
                                    navigation = io.github.alalkipgen.autoflow.ui.recap.RecapNavigation(
                                        back = { nav = v2Back(nav, true) ?: nav },
                                        next = { nav.recapStep.next()?.let { nav = nav.copy(recapStep = it) } },
                                        classic = { nav = nav.copy(projectScreen = "Classic Recap") },
                                        handleBack = backHandler,
                                    ),
                                ) else {
                                    io.github.alalkipgen.autoflow.ui.export.StudioExportScreen(koinInject(), koinInject(), windowWidthDp,
                                        io.github.alalkipgen.autoflow.ui.recap.RecapNavigation(
                                            back = { nav = v2Back(nav, true) ?: nav },
                                            next = {},
                                            classic = { nav = nav.copy(projectScreen = "Classic Recap") },
                                            handleBack = backHandler,
                                        ), onPreflightFix = { step -> nav = v2PreflightFix(nav, step) })
                                }
                            }
                        } else {
                            val inbox = koinInject<io.github.alalkipgen.autoflow.ui.inbox.SharedInbox>().state.collectAsState().value
                            V2ProjectBar(projectName, v2ProjectScreens(isRecap), screen, onBack = { openProjectScreen(null) }, onSelect = { openProjectScreen(it) },
                                inboxWaiting = inbox.waiting.size)
                            if (!isRecap) MusicGeminiJobCard(koinInject(), open, Modifier.fillMaxWidth().padding(screenPadding))
                            Box(Modifier.fillMaxWidth().weight(1f)) { V2ProjectScreen(screen, windowWidthDp, backHandler, open?.dir) { openProjectScreen(it) } }
                        }
                    }
                }
            }
            StudioV2Dest.LIBRARY -> LibraryScreen(koinInject<LibraryModel>(), focusLexicon = nav.libraryLexicon)
            StudioV2Dest.JOBS -> {
                val dashboard = koinInject<io.github.alalkipgen.autoflow.ui.projects.DashboardModel>()
                val state by dashboard.state.collectAsState()
                var openFailed by remember { mutableStateOf<io.github.alalkipgen.autoflow.ui.jobs.JobRow?>(null) }
                val jobsStore = koinInject<io.github.alalkipgen.autoflow.core.store.ProjectStore>()
                val jobThumbSource: suspend (String) -> io.github.alalkipgen.autoflow.ui.media.MediaThumbnails.Source? =
                    remember(jobsStore) { { dir -> jobsStore.thumbSource(dir) } }
                io.github.alalkipgen.autoflow.ui.jobs.JobsScreen(rows, scope, onOpen = { row ->
                    val target = io.github.alalkipgen.autoflow.ui.jobs.openJobProject(row, dashboard, currentProject)
                    if (target != null) nav = target else openFailed = row
                }, notice = if (openFailed != null) state.notice?.text(LocalUiLanguage.current) ?: state.message else null, noticeRow = openFailed,
                    thumbSource = jobThumbSource)
            }
        }
    }

    // Desktop sidebar extras (DESIGN.md §9.8): the same create actions as Home, only for the modes that exist.
    val subtitlesForNav = if (subtitlesTool || dubbingTool) koinInject<io.github.alalkipgen.autoflow.ui.subtitles.SubtitlesModel>() else null
    val voiceForNav = if (voiceTool) koinInject<io.github.alalkipgen.autoflow.ui.voice.VoiceAudioModel>() else null
    val shellActions = ShellActions(
        onNewProject = { nav = V2Nav(StudioV2Dest.PROJECTS, createOpen = true) },
        onOpenSettings = { nav = nav.copy(settings = true) },
        create = listOfNotNull(
            ShellShortcut(UiText.MOVIE_RECAP, AfIcons.Duotone.Film, AutoFlowColors.PrimaryFill, "nav-create-recap") {
                nav = V2Nav(StudioV2Dest.PROJECTS, createMode = io.github.alalkipgen.autoflow.core.model.Mode.MOVIE_RECAP) },
            ShellShortcut(UiText.MUSIC_VIDEO, AfIcons.Duotone.Music, AutoFlowColors.Info, "nav-create-mv") {
                nav = V2Nav(StudioV2Dest.PROJECTS, createMode = io.github.alalkipgen.autoflow.core.model.Mode.MUSIC_VIDEO) },
            if (dubbingTool) ShellShortcut(UiText.V3_DUBBING, AfIcons.Duotone.Dub, AutoFlowColors.Amber, "nav-create-dubbing") {
                subtitlesForNav?.start(dubbing = true) { openProjectScreen(DUBBING_SCREEN) } } else null,
            if (voiceTool) ShellShortcut(UiText.V3_VOICE_AUDIO, AfIcons.Duotone.Wave, AutoFlowColors.Cyan, "nav-create-voice") {
                voiceForNav?.begin(); openProjectScreen(VOICE_SCREEN) } else null,
            if (subtitlesTool) ShellShortcut(UiText.V3_SUBTITLES, AfIcons.Duotone.Subtitles, AutoFlowColors.Surface3, "nav-create-subtitles") {
                subtitlesForNav?.start { openProjectScreen(SUBTITLES_SCREEN) } } else null,
        ),
    )
    StudioV2Shell(
        selected = nav.dest,
        // Projects again while on Projects = back to the list; other tabs keep the open project screen for later.
        onSelect = { nav = v2Select(nav, it) },
        jobsBadge = badge,
        windowWidthDp = windowWidthDp,
        // An open project editor keeps the 72 dp rail for room (DESIGN.md §9.8).
        editor = !nav.settings && nav.dest == StudioV2Dest.PROJECTS && nav.projectScreen != null,
        actions = shellActions,
        // Glass screens (Phase 9): Home, the Projects list, Library, Jobs and Settings.
        ambient = nav.settings || nav.dest == StudioV2Dest.HOME || nav.dest == StudioV2Dest.LIBRARY || nav.dest == StudioV2Dest.JOBS ||
            nav.dest == StudioV2Dest.PROJECTS && nav.projectScreen == null,
        content = content,
    )
    // Exit confirmation dialog (D-52)
    if (showExitDialog) {
        val koin = getKoin()
        ExitDialog(
            onExit = { koin.getOrNull<io.github.alalkipgen.autoflow.platform.AppExit>()?.exit(); showExitDialog = false },
            onStay = { showExitDialog = false },
        )
    }
}

/** One project screen inside Studio v2; [go] moves to another one. */
@Composable
private fun V2ProjectScreen(screen: String, windowWidthDp: Float,
    backHandler: @Composable (enabled: Boolean, onBack: () -> Unit) -> Unit = { _, _ -> }, projectDir: String? = null, go: (String) -> Unit) {
    when (screen) {
        "Recap", "Classic Recap" -> io.github.alalkipgen.autoflow.ui.recap.RecapScreen(koinInject(), onGoToExport = { go("Export") })
        "Input" -> InputScreen(koinInject(), koinInject(), onGenerated = { go(SHOT_SHEET) })
        SHOT_SHEET -> {
            val fs = koinInject<io.github.alalkipgen.autoflow.core.io.FileSystem>()
            io.github.alalkipgen.autoflow.ui.shotsheet.ShotSheetScreen(
                storyboard = koinInject(), jobs = koinInject(), shots = koinInject(), refs = koinInject(), handoff = koinInject(),
                readBytes = { path -> runCatching { fs.read(path) }.getOrNull() },
                windowWidthDp = windowWidthDp,
                onGoToInput = { go("Input") },
                projectKey = projectDir,
                handleBack = backHandler,
            )
        }
        MV_CLASSIC -> MvClassicSteps(go)
        "Storyboard" -> StoryboardScreen(koinInject(), koinInject(), onGoToInput = { go("Input") })
        "Shots" -> io.github.alalkipgen.autoflow.ui.shots.ShotsScreen(koinInject())
        "References" -> {
            val fs = koinInject<io.github.alalkipgen.autoflow.core.io.FileSystem>()
            io.github.alalkipgen.autoflow.ui.references.ReferencesScreen(model = koinInject(), readBytes = { path -> runCatching { fs.read(path) }.getOrNull() })
        }
        "Flow Handoff" -> {
            val fs = koinInject<io.github.alalkipgen.autoflow.core.io.FileSystem>()
            io.github.alalkipgen.autoflow.ui.handoff.FlowHandoffScreen(model = koinInject(), readBytes = { path -> runCatching { fs.read(path) }.getOrNull() })
        }
        "Inbox" -> io.github.alalkipgen.autoflow.ui.inbox.InboxScreen(koinInject(), shared = koinInject())
        // F-6 (D-95): the Music Video before any render, as its own page and on top of Export.
        MV_PREVIEW -> {
            val model = koinInject<io.github.alalkipgen.autoflow.ui.export.ExportModel>()
            Column(Modifier.fillMaxSize().paneScroll(rememberScrollState()).padding(screenPadding).testTag("mv-preview-page")) {
                io.github.alalkipgen.autoflow.ui.export.MusicVideoPreview(model, koinInject<io.github.alalkipgen.autoflow.ui.export.MvCaptionsModel>(), io.github.alalkipgen.autoflow.ui.subtitles.moviePlayer(model.previewVlcDir()))
            }
        }
        "Export" -> {
            val model = koinInject<io.github.alalkipgen.autoflow.ui.export.ExportModel>()
            // Group 3 H (🆕-4): the glass Export cards over a sticky Preview 540p / Export 1080p bar.
            io.github.alalkipgen.autoflow.ui.export.MusicVideoExportScreen(model, livePreview = {
                io.github.alalkipgen.autoflow.ui.export.MusicVideoPreview(model, koinInject<io.github.alalkipgen.autoflow.ui.export.MvCaptionsModel>(), io.github.alalkipgen.autoflow.ui.subtitles.moviePlayer(model.previewVlcDir()))
            })
        }
        else -> ScreenPlaceholder(screen)
    }
}

/**
 * The classic Music Video steps for one release (5B-12; Group 3 I, sample 16): SHELL_CLASSIC_HINT as an info callout
 * over one glass list of the four classic screens (Storyboard film-slate purple, Shots note-pencil cyan, References
 * image blue, Flow handoff arrow-square-out lavender), each row one button with a caret-right; each opens its old
 * screen and Back returns here. The project bar's subtitle names the page, so the page has no title of its own.
 */
@Composable
internal fun MvClassicSteps(go: (String) -> Unit) {
    Column(Modifier.fillMaxSize().paneScroll(rememberScrollState()).padding(screenPadding).testTag("mv-classic-steps"),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        io.github.alalkipgen.autoflow.ui.components.GlassCallout(AfIcons.Fill.Info, My.breakSyllables(tr(UiText.SHELL_CLASSIC_HINT)),
            AutoFlowColors.Info, Modifier.testTag("mv-classic-hint"))
        val shape = GlassShapes.MenuRow
        Column(Modifier.fillMaxWidth().clip(shape).background(GlassColors.MenuRowFill).border(1.dp, GlassColors.MenuRowBorder, shape)) {
            MV_CLASSIC_SCREENS.forEachIndexed { i, s ->
                if (i > 0) io.github.alalkipgen.autoflow.ui.components.GlassListDivider()
                val (icon, tone) = classicStepTile(s)
                io.github.alalkipgen.autoflow.ui.components.GlassSettingsRow(My.screen(s), { go(s) },
                    leading = { io.github.alalkipgen.autoflow.ui.components.SoftTile(icon, tone) },
                    modifier = Modifier.testTag("mv-classic-${s.lowercase().replace(' ', '-')}"))
            }
        }
    }
}

/** A classic step's 34 dp tile (sample 16): its Fill icon and colour. */
private fun classicStepTile(screen: String): Pair<androidx.compose.ui.graphics.vector.ImageVector, Color> = when (screen) {
    "Storyboard" -> AfIcons.Fill.Film to GlassColors.ClassicStoryboard
    "Shots" -> AfIcons.Fill.NotePencil to GlassColors.ClassicShots
    "References" -> AfIcons.Fill.Image to GlassColors.ClassicRefs
    else -> AfIcons.Fill.ArrowSquareOut to GlassColors.ClassicHandoff
}

/**
 * Project header in Studio v2 (Group 3 A, 🆕-1): the glass top bar of the Recap / Dubbing editor — the back icon
 * (to Projects), the project name (17 sp bold, one line) over the current page (Muted), and ⋮ holding Classic steps
 * (right-click on the bar opens it too, DESIGN.md §9.8) — over one scrolling row of page chips with their icons
 * (DESIGN.md §9.2: wrapped rows plus a running job card left no room for the page at font 2.0). The Inbox chip shows
 * [inboxWaiting] (the shared files Inbox can move here, its "Move here (n)") as a cyan badge, none at 0 (🆕-16).
 */
@Composable
internal fun V2ProjectBar(projectName: String?, screens: List<String>, selected: String, onBack: () -> Unit, onSelect: (String) -> Unit,
    inboxWaiting: Int = 0) {
    val chips = screens.filter { it != MV_CLASSIC }
    val menu = MV_CLASSIC in screens
    var open by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth()
        .drawBehind {
            drawRect(Brush.verticalGradient(listOf(GlassColors.TopBarTop, GlassColors.TopBarBottom)))
            drawRect(GlassColors.TopBarLine, Offset(0f, size.height - 1.dp.toPx()), Size(size.width, 1.dp.toPx()))
        }
        .then(if (menu) Modifier.onSecondaryClick { open = true } else Modifier)
        .padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            GlassIconButton(AfIcons.Regular.Back, tr(UiText.PROJECTS_BACK), onBack, Modifier.testTag("mv-project-back"), size = GlassShapes.IconButtonHeader)
            Column(Modifier.weight(1f)) {
                projectName?.let { AfText(it, Modifier.semantics { contentDescription = it }, type = AfType.TopBarTitle, weight = FontWeight.Bold,
                    maxLines = 1, ellipsis = true) }
                AfText(My.breakSyllables(My.screen(selected)), color = AutoFlowColors.Muted, type = AfType.Caption)
            }
            if (menu) GlassIconButton(AfIcons.Regular.More, tr(UiText.V3_MORE_OPTIONS), { open = !open }, Modifier.testTag("mv-project-overflow"),
                size = GlassShapes.IconButtonHeader, selected = open)
        }
        // ⋮ (sample 15): Classic steps as a small glass button under the bar, like the Recap ⋮ actions (Group 2 D 25a).
        if (open) WrapRow(spacing = 8.dp) {
            GlassButton(My.screen(MV_CLASSIC), { open = false; onSelect(MV_CLASSIC) }, Modifier.testTag("mv-tab-${mvTabTag(MV_CLASSIC)}"),
                icon = AfIcons.Regular.Archive, small = true)
        }
        io.github.alalkipgen.autoflow.ui.components.FilterChipRow(chips.map { io.github.alalkipgen.autoflow.ui.components.FilterChipItem(
            My.screen(it), icon = mvTabIcon(it), tag = "mv-tab-${mvTabTag(it)}", badge = if (it == "Inbox") inboxWaiting else null) },
            chips.indexOf(selected), { onSelect(chips[it]) }, glass = true)
    }
}

/** A Music Video page's tag part: `mv-tab-input`, `mv-tab-shot-sheet`, …, `mv-tab-classic-steps`. */
internal fun mvTabTag(screen: String): String = screen.lowercase().replace(' ', '-')

/** A Music Video page chip's icon (Group 3 A 2). */
private fun mvTabIcon(screen: String): ImageVector? = when (screen) {
    "Input" -> AfIcons.Regular.PencilLine
    SHOT_SHEET -> AfIcons.Regular.Film
    "Inbox" -> AfIcons.Regular.TrayArrowDown
    MV_PREVIEW -> AfIcons.Regular.MonitorPlay
    "Export" -> AfIcons.Regular.Export
    else -> null
}

/**
 * Desktop window content: title bar with [providerStatus] (DESIGN.md §2), pipeline sidebar with [selected]
 * highlighted and [locks] (entry → what must be done first) dimmed, [top] (job banner, stepper) and [content].
 */
@Composable
fun AppShell(
    providerStatus: String,
    modifier: Modifier = Modifier,
    selected: String? = null,
    onSelect: (String) -> Unit = {},
    projectName: String? = null,
    locks: Map<String, String> = emptyMap(),
    top: @Composable () -> Unit = {},
    content: @Composable () -> Unit = {},
) {
    Column(modifier.fillMaxSize().background(AutoFlowColors.Background)) {
        TitleBar(providerStatus, projectName)
        Row(Modifier.fillMaxSize()) {
            Sidebar(selected, locks, onSelect)
            Column(Modifier.fillMaxSize()) {
                top()
                Box(Modifier.fillMaxWidth().weight(1f)) { content() }
            }
        }
    }
}

/** "Exit Auto Flow?" confirmation (D-52) as a glass dialog (Group 3 A 6, sample 04d): Stay = secondary, Exit = danger. */
@Composable
internal fun ExitDialog(onExit: () -> Unit, onStay: () -> Unit) {
    GlassDialog(onStay) {
        GlassDialogSurface(tr(UiText.EXIT_TITLE)) {
            AfText(My.breakSyllables(tr(UiText.EXIT_HINT)), color = AutoFlowColors.Muted)
            GlassDialogButtons(GlassDialogAction(tr(UiText.STAY), onStay), GlassDialogAction(tr(UiText.EXIT), onExit, ButtonKind.Danger))
        }
    }
}

/** Content for a sidebar entry whose screen is not built yet. */
@Composable
fun ScreenPlaceholder(name: String) {
    Column(Modifier.padding(screenPadding), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        AfText(My.screen(name), size = 18.sp, bold = true)
        AfText(tr(UiText.NOT_BUILT_YET), muted = true)
    }
}

@Composable
private fun TitleBar(providerStatus: String, projectName: String?) {
    Column(Modifier.fillMaxWidth()) {
        WrapRow(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 40.dp)
                .background(AutoFlowColors.TitleBar)
                .padding(horizontal = 16.dp, vertical = 8.dp),
            spacing = 10.dp,
        ) {
            AutoFlowLogo(22.dp)
            BasicText(
                text = "Auto Flow",
                style = TextStyle(
                    color = AutoFlowColors.Text,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.5.sp,
                ),
            )
            projectName?.let { AfText("·  $it", muted = true) }
            BasicText(providerStatus, style = TextStyle(color = AutoFlowColors.Muted, fontSize = 13.sp, fontFamily = LocalUiFontFamily.current))
        }
        Box(Modifier.fillMaxWidth().height(AutoFlowShapes.Border).background(AutoFlowColors.Line))
    }
}

@Composable
private fun Sidebar(selected: String?, locks: Map<String, String>, onSelect: (String) -> Unit) {
    var tapped by remember { mutableStateOf<String?>(null) }
    Row(Modifier.fillMaxHeight()) {
        BoxWithConstraints(Modifier.width(190.dp).fillMaxHeight().background(AutoFlowColors.Panel)) {
            Column(
                modifier = Modifier.fillMaxWidth().paneScroll(rememberScrollState()).heightIn(min = maxHeight)
                    .padding(horizontal = 10.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                SidebarSections.forEach { (section, items) ->
                    // DESIGN.md §2 / mockup: the System section sits at the bottom of the sidebar.
                    if (section == "System") Spacer(Modifier.weight(1f))
                    BasicText(
                        text = My.breakSyllables(My.screen(section).uppercase()),
                        modifier = Modifier.padding(start = 12.dp, top = 10.dp, bottom = 4.dp),
                        style = TextStyle(color = AutoFlowColors.Muted, fontSize = 10.sp, letterSpacing = 1.sp, fontFamily = LocalUiFontFamily.current),
                    )
                    items.forEach { item ->
                        val lock = locks[item]
                        SidebarItem(item, item == selected, lock, showLock = tapped == item) {
                            if (lock == null) {
                                tapped = null
                                onSelect(item)
                            } else {
                                tapped = item
                            }
                        }
                    }
                }
            }
        }
        Box(Modifier.width(AutoFlowShapes.Border).fillMaxHeight().background(AutoFlowColors.Line))
    }
}

/**
 * Selected: purple left bar + fading purple background, white text (mockup `.side a.on`). Locked ([lock] != null):
 * dimmed with a lock glyph; hovering or clicking shows [lock] instead of opening the screen (DESIGN.md §2).
 */
@Composable
private fun SidebarItem(name: String, selected: Boolean, lock: String?, showLock: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(8.dp)
    val lockedLabel = tr(UiText.LOCKED)
    val displayLabel = My.screen(name)
    val hover = remember { MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    Column {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(shape)
                .then(
                    if (selected) {
                        Modifier.background(Brush.horizontalGradient(listOf(AutoFlowColors.Purple.copy(alpha = 0.25f), Color.Transparent)))
                    } else {
                        Modifier
                    },
                )
                .hoverable(hover)
                .heightIn(min = 48.dp)
                .semantics { contentDescription = displayLabel }
                .selectable(selected = selected, role = Role.Tab, onClick = onClick)
                .then(if (lock != null) Modifier.semantics { stateDescription = lockedLabel } else Modifier)
                .height(IntrinsicSize.Min),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (selected) Box(Modifier.width(3.dp).fillMaxHeight().background(AutoFlowColors.Purple))
            val ink = when {
                selected -> Color.White
                lock != null -> AutoFlowColors.Muted.copy(alpha = 0.5f)
                else -> AutoFlowColors.Muted
            }
            BasicText(
                text = My.breakSyllables(displayLabel),
                modifier = Modifier.weight(1f).padding(start = if (selected) 9.dp else 12.dp, end = 6.dp, top = 9.dp, bottom = 9.dp),
                style = TextStyle(color = ink, fontSize = 13.sp, fontFamily = LocalUiFontFamily.current),
            )
            // Group 3 I (§3.1): the lock-simple icon, not the "🔒" glyph (the phone's More list keeps [LOCK_GLYPH]).
            if (lock != null) AfIcon(AfIcons.Regular.Lock, Modifier.padding(end = 8.dp), tint = ink, size = 14.dp)
        }
        if (lock != null && showLock) {
            AfText(lock, Modifier.testTag("classic-lock-$name").padding(start = 12.dp, end = 8.dp, bottom = 6.dp), size = 11.sp, color = AutoFlowColors.Amber)
        }
        // A hover hint must not move the rows under a stationary pointer while the sidebar scrolls.
        if (lock != null && hovered && !showLock) {
            Popup(alignment = Alignment.TopStart, offset = IntOffset(with(LocalDensity.current) { 190.dp.roundToPx() }, 0)) {
                AfText(My.breakSyllables(lock), Modifier.width(260.dp).background(AutoFlowColors.Panel)
                    .border(AutoFlowShapes.Border, AutoFlowColors.Line).padding(10.dp), size = 11.sp, color = AutoFlowColors.Amber)
            }
        }
    }
}

const val LOCK_GLYPH = "🔒"

/** Logo — gradient purple→cyan rounded square with a white play triangle (docs/DESIGN.md §1). */
@Composable
fun AutoFlowLogo(size: Dp, modifier: Modifier = Modifier) {
    Canvas(modifier.size(size)) {
        drawRoundRect(
            brush = Brush.linearGradient(listOf(AutoFlowColors.Purple, AutoFlowColors.Cyan)),
            cornerRadius = CornerRadius(this.size.minDimension * 0.27f),
        )
        val w = this.size.width
        val h = this.size.height
        val triangle = Path().apply {
            moveTo(w * 0.38f, h * 0.28f)
            lineTo(w * 0.38f, h * 0.72f)
            lineTo(w * 0.74f, h * 0.50f)
            close()
        }
        drawPath(triangle, Color.White)
    }
}

/** The desktop movie decoder's VLC folder (settings, else found); Android ignores it. */
@Composable
private fun subtitlesVlcDir(): String? {
    val media = koinInject<io.github.alalkipgen.autoflow.ui.media.MediaTools>()
    return remember(media) { media.vlcDir() }
}
