package io.github.alalkipgen.autoflow.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.model.Mode
import io.github.alalkipgen.autoflow.core.store.ProjectStore
import io.github.alalkipgen.autoflow.core.subtitles.TextChoice
import io.github.alalkipgen.autoflow.media.playback.MoviePhase
import io.github.alalkipgen.autoflow.media.playback.MovieSnapshot
import io.github.alalkipgen.autoflow.ui.components.LocalCompact
import io.github.alalkipgen.autoflow.ui.dubbing.DubScriptModel
import io.github.alalkipgen.autoflow.ui.dubbing.DubbingScreen
import io.github.alalkipgen.autoflow.ui.home.HomeScreen
import io.github.alalkipgen.autoflow.ui.i18n.LocalUiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.UiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.icons.AfIcons
import io.github.alalkipgen.autoflow.ui.projects.ProjectIndex
import io.github.alalkipgen.autoflow.ui.shell.ShellActions
import io.github.alalkipgen.autoflow.ui.shell.ShellShortcut
import io.github.alalkipgen.autoflow.ui.shell.StudioV2Dest
import io.github.alalkipgen.autoflow.ui.shell.StudioV2Shell
import io.github.alalkipgen.autoflow.ui.subtitles.SubtitlePlayer
import io.github.alalkipgen.autoflow.ui.subtitles.SubtitlesFixture
import io.github.alalkipgen.autoflow.ui.subtitles.SubtitlesFixture.Line
import io.github.alalkipgen.autoflow.ui.subtitles.SubtitlesScreen
import io.github.alalkipgen.autoflow.ui.theme.AutoFlowColors
import io.github.alalkipgen.autoflow.ui.theme.LocalUiFontFamily
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test

/**
 * The README's pictures (`docs/readme/`): the Burmese UI with fixture data only — made-up project names and lines, and a
 * drawn evening scene where the video plays. Runs only when `AUTOFLOW_README_SHOTS_DIR` is set; writes
 * `subtitles-desktop.png` (1440 × 900) and `home-phone.png`, `subtitles-phone.png`, `dubbing-phone.png` (360 dp drawn
 * at 2×). `tools/readme-shots.sh` runs it and turns them into the README's pictures.
 */
@OptIn(ExperimentalTestApi::class)
class ReadmeShotsTest {
    private val out = System.getenv("AUTOFLOW_README_SHOTS_DIR")?.let(::File)
    private val language = UiLanguage.BURMESE
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val actions = ShellActions({}, {}, listOf(
        ShellShortcut(UiText.MOVIE_RECAP, AfIcons.Duotone.Film, AutoFlowColors.PrimaryFill, "nav-create-recap") {},
        ShellShortcut(UiText.MUSIC_VIDEO, AfIcons.Duotone.Music, AutoFlowColors.Info, "nav-create-mv") {},
    ))
    private val lines = listOf(
        Line(1_000, 3_200, "The rain is coming.", "မိုးရွာတော့မယ်။"),
        Line(3_600, 6_000, "Let's go home before dark.", "မမှောင်ခင် အိမ်ပြန်ကြရအောင်။"),
        Line(6_400, 9_000, "I'll wait for you at the bridge.", "တံတားမှာ စောင့်နေမယ်နော်။"),
        Line(9_400, 11_400, "Don't forget the umbrella.", "ထီး မမေ့ခဲ့နဲ့။"),
        Line(12_000, 14_000, "See you tomorrow.", "မနက်ဖြန် ပြန်တွေ့မယ်။"),
    )

    /** Paused on the asked time over a drawn sky, sun and hills — a picture that is no one's footage. */
    private val evening: SubtitlePlayer = { _, req, m, report ->
        LaunchedEffect(req) { report(MovieSnapshot(positionMs = req.sourceMs, durationMs = 20_000, phase = MoviePhase.PAUSED)) }
        Canvas(m) {
            drawRect(Brush.verticalGradient(listOf(Color(0xFF1C2559), Color(0xFF7B4B8C), Color(0xFFE9895B), Color(0xFFF6C177))))
            drawCircle(Color(0xFFFFE2A8), size.minDimension * 0.1f, Offset(size.width * 0.66f, size.height * 0.62f))
            fun hill(top: Float, color: Color, shift: Float) = drawPath(Path().apply {
                moveTo(0f, size.height * (top + 0.08f))
                quadraticTo(size.width * (0.25f + shift), size.height * (top - 0.1f), size.width * 0.55f, size.height * top)
                quadraticTo(size.width * (0.8f + shift), size.height * (top + 0.08f), size.width, size.height * (top - 0.04f))
                lineTo(size.width, size.height); lineTo(0f, size.height); close()
            }, color)
            hill(0.66f, Color(0xFF4A2C55), 0f)
            hill(0.78f, Color(0xFF2A1A36), 0.1f)
            hill(0.9f, Color(0xFF150E1F), -0.05f)
        }
    }

