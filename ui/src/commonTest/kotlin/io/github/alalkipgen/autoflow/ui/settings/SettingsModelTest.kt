package io.github.alalkipgen.autoflow.ui.settings

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.Usage
import io.github.alalkipgen.autoflow.ai.usage.UsageCounter
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.model.Ratio
import io.github.alalkipgen.autoflow.media.tool.ToolExec
import io.github.alalkipgen.autoflow.media.tool.ToolRunner
import io.github.alalkipgen.autoflow.platform.PlatformResult
import io.github.alalkipgen.autoflow.platform.SecretNames
import io.github.alalkipgen.autoflow.platform.SecureStorage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class SettingsModelTest {
    private val fs = InMemoryFileSystem()
    private val settings = SettingsStore(fs, "/a/settings.json")
    private val secrets = MemorySecureStorage()
    private val status = ProviderStatusModel(settings, secrets)
    private val usage = UsageCounter(fs, "/a/usage.json")
    private val tools = FakeTools()
    private val picker = FakePicker()
    private val opened = mutableListOf<String>()
    private var testResult: AiResult<Unit> = AiResult.Ok(Unit, Usage(model = "gemini-x", latencyMs = 1))

    private fun model(storage: MemorySecureStorage = secrets) = SettingsModel(
        settings, storage, ProviderStatusModel(settings, storage), usage, loadModelConfig(fs, null) { TEST_MODELS_JSON },
        tools, picker, { opened += it; PlatformResult.Ok(Unit) }, { testResult },
    )

    @Test
    fun bundledToolsReportWhetherTheApkHasFfmpeg() {
        assertEquals(false, model().state.value.toolsBundled)
        val apk = FakeTools(ffmpeg = "/lib/libffmpeg.so", bundled = true)
        fun bundled() = SettingsModel(settings, secrets, status, usage, loadModelConfig(fs, null) { TEST_MODELS_JSON }, apk, picker,
            { PlatformResult.Ok(Unit) }, { testResult }).state.value
        assertEquals(true, bundled().toolsBundled)
        assertEquals(true, bundled().ffmpegFound)
        apk.ffmpeg = null
        assertEquals(false, bundled().ffmpegFound)
    }

    @Test
    fun keyIsSavedMaskedAndRemoved() {
        val m = SettingsModel(settings, secrets, status, usage, loadModelConfig(fs, null) { TEST_MODELS_JSON }, tools, picker,
            { PlatformResult.Ok(Unit) }, { testResult })
        m.saveKey("   ")
        assertEquals("Enter a key first", m.state.value.message)
        assertEquals(KeyState.MISSING, m.state.value.keyState)

        m.saveKey("  test-key-not-real ")
        assertEquals("test-key-not-real", secrets.values[SecretNames.GEMINI_API_KEY])
        assertEquals(KeyState.SET, m.state.value.keyState)
        assertEquals("••••real", m.state.value.maskedKey)
        assertNull(status.currentWarning(), "Home's AI warning refreshed")

        m.removeKey()
        assertEquals(KeyState.MISSING, m.state.value.keyState)
        assertNull(m.state.value.maskedKey)
        assertEquals("Gemini API ● No key", status.currentWarning())
    }

    /** More Gemini keys: saved into slots 2–5 in order, masked, counted per key, marked when refused, at most five. */
    @Test
    fun moreGeminiKeysAreSavedInOrderMaskedCountedAndRefusedKeysAreMarked() = runTest {
        val keys = io.github.alalkipgen.autoflow.ai.retry.GeminiKeys({ (1..5).map { secrets.values[SecretNames.geminiKey(it)] } })
        val m = SettingsModel(settings, secrets, status, usage, loadModelConfig(fs, null) { TEST_MODELS_JSON }, tools, picker,
            { PlatformResult.Ok(Unit) }, { testResult }, geminiKeys = keys)
        m.saveKey("first-key-0001")
        m.saveMoreKey(" second-key-0002 ")
        m.saveMoreKey("third-key-0003")
        assertEquals("second-key-0002", secrets.values["gemini.apiKey.2"])
        assertEquals("third-key-0003", secrets.values["gemini.apiKey.3"])
        assertEquals(listOf(SavedGeminiKey(2, "••••0002"), SavedGeminiKey(3, "••••0003")), m.state.value.moreKeys)
        m.saveMoreKey("second-key-0002")
        assertEquals("This key is already saved.", m.state.value.message)

        usage.record("m", 1)
        usage.record("m", 3)
        usage.record("m", 3)
        m.refreshUsage()
        assertEquals(mapOf(1 to 1, 3 to 2), m.state.value.usageByKey)

        keys.refuse(io.github.alalkipgen.autoflow.ai.retry.KeySlot(3, "third-key-0003"))
        m.refresh()
        assertEquals(listOf(false, true), m.state.value.moreKeys.map { it.refused })
        assertEquals(setOf(3), keys.refusedSlots())
        m.removeMoreKey(3)
        m.saveMoreKey("third-key-0003")
        assertEquals(emptySet(), keys.refusedSlots(), "saved again: tried again")
        m.removeMoreKey(2)
        m.saveMoreKey("fourth-key-0004")
        assertEquals("fourth-key-0004", secrets.values["gemini.apiKey.2"], "the first empty slot")
        m.saveMoreKey("fifth-key-0005")
        m.saveMoreKey("sixth-key-0006")
        assertEquals(4, m.state.value.moreKeys.size)
        m.saveMoreKey("seventh-key-0007")
        assertEquals("Five keys saved. Remove one to add another.", m.state.value.message)

        // Only another key saved: Home does not say there is no key.
        m.removeKey()
        assertNull(status.currentWarning())
    }

    /**
     * The Gemini card's one field: key 1 while it is empty (also after Remove) or unreadable, else the first empty slot
     * 2–5; a key saved twice and a sixth key are refused.
     */
    @Test
    fun addGeminiKeyFillsTheFirstEmptySlot() {
        val m = model()
        m.addGeminiKey(" first-key-0001 ")
        assertEquals("first-key-0001", secrets.values[SecretNames.GEMINI_API_KEY])
        m.addGeminiKey("second-key-0002")
        assertEquals("second-key-0002", secrets.values[SecretNames.geminiKey(2)])
        m.addGeminiKey("second-key-0002")
        assertEquals("This key is already saved.", m.state.value.message)

        m.removeKey()
        assertEquals(KeyState.MISSING, m.state.value.keyState)
        assertEquals(KeyState.SET, m.state.value.geminiKeysState, "key 2 is still saved")
        assertEquals(listOf(2), m.state.value.savedKeys.map { it.slot })
        m.addGeminiKey("new-first-key-0011")
        assertEquals("new-first-key-0011", secrets.values[SecretNames.GEMINI_API_KEY], "key 1 is filled again")
        assertEquals(listOf(SavedGeminiKey(1, "••••0011"), SavedGeminiKey(2, "••••0002")), m.state.value.savedKeys)

        (3..SecretNames.GEMINI_KEY_SLOTS).forEach { m.addGeminiKey("key-$it-000$it") }
        assertEquals((1..SecretNames.GEMINI_KEY_SLOTS).toList(), m.state.value.savedKeys.map { it.slot })
        m.addGeminiKey("sixth-key-0006")
        assertEquals("Five keys saved. Remove one to add another.", m.state.value.message)

        // Key 1 cannot be read: the field saves it again into key 1.
        val inner = MemorySecureStorage()
        var unreadable = true
        val storage = object : SecureStorage {
            override fun get(name: String): PlatformResult<String?> =
                if (unreadable && name == SecretNames.GEMINI_API_KEY) PlatformResult.Failed("cannot decrypt") else inner.get(name)
            override fun put(name: String, value: String): PlatformResult<Unit> =
                inner.put(name, value).also { if (name == SecretNames.GEMINI_API_KEY) unreadable = false }
            override fun remove(name: String): PlatformResult<Unit> = inner.remove(name)
        }
        val broken = SettingsModel(settings, storage, ProviderStatusModel(settings, storage), usage, loadModelConfig(fs, null) { TEST_MODELS_JSON },
            tools, picker, { PlatformResult.Ok(Unit) }, { testResult })
        assertEquals(KeyState.UNREADABLE, broken.state.value.geminiKeysState)
        broken.addGeminiKey("fixed-key-0001")
        assertEquals("fixed-key-0001", inner.values[SecretNames.GEMINI_API_KEY])
        assertEquals(KeyState.SET, broken.state.value.keyState)
    }

    /** Test sends one request with the first saved key, whichever slot it is in; with no key saved nothing is sent. */
    @Test
    fun testKeyTestsTheFirstSavedKey() = runTest {
        val slots = mutableListOf<Int>()
        val m = SettingsModel(settings, secrets, status, usage, loadModelConfig(fs, null) { TEST_MODELS_JSON }, tools, picker,
            { PlatformResult.Ok(Unit) }, { slot -> slots += slot; testResult })
        m.testKey()
        assertEquals(emptyList(), slots, "no key saved: no request")
        assertFalse(m.state.value.testing)

        secrets.values[SecretNames.geminiKey(3)] = "third-key-0003"
        m.refresh()
        m.testKey()
        assertEquals(listOf(3), slots)
        assertEquals("Key works (gemini-x)", m.state.value.message)

        m.saveKey("first-key-0001")
        m.testKey()
        assertEquals(listOf(3, 1), slots, "key 1 first once it is saved")
    }

    /** The Chatbox AI license key sits next to the Gemini key and picks who answers text / Transcribe. */
    @Test
    fun chatboxKeyIsSavedMaskedTestedAndItsRemovalSendsCallsBackToGemini() = runTest {
        val json = """{"text": {"candidates": ["text-a"]}, "chatbox": {"baseUrl": "https://ai.chatboxai.app/v1", "text": ["gemini-2.5-flash"]}}"""
        var tested = 0
        fun m(test: (suspend () -> AiResult<Unit>)? = { tested++; AiResult.Ok(Unit, Usage(model = "gemini-2.5-flash", latencyMs = 1)) }, models: String = json) =
            SettingsModel(settings, secrets, status, usage, loadModelConfig(fs, null) { models }, tools, picker,
                { PlatformResult.Ok(Unit) }, { testResult }, testChatboxCall = test)
        assertFalse(m(test = null).chatboxOffered, "no test call, no section")
        assertFalse(m(models = TEST_MODELS_JSON).chatboxOffered, "config/models.json without chatbox")
        val model = m()
        assertTrue(model.chatboxOffered)
        assertEquals(KeyState.MISSING, model.state.value.chatboxKeyState)

        model.saveChatboxKey("  LIC-abcd-1234 ")
        assertEquals("LIC-abcd-1234", secrets.values[SecretNames.CHATBOX_LICENSE_KEY])
        assertEquals(KeyState.SET, model.state.value.chatboxKeyState)
        assertEquals("••••1234", model.state.value.maskedChatboxKey)
        assertNull(secrets.values[SecretNames.GEMINI_API_KEY], "the Gemini key is separate")

        model.testChatboxKey()
        assertEquals(1, tested)
        assertEquals("Key works (gemini-2.5-flash)", model.state.value.message)

        model.setTextService("chatbox")
        model.setTranscribeService("chatbox")
        assertEquals("chatbox", settings.state.value.textService)
        assertNull(status.currentWarning(), "Chatbox AI is ready")

        model.removeChatboxKey()
        assertEquals(KeyState.MISSING, model.state.value.chatboxKeyState)
        assertEquals("gemini", settings.state.value.textService)
        assertEquals("gemini", settings.state.value.transcribeService)
        assertEquals("Gemini API ● No key", status.currentWarning())
    }

    /** Chatbox AI's model list is read on demand; the picked text / Transcribe model and Effort are saved in settings. */
    @Test
    fun chatboxModelsAreListedAndTheChoiceIsSaved() = runTest {
        val json = """{"text": {"candidates": ["text-a"]}, "chatbox": {"baseUrl": "https://ai.chatboxai.app/v1", "text": ["gemini-3.8-flash", "gpt-6-luna"], "transcribe": ["gemini-3.8-flash"]}}"""
        var reply: AiResult<List<String>> = AiResult.Failed("http_401", "Chatbox AI: The license key you entered does not exist.")
        var thrown: Exception? = null
        var calls = 0
        val model = SettingsModel(settings, secrets, status, usage, loadModelConfig(fs, null) { json }, tools, picker,
            { PlatformResult.Ok(Unit) }, { testResult }, testChatboxCall = { AiResult.Ok(Unit) },
            chatboxModelsCall = { calls++; thrown?.let { throw it }; reply })
        assertEquals("gemini-3.8-flash", model.chatboxDefaultTextModel)
        assertEquals("gemini-3.8-flash", model.chatboxDefaultTranscribeModel)

        model.loadChatboxModels()
        assertEquals(ChatboxModelList(problem = "Chatbox AI: The license key you entered does not exist."), model.chatboxModels.value)
        reply = AiResult.Ok(listOf("gemini-3.8-flash", "gpt-6-luna", "claude-haiku-5-5"))
        model.loadChatboxModels()
        assertEquals(ChatboxModelList(listOf("gemini-3.8-flash", "gpt-6-luna", "claude-haiku-5-5")), model.chatboxModels.value)
        reply = AiResult.Failed("network", "Cannot reach Chatbox AI: offline")
        model.loadChatboxModels()
        assertEquals(listOf("gemini-3.8-flash", "gpt-6-luna", "claude-haiku-5-5"), model.chatboxModels.value.ids, "a failed refresh keeps the list")
        assertEquals("Cannot reach Chatbox AI: offline", model.chatboxModels.value.problem)
        assertEquals(3, calls)
        thrown = IllegalStateException("connection reset")
        model.loadChatboxModels()
        assertEquals(ChatboxModelList(listOf("gemini-3.8-flash", "gpt-6-luna", "claude-haiku-5-5"), problem = "connection reset"), model.chatboxModels.value,
            "a call that throws keeps the list, says why and is not left loading")
        thrown = null

        model.setChatboxTextModel(" claude-haiku-5-5 ")
        model.setChatboxTranscribeModel("gpt-6-luna")
        model.setChatboxEffort("High")
        assertEquals("claude-haiku-5-5", settings.state.value.chatboxTextModel)
        assertEquals("gpt-6-luna", settings.state.value.chatboxTranscribeModel)
        assertEquals("high", settings.state.value.chatboxEffort)
        val host = AppAiHost(settings, secrets, { PlatformResult.Ok(Unit) }, { PlatformResult.Ok(Unit) })
        assertEquals("claude-haiku-5-5", host.chatboxTextModel())
        assertEquals("gpt-6-luna", host.chatboxTranscribeModel())
        assertEquals("high", host.chatboxEffort())

        model.setChatboxTextModel("")
        model.setChatboxEffort("")
        assertEquals("", settings.state.value.chatboxTextModel)
        assertNull(host.chatboxTextModel(), "blank = models.json's chain")
        assertNull(host.chatboxEffort(), "blank = no effort sent")
    }

    @Test
    fun keyOnNonWindowsExplainsWhy() {
        val m = model(MemorySecureStorage(unsupported = true))
        m.saveKey("test-key-not-real")
        assertEquals("needs Windows", m.state.value.message)
        assertEquals(KeyState.UNSUPPORTED, m.state.value.keyState)
    }

    @Test
    fun testTtsNamesTheModelAndKeepsTheSample() = runTest {
        var reply: io.github.alalkipgen.autoflow.ai.AiResult<ByteArray> =
            io.github.alalkipgen.autoflow.ai.AiResult.Ok(byteArrayOf(1, 2), io.github.alalkipgen.autoflow.ai.Usage("gemini-3.8-flash-tts"))
        val saved = mutableListOf<ByteArray>()
        val m = SettingsModel(
            settings, secrets, ProviderStatusModel(settings, secrets), usage, loadModelConfig(fs, null) { TEST_MODELS_JSON },
            tools, picker, { PlatformResult.Ok(Unit) }, { testResult },
            testTtsCall = { reply }, saveTtsSample = { saved += it; "/h/tts-test.wav" },
        )
        assertTrue(m.canTestTts)
        m.testTts()
        assertEquals("Gemini TTS works (gemini-3.8-flash-tts). Tap ▶ to hear the Burmese sentence.", m.state.value.message)
        assertEquals("/h/tts-test.wav", m.state.value.ttsSample)
        assertEquals(1, saved.size)
        reply = io.github.alalkipgen.autoflow.ai.AiResult.Failed("model_unavailable", "no TTS model answered")
        m.testTts()
        assertEquals("Gemini TTS: no TTS model answered", m.state.value.message)
        assertEquals(null, m.state.value.ttsSample)
    }

    @Test
    fun testKeyReportsEachOutcomeAndRefreshesUsage() = runTest {
        val m = model()
        m.saveKey("fixture-not-a-real-key")
        usage.record("gemini-x")
        m.testKey()
        assertEquals("Key works (gemini-x)", m.state.value.message)
        assertEquals(mapOf("gemini-x" to 1), m.state.value.usageToday)
        assertFalse(m.state.value.testing)

        testResult = AiResult.RateLimited(retryAfterMs = null)
        m.testKey()
        assertEquals("Key accepted, but the free-tier limit is reached for now", m.state.value.message)
        testResult = AiResult.Failed("no_api_key", "Add a Gemini API key in Settings")
        m.testKey()
        assertEquals("Add a Gemini API key in Settings", m.state.value.message)
    }

    /** The budget per run is off by default; a cap and the confirm line are saved; 0 = none / the default. */
    @Test
    fun budgetPerRunIsOffByDefaultAndSaved() {
        val m = model()
        assertEquals(io.github.alalkipgen.autoflow.core.recap.RunBudget(null, 300_000), AppSettings().budget())
        m.setBudgetTokens(500_000)
        m.setConfirmTokens(600_000)
        assertEquals(io.github.alalkipgen.autoflow.core.recap.RunBudget(500_000, 600_000), SettingsStore(fs, "/a/settings.json").state.value.budget())
        m.setBudgetTokens(0)
        m.setConfirmTokens(-1)
        assertEquals(io.github.alalkipgen.autoflow.core.recap.RunBudget(null, 300_000), SettingsStore(fs, "/a/settings.json").state.value.budget())
        m.setBudgetTokens(100_000)
        m.setBudgetTokens(null)
        assertNull(SettingsStore(fs, "/a/settings.json").state.value.aiBudgetTokensPerRun)
        assertEquals(io.github.alalkipgen.autoflow.core.recap.RunBudget(null, 300_000), AppSettings(aiBudgetTokensPerRun = -5, aiConfirmTokensPerRun = 0).budget())
        assertEquals("300 k", tokenLabel(300_000))
        assertEquals("1 M", tokenLabel(1_000_000))
        assertEquals("2 M", tokenLabel(2_000_000))
    }

    @Test
    fun defaultsArePersisted() {
        val m = model()
        m.setDefaultRatio(Ratio.R16_9)
        m.setDefaultClipMs(10_000)
        val saved = SettingsStore(fs, "/a/settings.json").state.value
        assertEquals(AppSettings(defaultRatio = Ratio.R16_9, defaultClipMs = 10_000), saved)
    }

    @Test
    fun ffmpegCheckShowsVersionAndOverlayBackend() = runTest {
        val ran = mutableListOf<Pair<List<String>, String>>()
        var libass = true
        val runner = ToolRunner { cmd, dir, _, _, _ ->
            ran += cmd to dir
            val out = when (cmd.last()) {
                "-version" -> "ffmpeg version 7.0.2-static\nconfiguration: --enable-gpl" + if (libass) " --enable-libass" else ""
                "-encoders" -> " V....D libx264              libx264 H.264\n A....D aac                  AAC"
                else -> ""
            }
            ToolExec.Done(0, out, emptyList(), 5, false)
        }
        fun m() = SettingsModel(settings, secrets, status, usage, loadModelConfig(fs, null) { TEST_MODELS_JSON }, tools, picker,
            { PlatformResult.Ok(Unit) }, { testResult }, ffmpegRunner = runner)
        val model = m()
        model.checkFfmpeg()
        assertEquals("ffmpeg not found: set its path or press Detect.", model.state.value.ffmpegCheck)
        assertTrue(model.state.value.ffmpegCheckWarn)

        model.setFfmpegPath("C:/ffmpeg/bin/ffmpeg.exe")
        assertNull(model.state.value.ffmpegCheck)
        model.checkFfmpeg()
        assertEquals("ffmpeg 7.0.2-static · libass ✓ · libx264 ✓ · aac ✓ → text overlays: libass", model.state.value.ffmpegCheck)
        assertFalse(model.state.value.ffmpegCheckWarn)
        assertEquals(listOf("C:/ffmpeg/bin/ffmpeg.exe", "-hide_banner", "-version") to "C:/ffmpeg/bin", ran.first())

        libass = false
        model.checkFfmpeg()
        assertTrue(model.state.value.ffmpegCheck!!.endsWith("text overlays: PNG fallback (no libass)"))
        assertTrue(model.state.value.ffmpegCheckWarn)
        model.setDefaultClipMs(6_000) // other changes keep the result
        assertTrue(model.state.value.ffmpegCheck!!.contains("libass ✗"))

        val none = model()
        none.checkFfmpeg() // no runner: nothing to show
        assertNull(none.state.value.ffmpegCheck)
    }

    @Test
    fun ffmpegDetectAndBrowse() = runTest {
        val m = model()
        m.detectFfmpeg()
        assertEquals("ffmpeg was not found on PATH. Choose ffmpeg.exe instead.", m.state.value.message)
        tools.ffmpeg = "C:/ffmpeg/bin/ffmpeg.exe"
        m.detectFfmpeg()
        assertEquals("C:/ffmpeg/bin/ffmpeg.exe", m.state.value.settings.ffmpegPath)
        picker.files = listOf("D:/tools/ffmpeg.exe")
        m.browseFfmpeg()
        assertEquals("D:/tools/ffmpeg.exe", m.state.value.settings.ffmpegPath)
        picker.files = emptyList() // cancelled
        m.browseFfmpeg()
        assertEquals("D:/tools/ffmpeg.exe", m.state.value.settings.ffmpegPath)
        picker.unsupported = true
        m.browseFfmpeg()
        assertEquals("no dialogs", m.state.value.message)
    }

    @Test
    fun vlcFolderMustHoldLibvlcAndFallsBackToDetection() = runTest {
        tools.detectedVlc = "C:/Program Files/VideoLAN/VLC"
        val m = model()
        assertEquals("C:/Program Files/VideoLAN/VLC", m.state.value.vlcDir)
        m.setVlcPath("D:/empty")
        assertEquals("No VLC (libvlc) in D:/empty", m.state.value.message)
        assertNull(m.state.value.settings.vlcPath)

        tools.vlcDirs += "D:/vlc"
        picker.folder = "D:/vlc"
        m.browseVlc()
        assertEquals("D:/vlc", m.state.value.settings.vlcPath)
        assertEquals("D:/vlc", m.state.value.vlcDir)

        tools.detectedVlc = null
        m.setVlcPath(null)
        assertNull(m.state.value.vlcDir)
        m.openVlcDownload()
        assertEquals(listOf(SettingsModel.VLC_DOWNLOAD_URL), opened)
    }

    @Test
    fun fontsAndModelConfigOverride() = runTest {
        val m = model()
        picker.files = listOf("C:/f/Padauk.ttf", "C:/f/Pyidaungsu.ttf")
        m.addFonts()
        m.addFonts()
        assertEquals(listOf("C:/f/Padauk.ttf", "C:/f/Pyidaungsu.ttf"), m.state.value.settings.fontPaths)
        m.removeFont("C:/f/Padauk.ttf")
        assertEquals(listOf("C:/f/Pyidaungsu.ttf"), m.state.value.settings.fontPaths)

        picker.files = listOf("D:/cfg/models.json")
        m.browseModelsConfig()
        assertEquals("D:/cfg/models.json", m.state.value.settings.modelsConfigPath)
        assertEquals("Restart Auto Flow to load the model config", m.state.value.message)
        assertEquals(LoadedModelConfig.BUNDLED, m.state.value.models.source)
    }
}

