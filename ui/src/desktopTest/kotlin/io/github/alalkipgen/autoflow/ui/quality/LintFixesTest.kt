package io.github.alalkipgen.autoflow.ui.quality

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.JsonSchema
import io.github.alalkipgen.autoflow.ai.TextProvider
import io.github.alalkipgen.autoflow.ai.lint.LintFixer
import io.github.alalkipgen.autoflow.core.text.LintLine
import io.github.alalkipgen.autoflow.ui.BurmeseTestFont
import io.github.alalkipgen.autoflow.ui.dubbing.DubScriptModel
import io.github.alalkipgen.autoflow.ui.dubbing.DubbingScreen
import io.github.alalkipgen.autoflow.ui.i18n.LocalUiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.My
import io.github.alalkipgen.autoflow.ui.i18n.UiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.subtitles.SubtitlesFixture
import io.github.alalkipgen.autoflow.ui.subtitles.SubtitlesFixture.Line
import io.github.alalkipgen.autoflow.ui.subtitles.SubtitlesScreen
import io.github.alalkipgen.autoflow.ui.textFitProblems
import io.github.alalkipgen.autoflow.ui.theme.LocalUiFontFamily
import kotlinx.coroutines.*
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.*
import kotlin.test.*

/** P11-6c: ✨ Fix flagged lines — approval with the lines and the token range, one request, suggestions applied per line. */
@OptIn(ExperimentalTestApi::class, ExperimentalCoroutinesApi::class)
class LintFixesTest {
    @BeforeTest fun setupDispatcher() { Dispatchers.setMain(Dispatchers.Unconfined) }
    @AfterTest fun resetDispatcher() { Dispatchers.resetMain() }

    /** Answers every asked id from [fixed]; counts the requests. */
    private class Answers(val fixed: Map<String, String>) : TextProvider {
        var calls = 0
        override suspend fun json(prompt: String, schema: JsonSchema, system: String?): AiResult<JsonElement> {
            calls++
            val ids = Json.parseToJsonElement(prompt.substringBefore("\n\n")).jsonObject.getValue("lines").jsonArray.map { it.jsonObject.getValue("id").jsonPrimitive.content }
            return AiResult.Ok(buildJsonObject { putJsonArray("lines") { ids.forEach { id -> addJsonObject { put("id", id); put("textMy", fixed[id] ?: "") } } } })
        }
    }

    private val han = "東京ကို သွားမယ်"
    private val fixed = "တိုကျိုကို သွားမယ်"

    @Test fun displayFindingsFixTheTextAndSpeechOnlyOnesTheSpeech() {
        val checks = LintChecks()
        val both = checks.check(listOf(LintLine("a", han)))["a"]
        assertEquals(LintFixes.ask("a", 1, both, han, "speak"), LintFixes.ask("a", 1, both, han))
        assertEquals(han, LintFixes.ask("a", 1, both, han)!!.line.text)
        val speechOnly = checks.check(listOf(LintLine("b", "ဒီည သွားမယ်", han)))["b"]
        val ask = assertNotNull(LintFixes.ask("b", 2, speechOnly, "ဒီည သွားမယ်", han))
        assertTrue(ask.speech); assertEquals(han, ask.line.text)
        assertNull(LintFixes.ask("c", 3, checks.check(listOf(LintLine("c", "**ဒီည** သွားမယ်")))["c"], "**ဒီည** သွားမယ်"), "a deterministic fix is not sent")
    }

