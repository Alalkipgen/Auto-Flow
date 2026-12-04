package io.github.alalkipgen.autoflow.android

import io.github.alalkipgen.autoflow.ai.recap.ScriptPace
import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.platform.AppDirs
import io.github.alalkipgen.autoflow.platform.JvmFs
import io.github.alalkipgen.autoflow.ui.di.uiModule
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.koin.dsl.koinApplication
import org.koin.dsl.module

/**
 * Write script's pace on Android: the shared `uiModule` keeps ✨ Write script's measured pace under the app's own files folder
 * (`filesDir/autoflow/script-pace.json`, the same `AppDirs` as `androidModule`), so it survives a restart.
 */
class AndroidScriptPaceTest {
    private val tmp = Files.createTempDirectory("af-android").toFile()
    private val files = File(tmp, "files")

    @AfterTest
    fun tearDown() {
        tmp.deleteRecursively()
    }

    private fun graph() = koinApplication {
        modules(module {
            single { androidAppDirs(files, File(tmp, "external")) }
            single<FileSystem> { JvmFs() }
        }, uiModule)
    }

    @Test
    fun appFilesAndProjectsGoWhereAndroidKeepsThem() {
        val dirs = androidAppDirs(files, null)
        assertEquals(File(files, "autoflow").path.replace('\\', '/'), dirs.root)
        assertEquals(File(files, "projects").path.replace('\\', '/'), dirs.projectsHome)
        assertEquals(File(tmp, "external/projects").path.replace('\\', '/'), androidAppDirs(files, File(tmp, "external")).projectsHome)
    }

    @Test
    fun theMeasuredPaceIsSavedInTheAppFilesFolderAndReadAfterARestart(): Unit = runBlocking {
        val first = graph()
        first.koin.get<ScriptPace>().record("gemini-3.5-flash", 300, 41_000)
        val path = first.koin.get<AppDirs>().scriptPace
        first.close()
        assertTrue(File(files, "autoflow/script-pace.json").isFile, path)
        val again = graph()
        assertEquals(100.0, again.koin.get<ScriptPace>().msPerSecond())
        again.close()
    }
}
