package io.github.alalkipgen.autoflow.ui.dubbing

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.JsonSchema
import io.github.alalkipgen.autoflow.ai.TextProvider
import io.github.alalkipgen.autoflow.ai.dubbing.DubAuditor
import io.github.alalkipgen.autoflow.ui.BurmeseTestFont
import io.github.alalkipgen.autoflow.ui.components.LocalCompact
import io.github.alalkipgen.autoflow.ui.i18n.LocalUiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.UiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.subtitles.SubtitlesFixture
import io.github.alalkipgen.autoflow.ui.subtitles.SubtitlesFixture.Line
import io.github.alalkipgen.autoflow.ui.textFitProblems
import io.github.alalkipgen.autoflow.ui.theme.LocalUiFontFamily
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.serialization.json.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * P12-4b: with [LocalDubAudit] (AppShell provides it; no flag since F5 U-6g) the Dub script has ✨ Check lines; it asks first
 * (lines sent, token range, what it flags), then lists each flagged line with what is wrong, before → after and Apply;
 * Apply changes the spoken line. The texts fit at 360 / 1024 dp × font 1.0 / 2.0 × EN / MY. Without the model: no button.
 */
@OptIn(ExperimentalTestApi::class)
class DubAuditUiTest {
    private val lines = listOf(
        Line(1_000, 3_000, "Call the police!", "Police ကို ခေါ်လိုက်"),
        Line(4_000, 6_000, "Fine.", "ကောင်းပြီ"),
        Line(7_000, 9_000, "Three men came.", "လူနှစ်ယောက် ရောက်လာတယ်"))

    private val ai = object : TextProvider {
        override suspend fun json(prompt: String, schema: JsonSchema, system: String?): AiResult<JsonElement> {
            val items = Json.parseToJsonElement(prompt.substringBefore("\n\n")).jsonObject.getValue("lines").jsonArray.map { it.jsonObject }
            return AiResult.Ok(buildJsonObject {
                putJsonArray("lines") {
                    items.forEach { l ->
                        val id = l.getValue("id").jsonPrimitive.content
                        addJsonObject {
                            put("id", id)
                            when (id) {
                                "c1" -> { putJsonArray("issues") { add("latin") }; put("textMy", "ရဲကို ခေါ်လိုက်") }
                                "c3" -> { putJsonArray("issues") { add("meaning"); add("length") }; put("textMy", "လူသုံးယောက် ရောက်လာတယ်") }
                                else -> { putJsonArray("issues") {}; put("textMy", l.getValue("textMy").jsonPrimitive.content) }
                            }
                        }
                    }
                }
            })
        }
    }

    private fun ComposeUiTest.text(tag: String, merged: Boolean = false) = onNodeWithTag(tag, useUnmergedTree = !merged).fetchSemanticsNode()
        .config[SemanticsProperties.Text].joinToString { it.text }.replace("\u200B", "")

    @Test fun checkLinesAsksFirstThenListsTheFlaggedLinesWithApplyAndFits() {
        for (width in listOf(360, 1024)) for (font in listOf(1f, 2f)) for (language in UiLanguage.entries)
            runDesktopComposeUiTest(width = width, height = 1400) {
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
                try {
                    val f = SubtitlesFixture(lines, 60_000, "Dub", scope, dub = true)
                    val script = DubScriptModel(f.session, f.fs)
                    val audit = DubAuditModel(f.fs, DubAuditor(ai), scope)
                    setContent {
                        CompositionLocalProvider(LocalCompact provides (width < 600), LocalDensity provides Density(1f, font),
                            LocalUiLanguage provides language, LocalUiFontFamily provides BurmeseTestFont.family, LocalDubAudit provides audit) {
                            DubbingScreen(script, f.model, f.session, f.editor, onBack = {}, player = { _, _, m, _ -> androidx.compose.foundation.layout.Box(m) })
                        }
                    }
                    waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("dub-audit").fetchSemanticsNodes().isNotEmpty() }
                    val where = "${language.code} $width/$font"
                    onNodeWithTag("dub-audit").performSemanticsAction(SemanticsActions.OnClick); waitForIdle()
                    assertEquals(UiText.AUDIT_SEND.text(language, "n" to 3), text("dub-audit-lines"), where)
                    assertTrue(onAllNodesWithTag("dub-audit-known").fetchSemanticsNodes().isEmpty(), where)
                    assertEquals(emptyList(), textFitProblems(width, font, minNodes = 3), where)
                    onNodeWithTag("dub-audit-go").performSemanticsAction(SemanticsActions.OnClick); waitForIdle()
                    waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("dub-audit-result").fetchSemanticsNodes().isNotEmpty() }
                    // c3 said meaning and length; it is within its limit, so code keeps meaning only.
                    assertEquals(UiText.LINT_FIX_LINE.text(language, "n" to 3) + " · " + UiText.AUDIT_MEANING.text(language), text("dub-audit-c3-issues"), where)
                    assertTrue(onAllNodesWithTag("dub-audit-c2-issues").fetchSemanticsNodes().isEmpty(), "c2 is fine: $where")
                    assertEquals(emptyList(), textFitProblems(width, font, minNodes = 3), where)
                    onNodeWithTag("dub-audit-c1-apply").performSemanticsAction(SemanticsActions.OnClick); waitForIdle()
                    assertTrue(onAllNodesWithTag("dub-audit-c1-applied", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty(), where)
                    assertEquals("ရဲကို ခေါ်လိုက်", script.rows(f.session.open, readDoc(f)).first { it.id == "c1" }.spoken, where)
                    onNodeWithTag("dub-audit-close").performSemanticsAction(SemanticsActions.OnClick); waitForIdle()
                    // The saved results stay: "Results (1)" (c1 changed, so only c3 is left).
                    waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("dub-audit-results").fetchSemanticsNodes().isNotEmpty() }
                    assertEquals(UiText.AUDIT_RESULTS.text(language, "n" to 1), text("dub-audit-results", merged = true), where)
                    assertEquals(emptyList(), textFitProblems(width, font, minNodes = 3), where)
                } finally { scope.cancel() }
            }
    }

    private fun readDoc(f: SubtitlesFixture) = f.session.open!!.let { o ->
        io.github.alalkipgen.autoflow.ui.subtitles.SubtitleVersions(f.session, f.fs, kotlin.time.Clock.System).read(o.dir, o.project.subtitles!!.current!!)!!
    }

    @Test fun withoutTheModelNoButton() = runDesktopComposeUiTest(width = 1024, height = 1400) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val f = SubtitlesFixture(lines, 60_000, "Dub", scope, dub = true)
            setContent {
                CompositionLocalProvider(LocalUiFontFamily provides BurmeseTestFont.family) {
                    DubbingScreen(DubScriptModel(f.session, f.fs), f.model, f.session, f.editor, onBack = {},
                        player = { _, _, m, _ -> androidx.compose.foundation.layout.Box(m) })
                }
            }
            waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("dub-rows").fetchSemanticsNodes().isNotEmpty() }
            assertTrue(onAllNodesWithTag("dub-audit").fetchSemanticsNodes().isEmpty())
        } finally { scope.cancel() }
    }
}
