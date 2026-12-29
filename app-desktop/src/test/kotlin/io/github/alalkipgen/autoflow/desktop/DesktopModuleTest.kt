package io.github.alalkipgen.autoflow.desktop

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.JsonSchema
import io.github.alalkipgen.autoflow.ai.TextProvider
import io.github.alalkipgen.autoflow.ai.fake.FakeTextProvider
import io.github.alalkipgen.autoflow.ai.recap.RecapBrief
import io.github.alalkipgen.autoflow.ai.recap.RecapScriptGenerator
import io.github.alalkipgen.autoflow.ai.recap.SceneBrief
import io.github.alalkipgen.autoflow.ai.recap.ScriptPace
import io.github.alalkipgen.autoflow.core.recap.RecapStyle
import io.github.alalkipgen.autoflow.ai.registry.aiModule
import io.github.alalkipgen.autoflow.platform.AppDirs
import io.github.alalkipgen.autoflow.ui.di.uiModule
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.media.render.RenderQueue
import io.github.alalkipgen.autoflow.ui.export.ExportModel
import io.github.alalkipgen.autoflow.ui.media.InProcessRenderQueue
import io.github.alalkipgen.autoflow.ui.input.InputModel
import io.github.alalkipgen.autoflow.ui.settings.LoadedModelConfig
import io.github.alalkipgen.autoflow.ui.settings.AppInfo
import io.github.alalkipgen.autoflow.ui.settings.ProviderStatusModel
import java.nio.file.Files
import kotlin.io.path.deleteRecursively
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import org.koin.core.module.Module
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import io.github.alalkipgen.autoflow.core.recap.AiJobRunner
import io.github.alalkipgen.autoflow.ui.jobs.DesktopAiJobRunner
import io.github.alalkipgen.autoflow.ui.projects.DashboardModel

/** The real desktop graph (JvmFs, DPAPI or Unsupported, bundled models.json) in a temporary `autoflow.home`. */
class DesktopModuleTest {
    private val home = Files.createTempDirectory("autoflow-home")
    private val graphs = mutableListOf<org.koin.core.KoinApplication>()
    private val app = graph()

    /** The desktop graph, with [extra] modules listed last (they replace what the app binds). */
    private fun graph(vararg extra: Module) = run {
        System.setProperty(AppDirs.HOME_OVERRIDE_PROPERTY, home.toString())
        koinApplication { modules(listOf(desktopModule(), uiModule, aiModule) + extra) }.also { graphs += it }
    }

    @OptIn(kotlin.io.path.ExperimentalPathApi::class)
    @AfterTest
    fun tearDown() {
        graphs.forEach { it.close() }
        System.clearProperty(AppDirs.HOME_OVERRIDE_PROPERTY)
        home.deleteRecursively()
    }

    @Test
    fun graphResolvesWithTheBundledModelConfigAndAsksForAKey(): Unit = runBlocking {
        val models = app.koin.get<LoadedModelConfig>()
        assertEquals(LoadedModelConfig.BUNDLED, models.source)
        assertNull(models.problem)
        assertTrue(models.config.text.candidates.isNotEmpty())
        // A fresh install has no key: Home asks for one (the key is kept with DPAPI, so only Windows can save it).
        val windows = System.getProperty("os.name").lowercase().contains("win")
        val asks = if (windows) UiText.AI_NO_KEY else UiText.AI_WINDOWS
        assertEquals(asks.en, app.koin.get<ProviderStatusModel>().currentWarning())
        val answer = app.koin.get<TextProvider>().json("hello", JsonSchema(JsonObject(emptyMap())))
        assertEquals("no_api_key", assertIs<AiResult.Failed>(answer).code, "the app never answers offline")
        assertEquals(home.toString().replace('\\', '/'), app.koin.get<AppDirs>().root)
        assertNull(app.koin.get<InputModel>().state.value.projectName, "no project open yet")
        assertNull(app.koin.get<ExportModel>().state.value.projectName, "Export resolves")
        assertIs<InProcessRenderQueue>(app.koin.get<RenderQueue>(), "Export renders on the desktop")
        val info = app.koin.get<AppInfo>()
        assertEquals(javaClass.getResource("/config/build.txt")!!.readText().trim(), info.version)
        assertTrue(info.version.startsWith("1.2.0 ("))
        assertNull(info.onVersionLongPress, "Android-only Self-test must not become an inert desktop action")
    }

    /** Write script's pace on Windows and Linux: the graph's ✨ Write script uses the pace kept in `~/.autoflow/script-pace.json`. */
    @Test
    fun recapScriptUsesThePaceKeptInTheAppFolder(): Unit = runBlocking {
        val app = graph(module { single<TextProvider> { FakeTextProvider() } })
        app.koin.get<ScriptPace>().record("gemini-3.5-flash", 300, 71_000) // 200 ms per second of scenes
        val file = java.io.File(app.koin.get<AppDirs>().scriptPace)
        assertEquals(home.resolve("script-pace.json").toFile().canonicalPath, file.canonicalPath)
        assertTrue(file.isFile)
        // 600 s of scenes would be one request, but at this pace it would take ~131 s: parts of one 100 s scene each.
        val brief = RecapBrief("Rain", "", RecapStyle.PLAIN, List(6) { SceneBrief(it * 100_000L, (it + 1) * 100_000L) })
        val totals = mutableListOf<Int>()
        val r = app.koin.get<RecapScriptGenerator>().write(brief) { _, _, parts -> totals += parts }
        assertEquals(6, assertIs<AiResult.Ok<List<String>>>(r).value.size)
        assertEquals(List(6) { 6 }, totals)
    }

    /** `--render`: no AI job runner is made, not even by the screens' models that would use one. */
    @Test
    fun theRenderGraphHasNoAiJobRunner() {
        assertIs<DesktopAiJobRunner>(app.koin.getOrNull<AiJobRunner>(), "the window's app resumes jobs")
        System.setProperty(AppDirs.HOME_OVERRIDE_PROPERTY, home.toString())
        val render = koinApplication { modules(desktopModule(startAiJobs = false), uiModule, aiModule) }.also { graphs += it }.koin
        render.get<DashboardModel>()
        assertNull(render.getOrNull<AiJobRunner>())
    }
}