    private fun shot(name: String, width: Int, phone: Boolean, ready: ComposeUiTest.() -> Unit = {}, content: @Composable () -> Unit) {
        val dir = assumeShots(out)
        val scale = if (phone) 2f else 1f
        runDesktopComposeUiTest(width = (width * scale).toInt(), height = ((if (phone) 760 else 900) * scale).toInt()) {
            setContent {
                CompositionLocalProvider(LocalCompact provides phone, LocalDensity provides Density(scale, 1f),
                    LocalUiLanguage provides language, LocalUiFontFamily provides BurmeseTestFont.family) { content() }
            }
            waitForIdle()
            ready()
            waitForIdle()
            ImageIO.write(onAllNodes(isRoot())[0].captureToImage().toAwtImage(), "png", File(dir.apply { mkdirs() }, "$name.png"))
        }
    }

    /** Home with every tool tile; the last made-up project (the Subtitles one) is in Continue editing. */
    @Test fun home() {
        val fs = InMemoryFileSystem(); val store = ProjectStore(fs); val index = ProjectIndex(fs, "/app/projects.json")
        listOf("ချစ်သူ့ ကမ္ဘာ" to Mode.MUSIC_VIDEO, "ညနေခင်း" to Mode.DUBBING, "မိုးရာသီ" to Mode.SUBTITLES).forEachIndexed { i, (name, mode) ->
            val dir = "/p/$i.autoflow"
            index.record(dir, (store.create(dir, name, mode) as CoreResult.Ok).value)
        }
        shot("home-phone", 360, phone = true) {
            StudioV2Shell(StudioV2Dest.HOME, {}, 0, 360f, actions = actions, ambient = true) {
                HomeScreen(recent = index.entries.value, jobs = emptyList(), onNewSubtitles = {}, onNewVoice = {}, onNewDubbing = {},
                    onQuickSubtitles = {}, onQuickDub = {})
            }
        }
    }

    /** The Subtitles editor in the Burmese view, line 3 selected and shown on the picture. */
    @Test fun subtitles() {
        for ((name, width, phone) in listOf(Triple("subtitles-desktop", 1440, false), Triple("subtitles-phone", 360, true))) {
            val f = SubtitlesFixture(lines, 20_000, "မိုးရာသီ", scope)
            f.editor.apply { open(); setView(TextChoice.BURMESE) }
            shot(name, width, phone, ready = {
                onNodeWithTag("subtitles-cues").performScrollToKey("c3")
                onNodeWithTag("subtitles-cue-c3").performMouseInput { click() }
                onNodeWithTag("subtitles-cues").performScrollToIndex(0)
            }) {
                StudioV2Shell(StudioV2Dest.PROJECTS, {}, 0, width.toFloat(), editor = true, actions = actions) {
                    SubtitlesScreen(f.model, f.session, f.editor, player = evening, onBack = {}, exporter = f.exporter(phone),
                        burner = f.burner(phone), translate = f.translate)
                }
            }
        }
    }

    /** Dubbing's Dub script: each line's subtitle and the Burmese words to speak, waiting for Approve. */
    @Test fun dubbing() {
        val f = SubtitlesFixture(lines, 20_000, "ညနေခင်း", scope, dub = true)
        shot("dubbing-phone", 360, phone = true,
            ready = { waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("dub-row-c1").fetchSemanticsNodes().isNotEmpty() } }) {
            StudioV2Shell(StudioV2Dest.PROJECTS, {}, 0, 360f, editor = true, actions = actions) {
                DubbingScreen(DubScriptModel(f.session, f.fs), f.model, f.session, f.editor, onBack = {}, player = evening)
            }
        }
    }
}
