package io.github.alalkipgen.autoflow.ui.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.Usage
import io.github.alalkipgen.autoflow.ai.usage.UsageCounter
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.ondevice.ModelFetch
import io.github.alalkipgen.autoflow.core.ondevice.ModelFiles
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceCatalog
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModel
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModelStore
import io.github.alalkipgen.autoflow.platform.PlatformResult
import io.github.alalkipgen.autoflow.platform.SecretNames
import io.github.alalkipgen.autoflow.platform.SecureStorage
import io.github.alalkipgen.autoflow.ui.TestBackDispatcher
import io.github.alalkipgen.autoflow.ui.i18n.My
import io.github.alalkipgen.autoflow.ui.i18n.UiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import androidx.compose.ui.semantics.SemanticsProperties
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Settings navigation: the main page's four groups, row → page → back (at the same
 * scroll position, also by system Back), the one API keys row opening both key cards, the key chips' four states, the
 * Language radio list and the Models page's closed "More options".
 */
@OptIn(ExperimentalTestApi::class)
class SettingsNavigationTest {
    private val fs = InMemoryFileSystem()
    private val settings = SettingsStore(fs, "/a/settings.json")
    private val chatboxJson = """{"text": {"candidates": ["text-a"]}, "chatbox": {"baseUrl": "https://ai.chatboxai.app/v1", "text": ["gemini-2.5-flash"]}}"""

    private fun model(secrets: SecureStorage = MemorySecureStorage(), json: String = TEST_MODELS_JSON, check: CheckEverything? = null) = SettingsModel(
        settings, secrets, ProviderStatusModel(settings, secrets), UsageCounter(fs, "/a/usage.json"),
        loadModelConfig(fs, null) { json }, FakeTools(ffmpeg = "C:/ffmpeg/bin/ffmpeg.exe"), FakePicker(), { PlatformResult.Ok(Unit) },
        { AiResult.Ok(Unit, Usage(model = "gemini-x", latencyMs = 1)) },
        testChatboxCall = { AiResult.Ok(Unit, Usage(model = "gemini-2.5-flash", latencyMs = 1)) },
        checkEverything = check,
    )

    private fun ComposeUiTest.top(tag: String) = onNodeWithTag(tag).fetchSemanticsNode().positionInRoot.y
    private fun ComposeUiTest.bottom(tag: String) = onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot.bottom
    private fun ComposeUiTest.title(text: String) =
        onNode(hasText(text) and hasAnyAncestor(hasTestTag("settings-page-title"))).assertIsDisplayed()
    private fun ComposeUiTest.open(row: String) {
        onNodeWithTag("settings-row-$row").performScrollTo().assertIsDisplayed().performMouseInput { click() }
        waitForIdle()
    }
    private fun ComposeUiTest.back() {
        onNodeWithTag("settings-page-back").assertIsDisplayed().performMouseInput { click() }
        onNodeWithTag("settings-heading").assertIsDisplayed()
    }

    @Test
    fun mainPageShowsFourGroupsInOrderThenTheAboutFooter() = runDesktopComposeUiTest(width = 412, height = 900) {
        val m = model(json = chatboxJson)
        setContent { SettingsScreen(m, info = AppInfo("0.1.0"), onOpenLexicon = {}, backup = null) }
        val labels = listOf(UiText.SETTINGS_GENERAL, UiText.V3_AI_KEYS, UiText.SETTINGS_EXPORT, UiText.SETTINGS_STORAGE)
            .map { onNodeWithText(it.en).fetchSemanticsNode().positionInRoot.y }
        assertEquals(labels.sorted(), labels)
        val rows = listOf("language", "gemini", "models").map { "settings-row-$it" } + "settings-lexicon" +
            listOf("defaults", "fonts", "tools", "diagnostics").map { "settings-row-$it" } + "settings-about"
        val tops = rows.map { top(it) }
        assertEquals(tops.sorted(), tops, rows.toString())
        assertTrue(tops[1] > labels[1] && tops[3] < labels[2] && tops[4] > labels[2] && tops[7] > labels[3])
        // One key row for the Gemini and Chatbox AI keys.
        onNodeWithTag("settings-row-chatbox").assertDoesNotExist()
        onNodeWithTag("settings-row-gemini").assert(hasText(UiText.API_KEYS.en))
        onNodeWithTag("settings-row-language").assert(hasText("English"))
        onNodeWithTag("settings-row-labs").assertDoesNotExist() // Preview features deleted with the last flag
        onNodeWithTag("settings-row-backup").assertDoesNotExist()
        onNodeWithTag("subscreen-back").assertDoesNotExist()
        onNodeWithTag("about-credits").assertDoesNotExist() // no on-device models in this build
    }

