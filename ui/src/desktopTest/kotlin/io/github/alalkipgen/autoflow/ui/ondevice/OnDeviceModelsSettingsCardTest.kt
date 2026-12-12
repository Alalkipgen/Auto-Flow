package io.github.alalkipgen.autoflow.ui.ondevice

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.ondevice.ModelFetch
import io.github.alalkipgen.autoflow.core.ondevice.ModelFile
import io.github.alalkipgen.autoflow.core.ondevice.ModelFiles
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceCatalog
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModel
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModelStore
import io.github.alalkipgen.autoflow.ui.i18n.LocalUiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.UiLanguage
import kotlinx.coroutines.runBlocking
import kotlin.test.Test

/** Settings → Models → On-device models: size and state per model; Remove asks with the size once more, then frees it. */
@OptIn(ExperimentalTestApi::class)
class OnDeviceModelsSettingsCardTest {
    private val fs = InMemoryFileSystem()
    private val files = object : ModelFiles {
        override suspend fun download(url: String, to: String, bytes: Long, sha256: String, progress: (Long) -> Unit): ModelFetch {
            fs.writeDurably(to, ByteArray(bytes.toInt())); return ModelFetch.Done
        }
        override fun deleteDir(dir: String): Boolean { fs.list(dir).forEach { fs.deleteFile("$dir/$it") }; return true }
    }
    private val store = OnDeviceModelStore(fs, "/models", files)
    private val sha = "c".repeat(64)
    private val nara = OnDeviceModel("nara-sar", OnDeviceModel.ASR, "Nara SAR (int8)", files = listOf(ModelFile("n.onnx", "https://x/n", 3_000, sha)),
        gate = mapOf("my" to "default"))
    /** A speech model pinned only for its gate run (no verdict): listed only once it is on the disk. */
    private val gateOnly = OnDeviceModel("qwen3-asr-1.7b", OnDeviceModel.ASR, "Qwen3-ASR 1.7B", files = listOf(ModelFile("q.onnx", "https://x/q", 5_000, sha)))
    private val vad = OnDeviceModel("silero-vad", OnDeviceModel.VAD, "Silero VAD", files = listOf(ModelFile("v.onnx", "https://x/v", 2_000, sha)))

    @Test fun removeAsksWithTheSizeThenFreesTheModel() = runDesktopComposeUiTest(width = 412, height = 700) {
        runBlocking { store.fetch(nara) }
        val manager = OnDeviceModelsManager(store, { OnDeviceCatalog(models = listOf(nara, vad, gateOnly)) })
        setContent { CompositionLocalProvider(LocalUiLanguage provides UiLanguage.ENGLISH) { OnDeviceModelsSettingsCard(manager) } }
        onNodeWithTag("on-device-state-nara-sar").assertTextContains("Downloaded · 3 KB")
        onNodeWithTag("on-device-state-silero-vad").assertTextContains("Not downloaded · 2 KB")
        onNodeWithTag("on-device-remove-silero-vad").assertDoesNotExist()
        onNodeWithTag("on-device-row-qwen3-asr-1.7b").assertDoesNotExist()
        onNodeWithTag("on-device-used").assertTextContains("use 3 KB", substring = true)

        onNodeWithTag("on-device-remove-nara-sar").assertTextContains("Remove").performClick()
        onNodeWithTag("on-device-remove-nara-sar").assertTextContains("Remove 3 KB").performClick()
        onNodeWithTag("on-device-state-nara-sar").assertTextContains("Not downloaded · 3 KB")
        onNodeWithTag("on-device-remove-nara-sar").assertDoesNotExist()
        onNodeWithTag("on-device-used").assertTextContains("use 0 KB", substring = true)
    }
}
