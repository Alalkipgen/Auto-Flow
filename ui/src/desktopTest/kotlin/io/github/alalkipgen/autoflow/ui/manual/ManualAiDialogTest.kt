package io.github.alalkipgen.autoflow.ui.manual

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.JsonSchema
import io.github.alalkipgen.autoflow.ai.Usage
import io.github.alalkipgen.autoflow.ai.manual.ManualDesk
import io.github.alalkipgen.autoflow.ai.registry.AiService
import io.github.alalkipgen.autoflow.ai.usage.UsageCounter
import io.github.alalkipgen.autoflow.core.flags.FeatureFlags
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.platform.PlatformResult
import io.github.alalkipgen.autoflow.ui.BurmeseTestFont
import io.github.alalkipgen.autoflow.ui.components.LocalCompact
import io.github.alalkipgen.autoflow.ui.i18n.LocalUiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.My
import io.github.alalkipgen.autoflow.ui.i18n.UiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.settings.AiPage
import io.github.alalkipgen.autoflow.ui.settings.FakePicker
import io.github.alalkipgen.autoflow.ui.settings.FakeTools
import io.github.alalkipgen.autoflow.ui.settings.MemorySecureStorage
import io.github.alalkipgen.autoflow.ui.settings.ProviderStatusModel
import io.github.alalkipgen.autoflow.ui.settings.SettingsModel
import io.github.alalkipgen.autoflow.ui.settings.SettingsStore
import io.github.alalkipgen.autoflow.ui.settings.TEST_MODELS_JSON
import io.github.alalkipgen.autoflow.ui.settings.loadModelConfig
import io.github.alalkipgen.autoflow.ui.textFitProblems
import io.github.alalkipgen.autoflow.ui.theme.LocalUiFontFamily
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

/** N-14b (D-182): the Manual AI dialog and Settings → AI → text: Manual (flag `labs.manualAi`), in every layout. */
@OptIn(ExperimentalTestApi::class)
class ManualAiDialogTest {
    private val schema = JsonSchema(Json.parseToJsonElement(
        """{"type":"object","properties":{"lines":{"type":"array","items":{"type":"object","properties":{"id":{"type":"string"},"my":{"type":"string"}}}}}}""").jsonObject)
    private val request = ManualDesk.request("Translate each line into Burmese. Lines: c1 \"We have to leave tonight.\" c2 \"Run!\"", schema,
        "You translate film subtitles.")

