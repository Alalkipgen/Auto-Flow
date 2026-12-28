package io.github.alalkipgen.autoflow.ui.settings

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.Usage
import io.github.alalkipgen.autoflow.ai.usage.UsageCounter
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.platform.FilePicker
import io.github.alalkipgen.autoflow.platform.PlatformResult
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

/** A file picked for a setting that is only the picker's temporary copy is kept in the app folder. */
class SettingsPickedFilesTest {
    private val fs = InMemoryFileSystem()
    private val settings = SettingsStore(fs, "/app/settings.json")
    private val picker = FakePicker()

    /** Like Android: every file under the cache is the picker's temporary copy. */
    private val cachePicker = object : FilePicker by picker {
        override fun isTemporaryCopy(path: String) = path.startsWith("/cache/filepicker/")
    }

    private fun model() = SettingsModel(
        settings, MemorySecureStorage(), ProviderStatusModel(settings, MemorySecureStorage()), UsageCounter(fs, "/app/usage.json"),
        loadModelConfig(fs, null) { TEST_MODELS_JSON }, FakeTools(), cachePicker, { PlatformResult.Ok(Unit) },
        { AiResult.Ok(Unit, Usage(model = "gemini-x", latencyMs = 1)) },
        keptFiles = SettingsFiles(fs, "/app"),
    )

    private fun picked(path: String, bytes: ByteArray) {
        fs.createDirectories(path.substringBeforeLast('/'))
        fs.writeDurably(path, bytes)
    }

    @Test fun addedFontsAreCopiedOutOfTheCacheAndTheSameFontStaysOne() = runTest {
        val m = model()
        picked("/cache/filepicker/1.ttf", byteArrayOf(1, 2, 3))
        picked("/cache/filepicker/2.ttf", byteArrayOf(1, 2, 3))
        picked("/cache/filepicker/3.otf", byteArrayOf(4))
        picker.files = listOf("/cache/filepicker/1.ttf", "/cache/filepicker/3.otf")
        m.addFonts()
        picker.files = listOf("/cache/filepicker/2.ttf")
        m.addFonts()

        val kept = settings.state.value.fontPaths
        assertEquals(2, kept.size)
        assertTrue(kept.all { it.startsWith("/app/added-fonts/") }, kept.toString())
        assertContentEquals(byteArrayOf(1, 2, 3), fs.read(kept[0]))
        assertTrue(kept[1].endsWith(".otf"))
    }

    @Test fun thePickedModelsConfigIsCopiedIntoTheAppFolder() = runTest {
        picked("/cache/filepicker/1.json", "{}".encodeToByteArray())
        picker.files = listOf("/cache/filepicker/1.json")
        model().browseModelsConfig()

        assertEquals("/app/models-config.json", settings.state.value.modelsConfigPath)
        assertEquals("{}", fs.read("/app/models-config.json").decodeToString())
    }

    @Test fun aFileTheUserOwnsKeepsItsOwnPath() = runTest {
        picker.files = listOf("/home/me/fonts/Pyidaungsu.ttf")
        model().addFonts()
        assertEquals(listOf("/home/me/fonts/Pyidaungsu.ttf"), settings.state.value.fontPaths)
    }

    @Test fun aCopyThatFailsSavesNothingAndSaysSo() = runTest {
        picker.files = listOf("/cache/filepicker/gone.json")
        val m = model()
        m.browseModelsConfig()
        assertNull(settings.state.value.modelsConfigPath)
        assertEquals(UiText.CANNOT_READ_FILE, m.state.value.notice?.key)
    }
}