    /** About credits the on-device models this build offers, by name. */
    @Test
    fun aboutCreditsTheOnDeviceModels() = runDesktopComposeUiTest(width = 412, height = 900) {
        val catalog = OnDeviceCatalog(models = listOf(
            OnDeviceModel("nara-sar", OnDeviceModel.ASR, "Nara SAR (int8)", gate = mapOf("my" to "default")),
            OnDeviceModel("silero-vad", OnDeviceModel.VAD, "Silero VAD"),
            OnDeviceModel("shoon", OnDeviceModel.TTS, "Shoon (Nara Mini)", gate = mapOf("my" to "default"))))
        val store = OnDeviceModelStore(fs, "/models", object : ModelFiles {
            override suspend fun download(url: String, to: String, bytes: Long, sha256: String, progress: (Long) -> Unit) = ModelFetch.Done
            override fun deleteDir(dir: String) = true
        })
        val manager = io.github.alalkipgen.autoflow.ui.ondevice.OnDeviceModelsManager(store, { catalog })
        setContent { SettingsScreen(model(), info = AppInfo("0.1.0"), onDeviceModels = manager) }
        onNodeWithTag("about-credits").performScrollTo().assertIsDisplayed()
            .assertTextContains("powered by Nara SAR, Silero VAD, Nara Mini.", substring = true)
    }

    /** Diagnostics → Check everything fills one report, each row with its status chip. */
    @Test
    fun checkEverythingShowsOneReport() = runDesktopComposeUiTest(width = 360, height = 900) {
        val check = CheckEverything(settings, MemorySecureStorage(), loadModelConfig(fs, null) { TEST_MODELS_JSON }, fs, { listOf("/a") },
            FakeTools(ffmpeg = "/ffmpeg"), { AiResult.Ok(Unit) })
        setContent { SettingsScreen(model(check = check), info = AppInfo("0.1.0")) }
        open("diagnostics")
        onNodeWithTag("check-gemini-skipped").assertDoesNotExist()
        onNodeWithTag("check-everything").performScrollTo().assertIsDisplayed().performMouseInput { click() }
        waitForIdle()
        onNodeWithTag("check-gemini-skipped").performScrollTo().assertIsDisplayed()
        onNodeWithTag("check-storage-0-skipped").assertExists()
        onNodeWithTag("check-ffmpeg-ok").performScrollTo().assertIsDisplayed()
        onNodeWithTag("check-everything").assertIsEnabled()
    }

    /** Diagnostics → Diagnostic report copies a key-less report. */
    @Test
    fun theDiagnosticReportCopiesWithoutAKey() = runDesktopComposeUiTest(width = 360, height = 900) {
        val secrets = MemorySecureStorage().apply { put(SecretNames.GEMINI_API_KEY, "AIzaSecretKeyForTheTest42") }
        val copied = mutableListOf<String>()
        val report = DiagnosticReport(settings, secrets, loadModelConfig(fs, null) { TEST_MODELS_JSON }, fs, "/a", FakeTools(), AppInfo("0.1.0"),
            null, null, { emptyList() }, { emptySet() }, { copied += it; PlatformResult.Ok(Unit) }, null)
        val m = SettingsModel(
            settings, secrets, ProviderStatusModel(settings, secrets), UsageCounter(fs, "/a/usage.json"),
            loadModelConfig(fs, null) { TEST_MODELS_JSON }, FakeTools(), FakePicker(), { PlatformResult.Ok(Unit) }, { AiResult.Ok(Unit) },
            diagnosticReport = report,
        )
        setContent { SettingsScreen(m, info = AppInfo("0.1.0")) }
        open("diagnostics")
        onNodeWithTag("diagnostic-report-copy").performScrollTo().assertIsDisplayed().performMouseInput { click() }
        waitForIdle()
        onNodeWithTag("diagnostic-report-notice").assertIsDisplayed()
        assertTrue(copied.single().startsWith("Auto Flow diagnostic report"))
        assertFalse("AIzaSecretKeyForTheTest42" in copied.single())
    }