class SettingsModelFeatureTest {
    private val fs = io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem()
    private val settings = SettingsStore(fs, "/a/settings.json")
    private val secrets = MemorySecureStorage()
    private val status = ProviderStatusModel(settings, secrets)
    private val usage = io.github.alalkipgen.autoflow.ai.usage.UsageCounter(fs, "/a/usage.json")
    private val tools = FakeTools()
    private val picker = FakePicker()

    private fun model() = SettingsModel(
        settings, secrets, status, usage, loadModelConfig(fs, null) { TEST_MODELS_JSON },
        tools, picker, { io.github.alalkipgen.autoflow.platform.PlatformResult.Ok(Unit) },
        { io.github.alalkipgen.autoflow.ai.AiResult.Ok(Unit, io.github.alalkipgen.autoflow.ai.Usage("x")) },
    )

    @Test fun languageChangeRetainsActionNoticeAndIndependentModelsShareThePreference() {
        val first = model()
        val second = model()
        first.saveKey("test-key-not-real")
        val notice = first.state.value.notice!!
        second.setUiLanguage(io.github.alalkipgen.autoflow.ui.i18n.UiLanguage.BURMESE)
        assertEquals("my", first.appSettings.value.uiLanguage)
        assertEquals("Key saved", notice.text(io.github.alalkipgen.autoflow.ui.i18n.UiLanguage.ENGLISH))
        assertEquals("Key သိမ်းပြီး", notice.text(io.github.alalkipgen.autoflow.ui.i18n.UiLanguage.BURMESE))
        first.setUiLanguage(io.github.alalkipgen.autoflow.ui.i18n.UiLanguage.ENGLISH)
        assertEquals(notice, first.state.value.notice)
        assertEquals("en", second.appSettings.value.uiLanguage)
    }

}
