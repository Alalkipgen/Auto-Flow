package io.github.alalkipgen.autoflow.ui.dubbing

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.dubbing.DubRules
import io.github.alalkipgen.autoflow.core.model.ArtifactKind
import io.github.alalkipgen.autoflow.core.model.DubOriginal
import io.github.alalkipgen.autoflow.core.model.DubTake
import io.github.alalkipgen.autoflow.core.model.DubbingTool
import io.github.alalkipgen.autoflow.core.recap.Lexicon
import io.github.alalkipgen.autoflow.core.recap.VoiceLock
import io.github.alalkipgen.autoflow.core.store.ArtifactStore
import io.github.alalkipgen.autoflow.ui.BurmeseTestFont
import io.github.alalkipgen.autoflow.ui.components.LocalCompact
import io.github.alalkipgen.autoflow.ui.i18n.LocalUiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.UiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.media.MediaTasks
import io.github.alalkipgen.autoflow.ui.subtitles.SubtitlesFixture
import io.github.alalkipgen.autoflow.ui.subtitles.SubtitlesFixture.Line
import io.github.alalkipgen.autoflow.ui.textFitProblems
import io.github.alalkipgen.autoflow.ui.theme.LocalUiFontFamily
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * P12-5: with `labs.speakerDub` the Export step's pre-flight has the Dub coverage card under the checklist — a spoken
 * line without a voice (Go to Script), no overlap, and the ducked original heard back up in a line (Go to Style) with the
 * line numbers and how many voices AudioCheck placed; the texts fit at 360 / 1024 dp × font 1.0 / 2.0 × EN / MY.
 * Flag off: no card.
 */
@OptIn(ExperimentalTestApi::class)
class DubCoverageUiTest {
    private val lines = listOf(
        Line(1_000, 3_000, "We have to leave tonight.", "ဒီည ထွက်သွားရမယ်။"),
        Line(10_000, 12_000, "Before the rain starts.", "မိုးမရွာခင် သွားရမယ်။"),
        Line(20_000, 22_000, "Trust me.", "ငါ့ကို ယုံပါ"))
    private val kore = VoiceLock("gemini", "tts-a", "Kore", "my")

    private inner class Harness(scope: CoroutineScope, speakerDub: Boolean) {
        val f = SubtitlesFixture(lines, 60_000, "Dub", scope, dub = true)
        val script = DubScriptModel(f.session, f.fs)
        val export = DubExportModel(f.session, f.fs, MediaTasks(DubExportModelTest.Queue(), scope), scope, speakerDub = { speakerDub })
        var went: DubStep? = null
        init {
            script.open(); check(script.approve())
            // c1 1 500 ms, c2 800 ms (its line is heard back up 950 ms), c3 no take yet; the original ducked.
            val open = f.session.open!!
            val art = ArtifactStore(f.fs, open.dir)
            val t = doc.cues.take(2).withIndex().associate { (i, c) ->
                c.id to DubTake((art.put("RIFF-${c.id}".encodeToByteArray(), ArtifactKind.AUDIO, "wav") as CoreResult.Ok).value.id,
                    DubRules.takeKey(c, Lexicon.EMPTY, kore, null), if (i == 0) 1_500 else 800)
            }
            check(f.session.update(open.dir, open.project.id) {
                it.copy(dubbing = (it.dubbing ?: DubbingTool()).copy(lock = kore, takes = t, original = DubOriginal(duck = true)))
            } is CoreResult.Ok)
        }
        val doc get() = script.state.value.doc!!
    }

    private fun ComposeUiTest.text(tag: String) = onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().config[SemanticsProperties.Text]
        .joinToString { it.text }.replace("\u200B", "")

    @Test fun theCoverageCardSaysWhatIsNotCoveredAndFits() {
        for (width in listOf(360, 1024)) for (font in listOf(1f, 2f)) for (language in UiLanguage.entries)
            runDesktopComposeUiTest(width = width, height = 2400) {
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
                try {
                    val h = Harness(scope, speakerDub = true)
                    setContent {
                        CompositionLocalProvider(LocalCompact provides (width < 600), LocalDensity provides Density(1f, font),
                            LocalUiLanguage provides language, LocalUiFontFamily provides BurmeseTestFont.family) {
                            ExportStep(h.export, h.f.session.open, h.doc, { h.went = it })
                        }
                    }
                    waitForIdle()
                    val where = "${language.code} $width/$font"
                    assertEquals(UiText.COVERAGE_NOT_DUBBED.text(language, "n" to 1, "lines" to "3"), text("dub-coverage-warn-dubbed"), where)
                    assertEquals(UiText.COVERAGE_NO_OVERLAP.text(language), text("dub-coverage-ok-overlap"), where)
                    assertEquals(UiText.COVERAGE_LEAK.text(language, "n" to 1, "s" to "1.0", "lines" to "2"), text("dub-coverage-warn-leak"), where)
                    assertEquals(UiText.COVERAGE_MEASURED.text(language, "m" to 0, "n" to 2), text("dub-coverage-measured"), where)
                    onNodeWithTag("dub-export").performScrollToNode(hasTestTag("dub-coverage-go-leak"))
                    assertEquals(emptyList(), textFitProblems(width, font, minNodes = 3), where)
                    onNodeWithTag("dub-coverage-go-leak").performSemanticsAction(SemanticsActions.OnClick); waitForIdle()
                    assertEquals(DubStep.STYLE, h.went, where)
                    onNodeWithTag("dub-coverage-go-dubbed").performSemanticsAction(SemanticsActions.OnClick); waitForIdle()
                    assertEquals(DubStep.SCRIPT, h.went, where)
                } finally { scope.cancel() }
            }
    }

    @Test fun flagOffNoCard() = runDesktopComposeUiTest(width = 1024, height = 2400) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val h = Harness(scope, speakerDub = false)
            setContent {
                CompositionLocalProvider(LocalUiFontFamily provides BurmeseTestFont.family) { ExportStep(h.export, h.f.session.open, h.doc, { h.went = it }) }
            }
            waitForIdle()
            assertTrue(onAllNodesWithTag("dub-export-checks").fetchSemanticsNodes().isNotEmpty())
            assertTrue(onAllNodesWithTag("dub-coverage").fetchSemanticsNodes().isEmpty())
        } finally { scope.cancel() }
    }
}
