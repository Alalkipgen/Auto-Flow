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
import io.github.alalkipgen.autoflow.core.text.LintFinding
import io.github.alalkipgen.autoflow.core.text.LintLine
import io.github.alalkipgen.autoflow.core.text.LintRule
import io.github.alalkipgen.autoflow.ui.BurmeseTestFont
import io.github.alalkipgen.autoflow.ui.components.GlassCard
import io.github.alalkipgen.autoflow.ui.dubbing.DubScriptModel
import io.github.alalkipgen.autoflow.ui.dubbing.DubbingScreen
import io.github.alalkipgen.autoflow.ui.i18n.LocalUiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.My
import io.github.alalkipgen.autoflow.ui.i18n.UiLanguage
import io.github.alalkipgen.autoflow.ui.subtitles.SubtitlesFixture
import io.github.alalkipgen.autoflow.ui.subtitles.SubtitlesFixture.Line
import io.github.alalkipgen.autoflow.ui.subtitles.SubtitlesScreen
import io.github.alalkipgen.autoflow.ui.textFitProblems
import io.github.alalkipgen.autoflow.ui.theme.LocalUiFontFamily
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

/** Lint pills with Preview fix → Apply, "Only lines with warnings" in Subtitles and Dub script, flag off = nothing. */
@OptIn(ExperimentalTestApi::class, ExperimentalCoroutinesApi::class)
class LintChipsTest {
    @BeforeTest fun setupDispatcher() { Dispatchers.setMain(Dispatchers.Unconfined) }
    @AfterTest fun resetDispatcher() { Dispatchers.resetMain() }

    private val checks = LintChecks()
    private val marked = "**ဒီည** ထွက်မယ်"

    private fun findings(text: String = marked): List<LintFinding> = checks.check(listOf(LintLine("a", text)))["a"].orEmpty()

    private fun ComposeUiTest.pill(found: List<LintFinding>, language: UiLanguage = UiLanguage.ENGLISH, font: Float = 1f, applied: MutableList<String>? = null) =
        setContent {
            CompositionLocalProvider(LocalUiLanguage provides language, LocalDensity provides Density(1f, font), LocalUiFontFamily provides BurmeseTestFont.family) {
                Column(Modifier.padding(16.dp)) {
                    GlassCard { LintPill(found, "pill", fix = { f -> f.apply(marked) }) { _, text -> applied?.add(text) } }
                }
            }
        }

    @Test fun aPillCountsTheFindingsAndPreviewThenApplyChangesTheText() {
        for (language in UiLanguage.entries) runDesktopComposeUiTest(width = 360, height = 800) {
            val found = findings()
            assertEquals(listOf(LintRule.FORMATTING), found.map { it.rule })
            val applied = mutableListOf<String>()
            pill(found, language, applied = applied)
            onNodeWithTag("pill").assert(hasText("⚠ 1"))
            onNodeWithTag("pill").performSemanticsAction(SemanticsActions.OnClick)
            onNodeWithTag("pill-0").assertTextEquals(My.breakSyllables(LintChecks.text(found[0], language)))
            onNodeWithTag("pill-0-after").assertDoesNotExist()
            onNodeWithTag("pill-0-preview").performSemanticsAction(SemanticsActions.OnClick)
            onNodeWithTag("pill-0-after").assertTextEquals(My.breakSyllables("ဒီည ထွက်မယ်"))
            assertEquals(emptyList(), applied, "nothing changes before Apply")
            onNodeWithTag("pill-0-apply").performSemanticsAction(SemanticsActions.OnClick)
            assertEquals(listOf("ဒီည ထွက်မယ်"), applied)
            onNodeWithTag("pill-dialog").assertDoesNotExist()
        }
    }

    @Test fun aCleanLineHasNoPill() = runDesktopComposeUiTest(width = 360, height = 800) {
        pill(findings("ဒီည ထွက်မယ်"))
        waitForIdle()
        onNodeWithTag("pill").assertDoesNotExist()
    }

    private fun subtitles() = SubtitlesFixture(listOf(Line(1_000, 3_000, "We leave tonight.", "ဒီည ထွက်သွားရမယ်"),
        Line(4_000, 6_000, "Second line", "ဒုတိယ **စာကြောင်း**"), Line(7_000, 9_000, "Last line", "နောက်ဆုံး")), 12_000)

