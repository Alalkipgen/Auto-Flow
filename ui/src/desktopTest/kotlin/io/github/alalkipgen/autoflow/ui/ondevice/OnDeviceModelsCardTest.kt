package io.github.alalkipgen.autoflow.ui.ondevice

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.ondevice.DeviceInfo
import io.github.alalkipgen.autoflow.core.ondevice.DeviceReader
import io.github.alalkipgen.autoflow.core.ondevice.ModelFetch
import io.github.alalkipgen.autoflow.core.ondevice.ModelFile
import io.github.alalkipgen.autoflow.core.ondevice.ModelFiles
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModel
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModelStore
import io.github.alalkipgen.autoflow.ui.i18n.LocalUiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.UiLanguage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlin.test.Test

/** The download card says how the models fit this device; not enough memory or space turns Download off (Final Plan G6). */
@OptIn(ExperimentalTestApi::class)
class OnDeviceModelsCardTest {
    private val gb = 1024L * 1024 * 1024
    private val model = OnDeviceModel("parakeet", OnDeviceModel.ASR, files = listOf(ModelFile("m.onnx", "https://x/m", 661_000_000, "c".repeat(64))),
        peakRamMb = 1382)
    private val files = object : ModelFiles {
        override suspend fun download(url: String, to: String, bytes: Long, sha256: String, progress: (Long) -> Unit) = ModelFetch.Failed("not in this test")
        override fun deleteDir(dir: String) = true
    }

    private fun set(device: DeviceInfo) = OnDeviceModelSet(OnDeviceModelStore(InMemoryFileSystem(), "/models", files), { listOf(model) },
        CoroutineScope(Dispatchers.Unconfined), DeviceReader { device })

    @Test fun aDeviceBelowThePeakShowsWhyAndCannotStartTheDownload() = runDesktopComposeUiTest(width = 412, height = 600) {
        setContent { CompositionLocalProvider(LocalUiLanguage provides UiLanguage.ENGLISH) { OnDeviceModelsCard(set(DeviceInfo(1 * gb, 8, 50 * gb)), "Speech") } }
        onNodeWithTag("on-device-models-device-no_memory").assertTextContains("not enough memory (needs 1.4 GB)", substring = true)
        onNodeWithTag("on-device-models-download").assertIsNotEnabled()
    }

    @Test fun twoCoresMayBeSlowButTheDownloadStaysOn() = runDesktopComposeUiTest(width = 412, height = 600) {
        setContent { CompositionLocalProvider(LocalUiLanguage provides UiLanguage.ENGLISH) { OnDeviceModelsCard(set(DeviceInfo(4 * gb, 2, 50 * gb)), "Speech") } }
        onNodeWithTag("on-device-models-device-slow").assertTextContains("4.3 GB RAM, 2 cores: may be slow", substring = true)
        onNodeWithTag("on-device-models-download").assertIsEnabled()
    }

    @Test fun tooLittleFreeSpaceSaysHowMuchIsNeeded() = runDesktopComposeUiTest(width = 412, height = 600) {
        setContent { CompositionLocalProvider(LocalUiLanguage provides UiLanguage.ENGLISH) { OnDeviceModelsCard(set(DeviceInfo(8 * gb, 8, 500_000_000)), "Speech") } }
        onNodeWithTag("on-device-models-device-no_storage").assertTextContains("needs 793 MB, 500 MB free", substring = true)
        onNodeWithTag("on-device-models-download").assertIsNotEnabled()
    }
}
