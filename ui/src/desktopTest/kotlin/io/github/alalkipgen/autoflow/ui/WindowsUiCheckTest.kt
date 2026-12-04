package io.github.alalkipgen.autoflow.ui

import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import io.github.alalkipgen.autoflow.ui.shell.StudioV2Dest
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import io.github.alalkipgen.autoflow.platform.AppDirs
import org.koin.dsl.module
import io.github.alalkipgen.autoflow.ai.registry.aiModule
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.model.Mode
import io.github.alalkipgen.autoflow.core.store.ProjectStore
import io.github.alalkipgen.autoflow.ui.di.uiModule
import io.github.alalkipgen.autoflow.ui.projects.CurrentProject
import io.github.alalkipgen.autoflow.ui.projects.DashboardModel
import io.github.alalkipgen.autoflow.ui.shell.App
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertNotNull
import org.jetbrains.skia.FontMgr
import org.jetbrains.skia.FontStyle
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin

/**
 * Checks that need a real desktop OS. The Windows CI job sets `AUTOFLOW_EXPECT_MYANMAR_FONT=1` (the font check must
 * pass) and `AUTOFLOW_SCREENSHOTS_DIR` (PNGs uploaded as a workflow artifact), so the UI can be reviewed without a PC.
 */
@OptIn(ExperimentalTestApi::class, kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class WindowsUiCheckTest {
    @kotlin.test.BeforeTest
    fun dispatcher() { kotlinx.coroutines.Dispatchers.setMain(kotlinx.coroutines.Dispatchers.Unconfined) }

    @AfterTest
    fun tearDown() { stopKoin(); kotlinx.coroutines.Dispatchers.resetMain() }

    @Test
    fun systemFontFallbackCoversMyanmar() {
        val face = FontMgr.default.matchFamilyStyleCharacter(null, FontStyle.NORMAL, arrayOf("my"), 'က'.code)
        println("Myanmar fallback font: ${face?.familyName ?: "none"}")
        if (System.getenv("AUTOFLOW_EXPECT_MYANMAR_FONT") == "1") assertNotNull(face, "No system font covers Myanmar (U+1000)")
    }

    @Test
    fun screenshotsOfTheMainScreens() {
        val dir = System.getenv("AUTOFLOW_SCREENSHOTS_DIR")?.let(::File) ?: return
        dir.mkdirs()
        runComposeUiTest {
            val fs = InMemoryFileSystem()
            val koin = startKoin { modules(fakePlatformModule(fs), uiModule, aiModule, fakeAiModule()) }.koin
            val store = koin.get<ProjectStore>()
            store.create("D:/Videos/မိုးရေစက်.autoflow", "မိုးရေစက် (Rain drops)", Mode.MUSIC_VIDEO)
            store.create("D:/Videos/ကျွန်တော့်ညများ.autoflow", "ကျွန်တော် မိုးရွာနေတဲ့ ညမှာ", Mode.MUSIC_VIDEO)
            store.create("E:/USB/Gone.autoflow", "Gone", Mode.MUSIC_VIDEO)
            val dashboard = koin.get<DashboardModel>()
            listOf("E:/USB/Gone.autoflow", "D:/Videos/ကျွန်တော့်ညများ.autoflow", "D:/Videos/မိုးရေစက်.autoflow").forEach(dashboard::open)
            fs.atomicMove("E:/USB/Gone.autoflow/project.json", "E:/moved.json")
            koin.get<CurrentProject>().set(null)
            setContent { TestApp() }
            screens(dir, "")
        }
    }

    /**
     * The same screens at a Redmi Note 13 Pro's 412 dp width (DESIGN.md), drawn at 2× so the PNGs read like the
     * phone; projects live in a projects home as on Android.
     */
    @Test
    fun phoneScreenshots() {
        val dir = System.getenv("AUTOFLOW_SCREENSHOTS_DIR")?.let(::File) ?: return
        dir.mkdirs()
        runDesktopComposeUiTest(width = 824, height = 1830) {
            val koin = startKoin {
                allowOverride(true)
                modules(
                    fakePlatformModule(InMemoryFileSystem()),
                    module { single { AppDirs("/data/app", projectsHome = "/data/app/projects") } },
                    uiModule,
                    aiModule, fakeAiModule(),
                )
            }.koin
            val dashboard = koin.get<DashboardModel>()
            val home = koin.get<AppDirs>().projectsHome!!
            dashboard.createMusicVideo(home, "ကျွန်တော် မိုးရွာနေတဲ့ ညမှာ")
            dashboard.createMusicVideo(home, "မိုးရေစက် (Rain drops)")
            koin.get<CurrentProject>().set(null)
            setContent { CompositionLocalProvider(LocalDensity provides Density(2f)) { TestApp() } }
            screens(dir, "phone-")
        }
    }

    /** Studio v2 (the only shell): Home → Projects → Library → Jobs → Settings → a project's first screen. */
    private fun ComposeUiTest.screens(dir: File, prefix: String) {
        save(dir, "${prefix}home")
        listOf(StudioV2Dest.PROJECTS, StudioV2Dest.LIBRARY, StudioV2Dest.JOBS).forEach { dest ->
            onNodeWithContentDescription(dest.label).performClick()
            save(dir, prefix + dest.name.lowercase())
        }
        onNodeWithContentDescription(StudioV2Dest.HOME.label).performClick()
        onNodeWithTag("home-settings").performClick()
        save(dir, "${prefix}settings")
    }

    private fun ComposeUiTest.save(dir: File, name: String) {
        waitForIdle()
        ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File(dir, "$name.png"))
    }
}