    private fun ComposeUiTest.showSubtitles(f: SubtitlesFixture, lint: LintChecks?, language: UiLanguage = UiLanguage.ENGLISH) {
        setContent {
            CompositionLocalProvider(LocalLintChecks provides lint, LocalUiLanguage provides language, LocalUiFontFamily provides BurmeseTestFont.family) {
                SubtitlesScreen(f.model, f.session, f.editor, player = f.paused, onBack = {})
            }
        }
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("subtitles-cue-c1").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun subtitlesShowThePillTheOnlyLinesFilterAndApplyTheFix() {
        for (language in UiLanguage.entries) runDesktopComposeUiTest(width = 412, height = 1400) {
            val f = subtitles()
            showSubtitles(f, checks, language)
            onNodeWithTag("subtitles-lint-c1").assertDoesNotExist()
            onNodeWithTag("subtitles-lint-c2").assert(hasText("⚠ 1"))
            onNodeWithTag("subtitles-lint-only").performSemanticsAction(SemanticsActions.OnClick)
            waitForIdle()
            onNodeWithTag("subtitles-cue-c1").assertDoesNotExist()
            onNodeWithTag("subtitles-cue-c3").assertDoesNotExist()
            onNodeWithTag("subtitles-cue-c2").assertExists()
            onNodeWithTag("subtitles-lint-c2").performSemanticsAction(SemanticsActions.OnClick)
            onNodeWithTag("subtitles-lint-c2-0-preview").performSemanticsAction(SemanticsActions.OnClick)
            onNodeWithTag("subtitles-lint-c2-0-apply").performSemanticsAction(SemanticsActions.OnClick)
            waitForIdle()
            assertEquals("ဒုတိယ စာကြောင်း", f.editor.state.value.draft!!.doc.cues.first { it.id == "c2" }.textMy)
            onNodeWithTag("subtitles-lint-c2").assertDoesNotExist()
        }
    }

    /** The amber "to check" chip goes to a line the filter hides by turning the filter off, never to another line. */
    @Test fun theNextLineToCheckShowsEvenWhenTheFilterHidesIt() = runDesktopComposeUiTest(width = 412, height = 1400) {
        val f = SubtitlesFixture(listOf(Line(1_000, 3_000, "We leave tonight.", "ဒီည ထွက်သွားရမယ်"),
            Line(2_500, 2_900, "Too short", "တိုလွန်း"), Line(7_000, 9_000, "Last line", "ဒုတိယ **စာကြောင်း**")), 12_000)
        showSubtitles(f, checks)
        onNodeWithTag("subtitles-lint-only").performSemanticsAction(SemanticsActions.OnClick)
        waitForIdle()
        onNodeWithTag("subtitles-cue-c1").assertDoesNotExist()
        onNodeWithTag("subtitles-issues").performSemanticsAction(SemanticsActions.OnClick)
        waitForIdle()
        val chosen = f.editor.state.value.selected!!
        assertNotEquals("c3", chosen, "a line with a timing check, not the one the filter shows")
        onNodeWithTag("subtitles-cue-$chosen").assertExists()
    }

    @Test fun withTheFlagOffSubtitlesHaveNoLintChipOrPill() = runDesktopComposeUiTest(width = 412, height = 1400) {
        showSubtitles(subtitles(), null)
        onNodeWithTag("subtitles-lint-only").assertDoesNotExist()
        onNodeWithTag("subtitles-lint-c2").assertDoesNotExist()
    }

    /** Dub script: a fix changes the spoken line only; the subtitle text stays. */
    @Test fun dubScriptFiltersToFlaggedLinesAndFixesTheSpokenLine() {
        for (language in UiLanguage.entries) runDesktopComposeUiTest(width = 412, height = 1600) {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            try {
                val f = SubtitlesFixture(listOf(Line(1_000, 4_000, "Hello.", "မင်္ဂလာပါ"), Line(5_000, 8_000, "We leave tonight.", "ဒီည ထွက်မယ်"),
                    Line(9_000, 12_000, "Back the next day.", "နောက်နေ့ ပြန်လာခဲ့တယ်")), 20_000, "Dub", scope, dub = true)
                val script = DubScriptModel(f.session, f.fs)
                script.open()
                check(script.setSpoken("c2", "*ဒီည* ထွက်မယ်"))
                setContent {
                    CompositionLocalProvider(LocalLintChecks provides checks, LocalUiLanguage provides language, LocalUiFontFamily provides BurmeseTestFont.family) {
                        DubbingScreen(script, f.model, f.session, f.editor, onBack = {}, player = { _, _, m, _ -> androidx.compose.foundation.layout.Box(m) })
                    }
                }
                waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("dub-row-c1").fetchSemanticsNodes().isNotEmpty() }
                onNodeWithTag("dub-lint-c1").assertDoesNotExist()
                onNodeWithTag("dub-lint-only").performSemanticsAction(SemanticsActions.OnClick)
                waitForIdle()
                onNodeWithTag("dub-row-c1").assertDoesNotExist()
                onNodeWithTag("dub-lint-c2").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
                onNodeWithTag("dub-lint-c2-0-preview").performSemanticsAction(SemanticsActions.OnClick)
                onNodeWithTag("dub-lint-c2-0-after").assertTextEquals(My.breakSyllables("ဒီည ထွက်မယ်"))
                onNodeWithTag("dub-lint-c2-0-apply").performSemanticsAction(SemanticsActions.OnClick)
                waitForIdle()
                val row = script.rows(f.session.open, script.state.value.doc!!).first { it.id == "c2" }
                assertEquals("ဒီည ထွက်မယ်" to "ဒီည ထွက်မယ်", row.spoken to row.textMy)
            } finally { scope.cancel() }
        }
    }

    /** Layout matrix: the dialog with its preview open, 360 / 412 / 840 / 1024 dp × font 1.0 / 1.3 / 2.0 × EN / MY. */
    @Test fun theDialogFitsEveryWidthFontAndLanguage() {
        val found = checks.check(listOf(LintLine("a", marked, "ထွက်ပါတယ် ဗီဒီယိုထဲမှာ ပြထားပါတယ်")))["a"].orEmpty()
        for (width in listOf(360, 412, 840, 1024)) for (font in listOf(1f, 1.3f, 2f)) for (language in UiLanguage.entries) {
            runDesktopComposeUiTest(width = width, height = 1400) {
                pill(found, language, font)
                onNodeWithTag("pill").performSemanticsAction(SemanticsActions.OnClick)
                onNodeWithTag("pill-0-preview").performSemanticsAction(SemanticsActions.OnClick)
                onNodeWithTag("pill-0-after").assertExists()
                assertEquals(emptyList(), textFitProblems(width, font, strict = true), "$width dp × $font × ${language.code}")
            }
        }
    }
}