    @Test
    fun aRowOpensItsPageAndBackReturnsToTheSameScrollPosition() = runDesktopComposeUiTest(width = 360, height = 560) {
        var leaves = 0
        setContent { SettingsScreen(model(), info = AppInfo("0.1.0"), onBack = { leaves++ }) }
        onNodeWithTag("settings-row-diagnostics").performScrollTo().assertIsDisplayed()
        val before = top("settings-row-diagnostics")
        assertTrue(top("settings-row-language") < 0f, "the main page is scrolled")
        open("diagnostics")
        title(UiText.V3_DIAGNOSTICS.en)
        onNodeWithTag("settings-diagnostics").assertIsDisplayed()
        onNodeWithTag("subscreen-back").assertDoesNotExist()
        back()
        assertEquals(before, top("settings-row-diagnostics"), 1f)
        onNodeWithTag("settings-row-diagnostics").assertIsDisplayed()
        onNodeWithTag("subscreen-back").performMouseInput { click() }
        assertEquals(1, leaves)
    }

    @Test
    fun theApiKeysRowOpensTheAiPageWithBothKeyCards() = runDesktopComposeUiTest(width = 360, height = 560) {
        setContent { SettingsScreen(model(json = chatboxJson)) }
        open("gemini")
        title(UiText.V3_AI_KEYS.en)
        val pad = top("settings-ai") - bottom("settings-page-title")
        assertTrue(pad >= 0f && pad < 40f, "the AI page starts at its top")
        onNodeWithTag("settings-gemini-keys").assertIsDisplayed()
        assertTrue(bottom("settings-gemini-keys") <= top("settings-chatbox"), "the Gemini API keys card is above the Chatbox AI card")
        onNodeWithTag("settings-more-keys").assertDoesNotExist()
        // Back and in again: the AI page starts at its top again.
        back()
        open("gemini")
        assertEquals(pad, top("settings-ai") - bottom("settings-page-title"), 1f)
    }

    @Test
    fun theKeyChipFollowsTheKeyStateOnTheRowAndTheCard() = runDesktopComposeUiTest(width = 412, height = 1400) {
        val saved = MemorySecureStorage().apply { values[SecretNames.GEMINI_API_KEY] = "abcd-1234"; values[SecretNames.CHATBOX_LICENSE_KEY] = "LIC-9876" }
        val unreadable = object : SecureStorage {
            override fun get(name: String): PlatformResult<String?> = PlatformResult.Failed("cannot decrypt")
            override fun put(name: String, value: String): PlatformResult<Unit> = PlatformResult.Failed("cannot encrypt")
            override fun remove(name: String): PlatformResult<Unit> = PlatformResult.Ok(Unit)
        }
        var current by mutableStateOf(model(MemorySecureStorage(), chatboxJson))
        setContent { SettingsScreen(current) }
        // The main page has the API keys row's chip only; the AI page has one chip per key card.
        fun row(text: UiText?) {
            listOf("gemini-key-chip", "chatbox-key-chip").forEach { onNodeWithTag(it).assertDoesNotExist() }
            if (text == null) onNodeWithTag("api-keys-chip").assertDoesNotExist() else onNodeWithTag("api-keys-chip").assertTextEquals(text.en)
        }
        fun cards(gemini: UiText?, chatbox: UiText?) {
            onNodeWithTag("api-keys-chip").assertDoesNotExist()
            listOf("gemini-key-chip" to gemini, "chatbox-key-chip" to chatbox).forEach { (tag, text) ->
                if (text == null) onNodeWithTag(tag).assertDoesNotExist() else onNodeWithTag(tag).performScrollTo().assertTextEquals(text.en)
            }
        }
        // MISSING: Not saved (neutral), the old "…: not saved" line as its description.
        row(UiText.KEY_NOT_SAVED_SHORT)
        onNodeWithTag("api-keys-chip").assert(hasContentDescription(UiText.API_KEYS_NOT_SAVED.en))
        open("gemini")
        cards(UiText.KEY_NOT_SAVED_SHORT, UiText.KEY_NOT_SAVED_SHORT)
        onNodeWithTag("gemini-key-chip").assert(hasContentDescription(UiText.KEY_NOT_SAVED.en))
        onNodeWithTag("chatbox-key-chip").assert(hasContentDescription(UiText.CHATBOX_KEY_NOT_SAVED.en))
        back()
        // SET: Saved, the masked keys in pills on the cards.
        current = model(saved, chatboxJson)
        waitForIdle()
        row(UiText.V3_SAVED)
        open("gemini")
        cards(UiText.V3_SAVED, UiText.V3_SAVED)
        onNodeWithText("••••1234").assertExists()
        onNodeWithText("••••9876").assertExists()
        back()
        // UNREADABLE: Save again (error) and the problem lines on the cards.
        current = model(unreadable, chatboxJson)
        waitForIdle()
        row(UiText.KEY_SAVE_AGAIN)
        open("gemini")
        cards(UiText.KEY_SAVE_AGAIN, UiText.KEY_SAVE_AGAIN)
        onNodeWithText(UiText.KEY_UNREADABLE.en).assertExists()
        onNodeWithText(UiText.CHATBOX_KEY_PROBLEM.en).assertExists()
        back()
        // UNSUPPORTED (desktop off Windows): no chip; the row says why.
        current = model(MemorySecureStorage(unsupported = true), chatboxJson)
        waitForIdle()
        row(null)
        onNodeWithTag("settings-row-gemini").assert(hasText(UiText.KEY_UNSUPPORTED.en))
        open("gemini")
        cards(null, null)
        onNodeWithText(UiText.KEY_UNSUPPORTED.en).assertExists()
    }