    private fun ComposeUiTest.text(tag: String) = onNodeWithTag(tag).fetchSemanticsNode().config[SemanticsProperties.Text].joinToString { it.text }
    private fun ComposeUiTest.click(tag: String) { onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick); waitForIdle() }
    private fun ComposeUiTest.type(language: UiLanguage, value: String) {
        onNodeWithContentDescription(UiText.MANUAL_AI_PASTE.text(language)).performTextReplacement(value); waitForIdle()
    }

    @Test fun theDialogCopiesTheRequestChecksThePasteAndFitsEveryLayout() {
        for (width in listOf(360, 412, 840, 1024)) for (font in listOf(1f, 1.3f, 2f)) for (language in UiLanguage.entries)
            runDesktopComposeUiTest(width = width, height = 2400) {
                val desk = ManualDesk().also { it.ask(request) }
                val copied = mutableListOf<String>()
                setContent {
                    CompositionLocalProvider(LocalCompact provides (width < 600), LocalDensity provides Density(1f, font),
                        LocalUiLanguage provides language, LocalUiFontFamily provides BurmeseTestFont.family) {
                        ManualAiDialog(desk) { copied += it; true }
                    }
                }
                waitForIdle()
                val where = "${language.code} $width/$font"
                val mine = listOf(UiText.MANUAL_AI_TITLE, UiText.MANUAL_AI_INTRO, UiText.MANUAL_AI_COPY, UiText.MANUAL_AI_COPIED,
                    UiText.MANUAL_AI_SAVE, UiText.MANUAL_AI_NOT_JSON, UiText.MANUAL_AI_CLEAR, UiText.CLOSE).map { it.text(language) }
                fun fits() {
                    assertEquals(emptyList(), textFitProblems(width, font, minNodes = 5), where)
                    assertEquals(emptyList(), textFitProblems(width, font, strict = true, minNodes = 5).filter { p ->
                        mine.any { it.take(12) in p.replace("\u200B", "") } }, where)
                }
                onNodeWithTag("manual-ai-dialog").assertExists()
                assertEquals(request, onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text) and hasAnyAncestor(hasTestTag("manual-ai-request")),
                    useUnmergedTree = true).fetchSemanticsNodes().joinToString("") { n -> n.config[SemanticsProperties.Text].joinToString { it.text } }
                    .replace("\u200B", ""), where)
                onNodeWithTag("manual-ai-save").assertIsNotEnabled()
                fits()
                click("manual-ai-copy")
                assertEquals(listOf(request), copied, where)
                assertEquals(UiText.MANUAL_AI_COPIED.text(language), text("manual-ai-copy"), where)
                // Talk with no JSON in it: nothing is saved, the dialog says so and stays.
                type(language, "Sure! Here is the translation you asked for.")
                click("manual-ai-save")
                assertEquals(My.breakSyllables(UiText.MANUAL_AI_NOT_JSON.text(language)), text("manual-ai-not-json"), where)
                assertEquals(null, desk.answer(request), where)
                fits()
                // A fenced answer with talk around it is kept; the dialog closes, the step checks it when it runs again.
                type(language, "Here you go:\n```json\n{\"lines\":[{\"id\":\"c1\",\"my\":\"ဒီည ထွက်သွားရမယ်။\"},{\"id\":\"c2\",\"my\":\"ပြေး!\"}]}\n```")
                onNodeWithTag("manual-ai-not-json").assertDoesNotExist()
                click("manual-ai-save")
                assertTrue(desk.answer(request).toString().contains("c2"), where)
                onNodeWithTag("manual-ai-dialog").assertDoesNotExist()
            }
    }

    @Test fun closeKeepsTheAnswersAndClearForgetsThem() = runDesktopComposeUiTest(width = 412, height = 1600) {
        val desk = ManualDesk()
        desk.ask("first"); desk.paste("{\"a\":1}")
        desk.ask(request)
        setContent { CompositionLocalProvider(LocalUiFontFamily provides BurmeseTestFont.family) { ManualAiDialog(desk) { false } } }
        waitForIdle()
        click("manual-ai-copy") // the clipboard failed: the button does not claim it copied
        assertEquals(UiText.MANUAL_AI_COPY.en, text("manual-ai-copy"))
        click("manual-ai-close")
        onNodeWithTag("manual-ai-dialog").assertDoesNotExist()
        assertEquals(null, desk.pending.value)
        assertTrue(desk.answer("first") != null)
        desk.ask(request); waitForIdle() // the step runs again: the dialog is back
        click("manual-ai-clear")
        onNodeWithTag("manual-ai-dialog").assertDoesNotExist()
        assertEquals(null, desk.answer("first"))
    }

    @Test fun settingsOffersManualForTextOnlyWithTheFlagAndFitsEveryLayout() {
        for (width in listOf(360, 1024)) for (font in listOf(1f, 2f)) for (language in UiLanguage.entries)
            runDesktopComposeUiTest(width = width, height = 2400) {
                val fs = InMemoryFileSystem()
                val settings = SettingsStore(fs, "/a/settings.json")
                val secrets = MemorySecureStorage()
                val model = SettingsModel(settings, secrets, ProviderStatusModel(settings, secrets), UsageCounter(fs, "/a/usage.json"),
                    loadModelConfig(fs, null) { TEST_MODELS_JSON }, FakeTools(), FakePicker(), { PlatformResult.Ok(Unit) },
                    { AiResult.Ok(Unit, Usage(model = "gemini-x", latencyMs = 1)) })
                setContent {
                    val state = model.state.collectAsState().value
                    CompositionLocalProvider(LocalCompact provides (width < 600), LocalDensity provides Density(1f, font),
                        LocalUiLanguage provides language, LocalUiFontFamily provides BurmeseTestFont.family) {
                        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(12.dp)) {
                            AiPage(state, model, rememberCoroutineScope(), Modifier)
                        }
                    }
                }
                waitForIdle()
                val where = "${language.code} $width/$font"
                // Flag off (the shipped default) and no Chatbox AI: no service choice at all.
                onNodeWithTag("text-service-manual").assertDoesNotExist()
                onNodeWithTag("text-service-gemini").assertDoesNotExist()
                runOnIdle { model.setFeature(FeatureFlags.LABS_MANUAL_AI, true) }; waitForIdle()
                onNodeWithTag("text-service-chatbox").assertDoesNotExist()
                onNodeWithTag("transcribe-service-gemini").assertDoesNotExist() // Transcribe sends sound: never Manual
                click("text-service-manual")
                assertEquals(AiService.MANUAL, settings.state.value.textService, where)
                assertEquals(My.breakSyllables(UiText.MANUAL_AI_HINT.text(language)), text("text-service-manual-hint"), where)
                val mine = listOf(UiText.MANUAL_AI_SEGMENT, UiText.MANUAL_AI_HINT, UiText.AI_SERVICE_TEXT).map { it.text(language) }
                assertEquals(emptyList(), textFitProblems(width, font, minNodes = 5), where)
                assertEquals(emptyList(), textFitProblems(width, font, strict = true, minNodes = 5).filter { p ->
                    mine.any { it.take(6) in p.replace("\u200B", "") } }, where)
                // The flag off again: Manual is gone and the saved choice shows (and means) Gemini.
                runOnIdle { model.setFeature(FeatureFlags.LABS_MANUAL_AI, false) }; waitForIdle()
                onNodeWithTag("text-service-manual").assertDoesNotExist()
            }
    }
}
