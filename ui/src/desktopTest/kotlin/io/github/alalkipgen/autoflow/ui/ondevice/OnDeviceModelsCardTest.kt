package io.github.alalkipgen.autoflow.ui.ondevice

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.ondevice.DeviceInfo
import io.github.alalkipgen.autoflow.core.ondevice.DeviceReader
import io.github.alalkipgen.autoflow.core.ondevice.GateScore
import io.github.alalkipgen.autoflow.core.ondevice.ModelFetch
import io.github.alalkipgen.autoflow.core.ondevice.ModelFile
import io.github.alalkipgen.autoflow.core.ondevice.ModelFiles
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModel
import io.github.alalkipgen.autoflow.core.ondevice.PhoneFigures
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModelStore
import io.github.alalkipgen.autoflow.ui.i18n.LocalUiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.UiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The download card says how the models fit this device; not enough memory or space turns Download off. Its ⓘ opens each
 * gated model's Detail sheet with the figures from its gate.
 */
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

    @Test fun theInfoButtonOpensTheDetailSheetWithTheGateFigures() = runDesktopComposeUiTest(width = 412, height = 1400) {
        val qwen = OnDeviceModel("qwen3-asr-0.6b", OnDeviceModel.ASR, "Qwen3-ASR 0.6B (int8)", languages = listOf("zh", "en", "ja", "ko"),
            files = listOf(ModelFile("q.onnx", "https://x/q", 987_000_000, "d".repeat(64))), gate = mapOf("zh" to "pass", "ko" to "below"),
            bench = mapOf("ko" to GateScore("CER", 5.9, 5.8, 2.8, "FLEURS test", 25, 25, 25),
                "zh" to GateScore("CER", 7.2, 10.9, 7.9, "FLEURS test", 25, 25, 25, 8)),
            peakRamMb = 2513, minutesPer10Min = 0.87, report = "docs/perf/on-device-asr-qwen3.md")
        val set = OnDeviceModelSet(OnDeviceModelStore(InMemoryFileSystem(), "/models", files), { listOf(qwen) },
            CoroutineScope(Dispatchers.Unconfined), DeviceReader { DeviceInfo(4 * gb, 2, 50 * gb) })
        setContent { CompositionLocalProvider(LocalUiLanguage provides UiLanguage.ENGLISH) { OnDeviceModelsCard(set, "Speech") } }
        onNodeWithTag("on-device-models-models-info").performClick()
        val t = "on-device-models-detail-qwen3-asr-0.6b"
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag(t).fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("$t-zh").assertTextEquals("ZH about 7 in 100 characters wrong (bar 10.9 · Gemini 7.9)")
        onNodeWithTag("$t-zh-timing").assertTextEquals("Timing: 25 / 25 lines start within 0.3 s. Gemini: 8 / 25.")
        onNodeWithTag("$t-zh-warn").assertDoesNotExist()
        onNodeWithTag("$t-zh-why").assertDoesNotExist()
        onNodeWithTag("$t-ko").assertTextEquals("KO about 6 in 100 characters wrong (bar 5.8 · Gemini 2.8)")
        onNodeWithTag("$t-ko-warn").assertTextEquals("Results may be wrong — check before you use it.")
        onNodeWithTag("$t-ko-why").assertTextEquals("Why ⚠: more mistakes than the bar allows.")
        onNodeWithTag("$t-test").assertTextEquals("FLEURS test, 25 clips, the same clips as Gemini")
        onNodeWithTag("$t-needs").assertTextEquals("download 987 MB · memory 2.5 GB · free storage 1.2 GB · 64-bit · works offline · free")
        onNodeWithTag("$t-device-slow").assertTextContains("4.3 GB RAM, 2 cores: may be slow", substring = true)
        onNodeWithTag("$t-speed").assertTextEquals("A 10-minute video takes under a minute on our test PC (a 4-core GitHub runner).")
        onNodeWithTag("$t-phone").assertTextEquals("Not tested on a phone yet.")
        onNodeWithTag("$t-report").assertTextEquals("How we measured: docs/perf/on-device-asr-qwen3.md")
    }

    @Test fun aWarningSaysWhetherTheWordsOrTheTimingAreBelow() {
        assertEquals(listOf(UiText.OD_DETAIL_WHY_TIMING), whyBelow(GateScore("WER", 3.2, 3.8, 2.9, timed = 20, lines = 25)), "within the bar, timing 80 %")
        assertEquals(listOf(UiText.OD_DETAIL_WHY_WORDS, UiText.OD_DETAIL_WHY_TIMING), whyBelow(GateScore("CER", 6.0, 5.8, timed = 20, lines = 25)))
        assertEquals(emptyList(), whyBelow(GateScore("CER", 5.0, 5.8, timed = 23, lines = 25)), "no reason shows in the score")
    }

    @Test fun aPhoneFigureShowsOnTheDetailSheetOnceMeasured() = runDesktopComposeUiTest(width = 412, height = 1400) {
        val measured = model.copy(phone = PhoneFigures("Pixel 7", 3.4, 1600), report = "")
        val set = OnDeviceModelSet(OnDeviceModelStore(InMemoryFileSystem(), "/models", files), { listOf(measured) },
            CoroutineScope(Dispatchers.Unconfined), DeviceReader { DeviceInfo(8 * gb, 8, 50 * gb) })
        setContent { CompositionLocalProvider(LocalUiLanguage provides UiLanguage.ENGLISH) { OnDeviceModelsCard(set, "Speech") } }
        onNodeWithTag("on-device-models-models-info").performClick()
        val t = "on-device-models-detail-${measured.id}"
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag(t).fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("$t-phone").assertTextEquals("On a phone (Pixel 7): 10 minutes ≈ 3 min · memory 1.6 GB.")
    }

    @Test fun aClonedVoiceShowsItsVoiceMatchAndThatItIsForComputersOnly() = runDesktopComposeUiTest(width = 412, height = 1400) {
        val clone = model.copy(id = "voxcpm2", task = OnDeviceModel.CLONE, name = "My voice (VoxCPM2)", languages = listOf("my"), gate = mapOf("my" to "below"),
            license = "Apache-2.0", source = "https://huggingface.co/openbmb/VoxCPM2",
            bench = mapOf("my" to GateScore("SER", 5.7, 4.6, test = "Voice Bench sentences", clips = 5, match = 0.75, matchBar = 0.52)), peakRamMb = 5139)
        val set = OnDeviceModelSet(OnDeviceModelStore(InMemoryFileSystem(), "/models", files), { listOf(clone) },
            CoroutineScope(Dispatchers.Unconfined), DeviceReader { DeviceInfo(16 * gb, 8, 50 * gb) })
        setContent { CompositionLocalProvider(LocalUiLanguage provides UiLanguage.ENGLISH) { OnDeviceModelsCard(set, "My voice") } }
        onNodeWithTag("on-device-models-models-info").performClick()
        val t = "on-device-models-detail-voxcpm2"
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag(t).fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("$t-my").assertTextEquals("MY about 6 in 100 syllables wrong (bar 4.6)")
        onNodeWithTag("$t-my-match").assertTextEquals("Sounds like the voice it was given: voice match 0.75 (bar 0.52).")
        onNodeWithTag("$t-my-warn").assertExists()
        onNodeWithTag("$t-my-why").assertTextEquals("Why ⚠: more mistakes than the bar allows.")
        onNodeWithTag("$t-phone").assertTextEquals("Computers only: it needs more memory than phones are given (over 3 GB).")
        onNodeWithTag("$t-source").assertTextEquals("Powered by My voice (VoxCPM2): https://huggingface.co/openbmb/VoxCPM2 (Apache-2.0).")
    }
}