    /** Dub script: approval first (nothing sent), then one request; Apply changes that spoken line only, the subtitle stays. */
    @Test fun dubScriptAsksFirstThenAppliesASuggestionToTheSpokenLine() {
        for (language in UiLanguage.entries) runDesktopComposeUiTest(width = 412, height = 1600) {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            try {
                val f = SubtitlesFixture(listOf(Line(1_000, 4_000, "Hello.", "မင်္ဂလာပါ"), Line(5_000, 8_000, "To Tokyo.", han)), 20_000, "Dub", scope, dub = true)
                val script = DubScriptModel(f.session, f.fs)
                script.open()
                val ai = Answers(mapOf("c2" to fixed))
                val checks = LintChecks(fixes = LintFixes(LintFixer(ai), scope))
                setContent {
                    CompositionLocalProvider(LocalLintChecks provides checks, LocalUiLanguage provides language, LocalUiFontFamily provides BurmeseTestFont.family) {
                        DubbingScreen(script, f.model, f.session, f.editor, onBack = {}, player = { _, _, m, _ -> androidx.compose.foundation.layout.Box(m) })
                    }
                }
                waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("dub-row-c1").fetchSemanticsNodes().isNotEmpty() }
                onNodeWithTag("dub-fix-ai").performSemanticsAction(SemanticsActions.OnClick)
                onNodeWithTag("dub-fix-ai-lines").assertTextEquals(UiText.LINT_FIX_LINES.text(language, "n" to 1))
                onNodeWithTag("dub-fix-ai-cost").assertExists()
                assertEquals(0, ai.calls, "nothing is sent before Send")
                onNodeWithTag("dub-fix-ai-go").performSemanticsAction(SemanticsActions.OnClick)
                waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("dub-fix-ai-c2-new").fetchSemanticsNodes().isNotEmpty() }
                assertEquals(1, ai.calls)
                onNodeWithTag("dub-fix-ai-c2-new").assertTextEquals(My.breakSyllables(fixed))
                assertEquals(han, script.rows(f.session.open, script.state.value.doc!!).first { it.id == "c2" }.spoken, "nothing changes before Apply")
                onNodeWithTag("dub-fix-ai-c2-apply").performSemanticsAction(SemanticsActions.OnClick)
                waitForIdle()
                onNodeWithTag("dub-fix-ai-c2-applied").assertExists()
                val row = script.rows(f.session.open, script.state.value.doc!!).first { it.id == "c2" }
                assertEquals(fixed to han, row.spoken to row.textMy)
                onNodeWithTag("dub-fix-ai-close").performSemanticsAction(SemanticsActions.OnClick)
                waitForIdle()
                onNodeWithTag("dub-fix-ai-result").assertDoesNotExist()
                onNodeWithTag("dub-fix-ai").assertDoesNotExist()
            } finally { scope.cancel() }
        }
    }

    /** Subtitles: a line edited after the request is not overwritten; the rest is unresolved and said so. */
    @Test fun subtitlesNeverApplyOverALineThatChangedAndSayWhatCameBackUnusable() = runDesktopComposeUiTest(width = 412, height = 1400) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val f = SubtitlesFixture(listOf(Line(1_000, 3_000, "Tokyo", han), Line(4_000, 6_000, "Seoul", "서울 သွားမယ်")), 12_000, scope = scope)
            val ai = Answers(mapOf("c1" to fixed))
            val fixes = LintFixes(LintFixer(ai), scope)
            setContent {
                CompositionLocalProvider(LocalLintChecks provides LintChecks(fixes = fixes), LocalUiFontFamily provides BurmeseTestFont.family) {
                    SubtitlesScreen(f.model, f.session, f.editor, player = f.paused, onBack = {})
                }
            }
            waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("subtitles-cue-c1").fetchSemanticsNodes().isNotEmpty() }
            onNodeWithTag("subtitles-fix-ai").performSemanticsAction(SemanticsActions.OnClick)
            onNodeWithTag("subtitles-fix-ai-lines").assertTextEquals(UiText.LINT_FIX_LINES.text(UiLanguage.ENGLISH, "n" to 2))
            onNodeWithTag("subtitles-fix-ai-go").performSemanticsAction(SemanticsActions.OnClick)
            waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("subtitles-fix-ai-c1-new").fetchSemanticsNodes().isNotEmpty() }
            assertEquals(3, ai.calls, "c2 came back blank: asked again twice, then shown as not fixed")
            onNodeWithTag("subtitles-fix-ai-unresolved").assertExists()
            f.editor.edit { io.github.alalkipgen.autoflow.core.subtitles.SubtitleOps.setTextMy(it, "c1", "တိုကျို") }
            waitForIdle()
            onNodeWithTag("subtitles-fix-ai-c1-apply").performSemanticsAction(SemanticsActions.OnClick)
            waitForIdle()
            onNodeWithTag("subtitles-fix-ai-c1-stale").assertExists()
            assertEquals("တိုကျို", f.editor.state.value.draft!!.doc.cues.first { it.id == "c1" }.textMy)
        } finally { scope.cancel() }
    }

    /** Layout matrix (next-level R2): the approval and the suggestions, 360 / 412 / 840 / 1024 dp × font 1.0 / 1.3 / 2.0 × EN / MY. */
    @Test fun bothDialogsFitEveryWidthFontAndLanguage() {
        val checks = LintChecks()
        val asks = listOfNotNull(LintFixes.ask("c1", 12, checks.check(listOf(LintLine("c1", han)))["c1"], han),
            LintFixes.ask("c2", 13, checks.check(listOf(LintLine("c2", "ဗီဒီယိုထဲမှာ ပြထားပါတယ်")))["c2"], "ဗီဒီယိုထဲမှာ ပြထားပါတယ်"))
        assertEquals(2, asks.size)
        for (width in listOf(360, 412, 840, 1024)) for (font in listOf(1f, 1.3f, 2f)) for (language in UiLanguage.entries) {
            runDesktopComposeUiTest(width = width, height = 1600) {
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
                try {
                    val fixes = LintFixes(LintFixer(Answers(mapOf("c1" to fixed))), scope)
                    setContent {
                        CompositionLocalProvider(LocalUiLanguage provides language, LocalDensity provides Density(1f, font), LocalUiFontFamily provides BurmeseTestFont.family) {
                            Column(Modifier.padding(16.dp)) { LintFixButton(fixes, "k", asks, true, "fix") { true } }
                        }
                    }
                    onNodeWithTag("fix").performSemanticsAction(SemanticsActions.OnClick)
                    onNodeWithTag("fix-cost").assertExists()
                    assertEquals(emptyList(), textFitProblems(width, font, strict = true), "approval $width dp × $font × ${language.code}")
                    onNodeWithTag("fix-go").performSemanticsAction(SemanticsActions.OnClick)
                    waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("fix-c1-new").fetchSemanticsNodes().isNotEmpty() }
                    onNodeWithTag("fix-unresolved").assertExists()
                    assertEquals(emptyList(), textFitProblems(width, font, strict = true), "suggestions $width dp × $font × ${language.code}")
                } finally { scope.cancel() }
            }
        }
    }
}