    @Test
    fun systemBackReturnsToTheMainPageBeforeItLeaves() = runDesktopComposeUiTest(width = 360, height = 640) {
        val back = TestBackDispatcher()
        setContent { SettingsScreen(model(), backHandler = back.handler) }
        assertFalse(back.enabled)
        open("tools")
        onNodeWithTag("settings-tools").assertIsDisplayed()
        assertTrue(back.enabled)
        runOnIdle { back.press() }
        onNodeWithTag("settings-heading").assertIsDisplayed()
        onNodeWithTag("settings-tools").assertDoesNotExist()
        assertFalse(back.enabled)
    }

    @Test
    fun theLanguagePageSwitchesTheAppLanguage() = runDesktopComposeUiTest(width = 360, height = 640) {
        setContent { SettingsScreen(model()) }
        open("language")
        onNodeWithTag("language-en").assertIsSelected()
        onNodeWithTag("language-my").assertIsNotSelected().performMouseInput { click() }
        waitForIdle()
        assertEquals("my", settings.state.value.uiLanguage)
        onNodeWithTag("language-my").assertIsSelected()
        onNodeWithTag("language-en").assertIsNotSelected()
        title(My.breakSyllables(UiText.LANGUAGE.text(UiLanguage.BURMESE)))
        onNodeWithTag("settings-page-back").performMouseInput { click() }
        onNodeWithTag("settings-row-language").assert(hasText(My.breakSyllables(UiLanguage.BURMESE.nativeName)))
    }

    @Test
    fun theModelsPageKeepsTheOverrideUnderAClosedMoreOptions() = runDesktopComposeUiTest(width = 360, height = 640) {
        setContent { SettingsScreen(model()) }
        onNodeWithTag("settings-row-models").assert(hasText(UiText.BUNDLED_CONFIG.en))
        open("models")
        onNodeWithText("In use: ${LoadedModelConfig.BUNDLED}").assertIsDisplayed()
        onNodeWithText(UiText.MODELS_OVERRIDE.en).assertDoesNotExist()
        onNodeWithContentDescription(UiText.V3_MORE_OPTIONS.en).assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "collapsed")).performMouseInput { click() }
        onNodeWithText(UiText.MODELS_OVERRIDE.en).performScrollTo().assertIsDisplayed()
        onNodeWithText(UiText.BROWSE.en).performScrollTo().assertIsDisplayed()
        onNodeWithText(UiText.APPLY.en).assertDoesNotExist()
        onNodeWithContentDescription(UiText.V3_MORE_OPTIONS.en).assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "expanded"))
    }
}
