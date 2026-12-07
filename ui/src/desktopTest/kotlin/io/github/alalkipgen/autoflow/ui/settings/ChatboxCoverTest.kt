package io.github.alalkipgen.autoflow.ui.settings

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.Usage
import io.github.alalkipgen.autoflow.ai.registry.AiService
import io.github.alalkipgen.autoflow.ai.usage.UsageCounter
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.platform.PlatformResult
import io.github.alalkipgen.autoflow.ui.BurmeseTestFont
import io.github.alalkipgen.autoflow.ui.components.LocalCompact
import io.github.alalkipgen.autoflow.ui.i18n.LocalUiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.My
import io.github.alalkipgen.autoflow.ui.i18n.UiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.textFitProblems
import io.github.alalkipgen.autoflow.ui.theme.LocalUiFontFamily
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Settings → AI & keys says what Chatbox AI does not cover: behind the Chatbox AI card's ⓘ (with the Transcribe note,
 * no longer on the page), and one warning line only while Chatbox AI is chosen and no Gemini key (1–5) is saved.
 */
@OptIn(ExperimentalTestApi::class)
class ChatboxCoverTest {
    private val fs = InMemoryFileSystem()
    private val settings = SettingsStore(fs, "/a/settings.json")
    private val secrets = MemorySecureStorage()
    private val json = """{"text": {"candidates": ["text-a"]}, "chatbox": {"baseUrl": "https://ai.chatboxai.app/v1", "text": ["gemini-2.5-flash"]}}"""
    private val model = SettingsModel(settings, secrets, ProviderStatusModel(settings, secrets), UsageCounter(fs, "/a/usage.json"),
        loadModelConfig(fs, null) { json }, FakeTools(ffmpeg = "ffmpeg"), FakePicker(), { PlatformResult.Ok(Unit) },
        { AiResult.Ok(Unit, Usage(model = "gemini-x", latencyMs = 1)) },
        testChatboxCall = { AiResult.Ok(Unit, Usage(model = "gemini-2.5-flash", latencyMs = 1)) })

    private fun ComposeUiTest.openAi() {
        onNodeWithTag("settings-row-gemini").performScrollTo().assertIsDisplayed().performMouseInput { click() }
        onNodeWithTag("settings-page-title").assertIsDisplayed()
    }

    private fun ComposeUiTest.text(t: UiText) = onNodeWithText(My.breakSyllables(t.en))

    @Test
    fun whatChatboxDoesNotCoverIsBehindItsInfoAndWarnsOnlyWithoutAGeminiKey() = runComposeUiTest {
        setContent { SettingsScreen(model) }
        openAi()
        // The Transcribe note is no longer on the page; nothing is chosen for Chatbox AI yet, so no warning.
        onAllNodesWithText(My.breakSyllables(UiText.CHATBOX_TRANSCRIBE_HINT.en)).assertCountEquals(0)
        onNodeWithTag("chatbox-gemini-warning").assertDoesNotExist()

        model.saveChatboxKey("LIC-abcd-1234")
        waitForIdle()
        onNodeWithTag("text-service-chatbox").performScrollTo().assertIsEnabled().performMouseInput { click() }
        waitForIdle()
        assertEquals(AiService.CHATBOX, settings.state.value.textService)
        onNodeWithTag("chatbox-gemini-warning").performScrollTo().assertIsDisplayed()
        text(UiText.CHATBOX_GEMINI_WARNING).assertExists()

        onNodeWithTag("chatbox-cover-info").performScrollTo().assertIsDisplayed().performMouseInput { click() }
        onNodeWithTag("info-dialog").assertExists()
        listOf(UiText.CHATBOX_COVERS, UiText.CHATBOX_NOT_COVERED, UiText.CHATBOX_TRANSCRIBE_HINT).forEach { text(it).assertExists() }
        onNodeWithTag("info-close").performScrollTo().performMouseInput { click() }
        onNodeWithTag("info-dialog").assertDoesNotExist()

        // A Gemini key saved: no warning.
        model.saveKey("fixture-not-a-real-key")
        waitForIdle()
        onNodeWithTag("chatbox-gemini-warning").assertDoesNotExist()

        // Only Transcribe on Chatbox AI and no Gemini key: the warning again; both on Gemini: none.
        model.removeKey()
        model.setTextService(AiService.GEMINI)
        model.setTranscribeService(AiService.CHATBOX)
        waitForIdle()
        onNodeWithTag("chatbox-gemini-warning").assertExists()
        model.setTranscribeService(AiService.GEMINI)
        waitForIdle()
        onNodeWithTag("chatbox-gemini-warning").assertDoesNotExist()
    }

