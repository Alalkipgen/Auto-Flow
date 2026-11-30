package io.github.alalkipgen.autoflow.ui.export

import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import io.github.alalkipgen.autoflow.core.audio.AudioCheckCache
import io.github.alalkipgen.autoflow.core.audio.AudioCheckResult
import io.github.alalkipgen.autoflow.core.audio.AudioMetrics
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.quality.ReadBackCache
import io.github.alalkipgen.autoflow.core.quality.ReadBackHeard
import io.github.alalkipgen.autoflow.core.recap.Lexicon
import io.github.alalkipgen.autoflow.core.recap.PreflightCheck
import io.github.alalkipgen.autoflow.core.recap.RecapBlock
import io.github.alalkipgen.autoflow.core.recap.RecapClip
import io.github.alalkipgen.autoflow.core.recap.RecapStory
import io.github.alalkipgen.autoflow.core.recap.RecapV2
import io.github.alalkipgen.autoflow.core.text.NumberSpeech
import io.github.alalkipgen.autoflow.platform.JvmFs
import io.github.alalkipgen.autoflow.ui.BurmeseTestFont
import io.github.alalkipgen.autoflow.ui.components.LocalCompact
import io.github.alalkipgen.autoflow.ui.i18n.*
import io.github.alalkipgen.autoflow.ui.quality.AudioChecks
import io.github.alalkipgen.autoflow.ui.quality.LintChecks
import io.github.alalkipgen.autoflow.ui.quality.ReadBacks
import io.github.alalkipgen.autoflow.ui.recap.*
import io.github.alalkipgen.autoflow.ui.shell.*
import io.github.alalkipgen.autoflow.ui.textFitProblems
import io.github.alalkipgen.autoflow.ui.theme.LocalUiFontFamily
import kotlin.test.*

/** P11-12 (next-level §7): the pre-flight reports lint, numbers, AudioCheck and read-back with their lines; warn only. */
@OptIn(ExperimentalTestApi::class)
class PreflightQualityTest {
    private fun quality(on: () -> Boolean = { true }): (JvmFs) -> PreflightQuality = { fs ->
        val lint = LintChecks(); val audio = AudioChecks(fs, null); val readBack = ReadBacks(fs, null)
        PreflightQuality(fs, lint = { lint.takeIf { on() } }, audio = { audio.takeIf { on() } }, readBack = { readBack.takeIf { on() } })
    }

    /** Block 2's take clips (measured); block 1's take was read back as other words; block 2 not read back yet. */
    private fun ExportHarness.seed() {
        val dir = fixture.dir.path
        val takes = fixture.project.recap!!.chosenTakes
        AudioCheckCache(fs, dir).put(AudioCheckResult(takes.getValue("stable-b").value, AudioMetrics(1.0, clippedRuns = 50), emptyList()))
        ReadBackCache(fs, dir).put(ReadBackHeard(takes.getValue("stable-a").value, "ဘာမှမဆိုင်တဲ့ စကား"))
        model.refresh()
    }

    private fun ExportHarness.report() = model.state.value.recap!!.preflight

    @Test fun eachCheckIsReportedWithItsLinesAndTheGatesStay() {
        val base = ExportHarness().use { h -> h.report() to h.model.state.value.canRender }
        ExportHarness(quality()).use { h ->
            h.seed()
            val report = h.report()
            val by = report.associateBy { it.reason }
            assertEquals(listOf(1, 2), by.getValue(PreflightCheck.Reason.LINT).lines.map { it.n }, "FIRST / SECOND are Latin (L1)")
            assertEquals(listOf("stable-b"), by.getValue(PreflightCheck.Reason.AUDIO).lines.map { it.block })
            assertEquals(listOf("stable-a"), by.getValue(PreflightCheck.Reason.READ_BACK).lines.map { it.block })
            assertEquals(1, by.getValue(PreflightCheck.Reason.NOT_READ_BACK).count)
            assertNull(by[PreflightCheck.Reason.NUMBERS], "numbers-as-words is off")
            assertNull(by[PreflightCheck.Reason.MIX], "no export yet")
            assertEquals(base.first, report.filter { it.reason in base.first.map { b -> b.reason } }, "the earlier items stay as they were")
            assertEquals(PreflightCheck.Reason.RIGHTS, report.last().reason)
            assertEquals(base.second, h.model.state.value.canRender, "warn only: the export gates are unchanged")
        }
    }

