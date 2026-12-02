package io.github.alalkipgen.autoflow.ui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import io.github.alalkipgen.autoflow.ai.fake.FakeTextProvider
import io.github.alalkipgen.autoflow.ai.storyboard.StoryboardGenerator
import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.model.Mode
import io.github.alalkipgen.autoflow.core.model.ProjectSettings
import io.github.alalkipgen.autoflow.core.store.ProjectStore
import io.github.alalkipgen.autoflow.core.workflow.Blocker
import io.github.alalkipgen.autoflow.ui.projects.CurrentProject
import io.github.alalkipgen.autoflow.ui.projects.OpenProject
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import io.github.alalkipgen.autoflow.ui.shell.ShellModel
import io.github.alalkipgen.autoflow.ui.storyboard.StoryboardService
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.test.resetMain
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.click
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import androidx.compose.ui.test.v2.runComposeUiTest
import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.JsonSchema
import io.github.alalkipgen.autoflow.ai.TextProvider
import io.github.alalkipgen.autoflow.ai.registry.aiModule
import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.platform.AppDirs
import io.github.alalkipgen.autoflow.platform.Clipboard
import io.github.alalkipgen.autoflow.platform.FilePicker
import io.github.alalkipgen.autoflow.platform.PlatformResult
import io.github.alalkipgen.autoflow.platform.SecureStorage
import io.github.alalkipgen.autoflow.platform.ToolLocator
import io.github.alalkipgen.autoflow.platform.UrlOpener
import io.github.alalkipgen.autoflow.ui.di.uiModule
import io.github.alalkipgen.autoflow.ui.projects.ProjectsScreen
import io.github.alalkipgen.autoflow.ui.settings.BundledConfig
import io.github.alalkipgen.autoflow.ui.settings.FakePicker
import io.github.alalkipgen.autoflow.ui.settings.FakeTools
import io.github.alalkipgen.autoflow.ui.settings.MemorySecureStorage
import io.github.alalkipgen.autoflow.ui.settings.SettingsStore
import io.github.alalkipgen.autoflow.ui.settings.TEST_MODELS_JSON
import io.github.alalkipgen.autoflow.ui.shell.App
import io.github.alalkipgen.autoflow.ui.shell.AppShell
import io.github.alalkipgen.autoflow.ui.shell.SidebarSections
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertIs
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module

/** Platform bindings with in-memory fakes, as an app module would provide them. */
fun fakePlatformModule(fs: InMemoryFileSystem = InMemoryFileSystem(), secrets: SecureStorage = MemorySecureStorage()) = module {
    single { AppDirs("/home/test/.autoflow") }
    single<FileSystem> { fs }
    single { secrets }
    single<Clipboard> { Clipboard { PlatformResult.Ok(Unit) } }
    single<UrlOpener> { UrlOpener { PlatformResult.Ok(Unit) } }
    single { BundledConfig { TEST_MODELS_JSON } }
    single<ToolLocator> { FakeTools() }
    single<FilePicker> { FakePicker() }
}

@OptIn(ExperimentalTestApi::class)
class AppShellSmokeTest {
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @kotlin.test.BeforeTest
    fun dispatcher() { kotlinx.coroutines.Dispatchers.setMain(kotlinx.coroutines.Dispatchers.Unconfined) }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @AfterTest
    fun tearDown() { stopKoin(); kotlinx.coroutines.Dispatchers.resetMain() }

    @Test
    fun theAppIsTheStudioShellWithNoFlag() = runComposeUiTest {
        startKoin { modules(fakePlatformModule(), uiModule, aiModule) }
        setContent { TestApp() }
        // F1 (D-194): no `studioV2` flag and no classic shell — Home is selected from the first frame.
        // Wide layouts intentionally show an icon-only rail. Assert the actual selected,
        // accessible destination, not a coincidentally matching Home-screen heading.
        onNodeWithContentDescription(io.github.alalkipgen.autoflow.ui.shell.StudioV2Dest.HOME.label).assertIsSelected().assertIsDisplayed()
        onNode(hasText("Dashboard") and isSelectable()).assertDoesNotExist()
    }

    @Test
    fun shellShowsTitleBarAndPipelineSidebar() = runComposeUiTest {
        setContent { AppShell(providerStatus = "status text") }
        onNodeWithText("Auto Flow").assertExists()
        onNodeWithText("status text").assertExists()
        SidebarSections.flatMap { it.second }.forEach { onNodeWithText(it).assertExists() }
    }

    @Test
    fun wiredAppStartsInFakeModeAndFollowsTheSetting() = runComposeUiTest {
        val koin = startKoin { modules(fakePlatformModule(), uiModule, aiModule) }.koin
        setContent { TestApp() }
        onNodeWithTag("home-ai-warning").assertExists()
        onNodeWithText(UiText.AI_FAKE.en).assertExists()
        koin.get<SettingsStore>().update { it.copy(useFakeProviders = false) }
        waitForIdle()
        onNodeWithText(UiText.AI_FAKE.en).assertDoesNotExist()
        onNodeWithText(UiText.AI_NO_KEY.en).assertExists()
    }

    @Test
    fun fakeTextProviderAnswersOfflineThroughTheGraph() = runTest {
        val koin = startKoin { modules(fakePlatformModule(), uiModule, aiModule) }.koin
        val schema = JsonSchema(buildJsonObject { put("type", "object") })
        assertIs<AiResult.Ok<*>>(koin.get<TextProvider>().json("hello", schema))
    }

    @Test
    fun projectsScreenRenders() = runComposeUiTest {
        setContent { ProjectsScreen() }
        onNodeWithText("Projects").assertExists()
    }
}
