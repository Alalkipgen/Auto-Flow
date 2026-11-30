package io.github.alalkipgen.autoflow.ui.dubbing

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import io.github.alalkipgen.autoflow.core.model.CastGender
import io.github.alalkipgen.autoflow.core.model.DubSpeaker
import io.github.alalkipgen.autoflow.core.model.DubbingTool
import io.github.alalkipgen.autoflow.core.subtitles.SpeakerConfidence
import io.github.alalkipgen.autoflow.ui.BurmeseTestFont
import io.github.alalkipgen.autoflow.ui.components.LocalCompact
import io.github.alalkipgen.autoflow.ui.i18n.LocalUiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.UiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.quality.LintChecks
import io.github.alalkipgen.autoflow.ui.quality.LocalLintChecks
import io.github.alalkipgen.autoflow.ui.subtitles.SubtitleVersions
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
 * P12-4 (L11, §6.8): with `labs.speakerDub` and lint on, a Dub script line whose speaker leaves the register they keep
 * with the same listener, or a confirmed woman saying a man's "I", gets a lint pill with the L11 text; the texts fit at
 * 360 / 1024 dp × font 1.0 / 2.0 × EN / MY. Without the speakers (flag off) the same lines have no L11 finding.
 */
@OptIn(ExperimentalTestApi::class)
class DubPronounLintTest {
    private val lines = listOf(
        Line(1_000, 3_000, "I'm going.", "ကျွန်တော် သွားမယ်။"),
        Line(4_000, 6_000, "Fine.", "ကောင်းပြီ။"),
        Line(7_000, 9_000, "Are you coming?", "ခင်ဗျား လာမလား။"),
        Line(10_000, 12_000, "I'm not.", "ကျွန်တော် မလာဘူး။"),
        Line(13_000, 15_000, "I'm not going.", "ငါ မသွားဘူး။"))

    private fun seed(f: SubtitlesFixture) {
        val versions = SubtitleVersions(f.session, f.fs, kotlin.time.Clock.System)
        val open = f.session.open!!
        val doc = versions.read(open.dir, open.project.subtitles!!.current!!)!!
        versions.save(open.dir, doc.copy(cues = doc.cues.mapIndexed { i, c -> c.copy(speaker = if (i % 2 == 0) "S1" else "S2", speakerConfidence = SpeakerConfidence.CONFIRMED) })) { p ->
            p.copy(dubbing = (p.dubbing ?: DubbingTool()).copy(speakers = listOf(
                DubSpeaker("S1", "ကိုကို", CastGender.MALE, confirmed = true), DubSpeaker("S2", "မမ", CastGender.FEMALE, confirmed = true))))
        }
    }

    private fun ComposeUiTest.text(tag: String) = onNodeWithTag(tag).fetchSemanticsNode().config[SemanticsProperties.Text].joinToString { it.text }

    @Test fun aPairSwitchAndTheOtherGendersIGetAPillThatFits() {
        for (width in listOf(360, 1024)) for (font in listOf(1f, 2f)) for (language in UiLanguage.entries)
            runDesktopComposeUiTest(width = width, height = 1400) {
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
                try {
                    val f = SubtitlesFixture(lines, 60_000, "Dub", scope, dub = true).also { seed(it) }
                    val script = DubScriptModel(f.session, f.fs)
                    val model = DubSpeakersModel(f.session, null, null, scope, fs = f.fs, script = script)
                    setContent {
                        CompositionLocalProvider(LocalCompact provides (width < 600), LocalDensity provides Density(1f, font),
                            LocalUiLanguage provides language, LocalUiFontFamily provides BurmeseTestFont.family,
                            LocalDubSpeakers provides model, LocalLintChecks provides LintChecks()) {
                            DubbingScreen(script, f.model, f.session, f.editor, onBack = {}, player = { _, _, m, _ -> androidx.compose.foundation.layout.Box(m) })
                        }
                    }
                    waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("dub-line-speaker-c1").fetchSemanticsNodes().isNotEmpty() }
                    val where = "${language.code} $width/$font"
                    // c5: ကိုကို speaks to မမ politely in c1 and c3, then ငါ.
                    onNodeWithTag("dub-rows").performScrollToKey("c5"); waitForIdle()
                    onNodeWithTag("dub-lint-c5").performSemanticsAction(SemanticsActions.OnClick); waitForIdle()
                    assertEquals(UiText.LINT_PRONOUN_PAIR.text(language, "p" to "ငါ", "w" to "ကျွန်တော်"),
                        text("dub-lint-c5-0").replace("\u200B", ""), where)
                    assertEquals(emptyList(), textFitProblems(width, font, minNodes = 3), where)
                    onNodeWithTag("dub-lint-c5-close").performSemanticsAction(SemanticsActions.OnClick); waitForIdle()
                    // c4: မမ (a confirmed woman) says ကျွန်တော်.
                    onNodeWithTag("dub-rows").performScrollToKey("c4"); waitForIdle()
                    onNodeWithTag("dub-lint-c4").performSemanticsAction(SemanticsActions.OnClick); waitForIdle()
                    assertEquals(UiText.LINT_PRONOUN_WOMAN.text(language, "p" to "ကျွန်တော်", "w" to "ကျွန်မ"),
                        text("dub-lint-c4-0").replace("\u200B", ""), where)
                    assertEquals(emptyList(), textFitProblems(width, font, minNodes = 3), where)
                } finally { scope.cancel() }
            }
    }

    @Test fun withoutSpeakersTheLinesHaveNoPronounFinding() = runDesktopComposeUiTest(width = 1024, height = 1400) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val f = SubtitlesFixture(lines, 60_000, "Dub", scope, dub = true).also { seed(it) }
            val script = DubScriptModel(f.session, f.fs)
            setContent {
                CompositionLocalProvider(LocalUiFontFamily provides BurmeseTestFont.family, LocalLintChecks provides LintChecks()) {
                    DubbingScreen(script, f.model, f.session, f.editor, onBack = {}, player = { _, _, m, _ -> androidx.compose.foundation.layout.Box(m) })
                }
            }
            waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("dub-rows").fetchSemanticsNodes().isNotEmpty() }
            onNodeWithTag("dub-rows").performScrollToKey("c5"); waitForIdle()
            assertTrue(onAllNodesWithTag("dub-lint-c5").fetchSemanticsNodes().isEmpty() && onAllNodesWithTag("dub-lint-c4").fetchSemanticsNodes().isEmpty())
        } finally { scope.cancel() }
    }
}