    /** Any saved Gemini key counts: with only key 2 saved, Chatbox AI chosen shows no warning. */
    @Test
    fun aLaterGeminiKeyAloneMeansNoWarning() = runComposeUiTest {
        secrets.values[io.github.alalkipgen.autoflow.platform.SecretNames.geminiKey(2)] = "second-key-0002"
        secrets.values[io.github.alalkipgen.autoflow.platform.SecretNames.CHATBOX_LICENSE_KEY] = "LIC-abcd-1234"
        model.setTextService(AiService.CHATBOX)
        setContent { SettingsScreen(model) }
        openAi()
        onNodeWithTag("text-service-chatbox").performScrollTo().assertIsDisplayed()
        assertEquals(AiService.CHATBOX, settings.state.value.textService)
        onNodeWithTag("chatbox-gemini-warning").assertDoesNotExist()
    }

    /** The ⓘ sits at the Chatbox AI card's header end; page and dialog fit at 360 dp in English and Burmese, font 1 and 2. */
    @Test
    fun infoAndWarningFitInEnglishAndBurmese() {
        for (language in UiLanguage.entries) for (font in listOf(1f, 2f)) runDesktopComposeUiTest(width = 360, height = 760) {
            val fs = InMemoryFileSystem()
            val settings = SettingsStore(fs, "/a/settings.json").apply { update { it.copy(uiLanguage = language.code) } }
            val secrets = MemorySecureStorage()
            val model = SettingsModel(settings, secrets, ProviderStatusModel(settings, secrets), UsageCounter(fs, "/a/usage.json"),
                loadModelConfig(fs, null) { json }, FakeTools(ffmpeg = "ffmpeg"), FakePicker(), { PlatformResult.Ok(Unit) },
                { error("No provider call while browsing") }, testChatboxCall = { error("No provider call while browsing") })
            model.saveChatboxKey("LIC-abcd-1234")
            model.setTextService(AiService.CHATBOX)
            setContent {
                CompositionLocalProvider(LocalCompact provides true, LocalDensity provides Density(1f, font),
                    LocalUiLanguage provides language, LocalUiFontFamily provides BurmeseTestFont.family) { SettingsScreen(model) }
            }
            val state = "${language.code} $font"
            openAi()
            onNodeWithTag("chatbox-gemini-warning").performScrollTo().assertIsDisplayed()
            val info = onNodeWithTag("chatbox-cover-info").performScrollTo().assertIsDisplayed().getBoundsInRoot()
            val card = onNodeWithTag("settings-chatbox").getBoundsInRoot()
            assertTrue(info.right <= card.right && info.right > card.right - 48.dp, "ⓘ at the card header's end ($state)")
            assertTrue(info.top - card.top < 48.dp, "ⓘ in the card header ($state)")
            assertEquals(emptyList(), textFitProblems(360, font, strict = true, minNodes = 3), "page $state")
            onNodeWithTag("chatbox-cover-info").performMouseInput { click() }
            onNodeWithTag("info-dialog").assertIsDisplayed()
            assertEquals(emptyList(), textFitProblems(360, font, strict = true, minNodes = 3), "info $state")
        }
    }
}