    @Test fun flagsOffReportNothingNew() {
        var on = false
        ExportHarness(quality { on }).use { h ->
            h.seed()
            val off = h.report()
            assertEquals(ExportHarness().use { it.report() }, off)
            on = true
            h.model.refresh()
            assertTrue(h.report().size > off.size)
        }
    }

    @Test fun ambiguousNumbersCountWhileNumbersAsWordsIsOn() {
        val story = RecapStory(source = "manual", blocks = listOf(RecapBlock("a", listOf(RecapClip(0, 4_000)), "1/2 နဲ့ 10"),
            RecapBlock("b", listOf(RecapClip(4_000, 8_000)), "10 ယောက်")))
        val q = PreflightQuality(InMemoryFileSystem())
        assertNull(q.of("/p", RecapV2(), story).numbers)
        assertEquals(mapOf("a" to 1, "b" to 0), q.of("/p", RecapV2(), story, Lexicon(numbers = NumberSpeech())).numbers)
    }

    /** A line opens its block on its step; every text fits at 360 / 412 / 840 / 1024 dp × font 1.0 / 1.3 / 2.0 × EN / MY. */
    @Test fun aLineOpensItsBlockAndTheReportFitsEveryLayout() {
        for (width in listOf(360, 412, 840, 1024)) for (font in listOf(1f, 1.3f, 2f)) for (language in UiLanguage.entries)
            runDesktopComposeUiTest(width = width, height = 900) {
                ExportHarness(quality()).use { h ->
                    h.seed()
                    var nav by mutableStateOf(V2Nav(dest = StudioV2Dest.PROJECTS, projectScreen = "Export", recapStep = RecapStep.STYLE))
                    setContent { CompositionLocalProvider(LocalCompact provides (width < 600), LocalDensity provides Density(1f, font),
                        LocalUiLanguage provides language, LocalUiFontFamily provides BurmeseTestFont.family) {
                        StudioV2Shell(StudioV2Dest.PROJECTS, {}, 0, width.toFloat()) {
                            if (nav.projectScreen == "Export") StudioExportScreen(h.model, h.recap, width.toFloat(),
                                RecapNavigation({}, {}, {}), onPreflightFix = { nav = v2PreflightFix(nav, it) })
                            else StudioRecapScreen(h.recap, nav.recapStep, width.toFloat(), { nav = nav.copy(projectScreen = "Export") },
                                RecapNavigation({ nav = v2Back(nav, true)!! }, {}, {}))
                        }
                    } }
                    waitForIdle()
                    val where = "${language.code} $width/$font"
                    onNodeWithTag("preflight-lines-LINT").performScrollTo()
                    assertEquals(emptyList(), textFitProblems(width, font), where)
                    val mine = listOf(UiText.PREFLIGHT_LINT, UiText.PREFLIGHT_AUDIO, UiText.PREFLIGHT_READ_BACK, UiText.PREFLIGHT_NOT_READ_BACK)
                        .map { it.text(language, "n" to 1).take(12) } + listOf(1, 2).map { UiText.PREFLIGHT_LINE.text(language, "n" to it) }
                    assertEquals(emptyList(), textFitProblems(width, font, strict = true).filter { p -> mine.any { it in p.replace("\u200B", "") } }, where)
                    fun open(tag: String, step: RecapStep, n: Int) {
                        nav = nav.copy(projectScreen = "Export"); waitForIdle()
                        onNodeWithTag(tag).performScrollTo().assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
                        waitForIdle()
                        assertEquals("Recap" to step, nav.projectScreen to nav.recapStep, where)
                        onNodeWithTag("voice-detail-number").assertTextEquals(UiText.V3_BLOCK_OF.text(language, "n" to n, "total" to 2))
                        assertNull(h.recap.pendingBlock.value, "taken once")
                    }
                    open("preflight-line-READ_BACK-1", RecapStep.VOICE, 1)
                    open("preflight-line-LINT-2", RecapStep.STORY, 2)
                }
            }
    }
}
