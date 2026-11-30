package io.github.alalkipgen.autoflow.ui.quality

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.audio.*
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.model.ArtifactKind
import io.github.alalkipgen.autoflow.core.model.DubTake
import io.github.alalkipgen.autoflow.core.model.DubbingTool
import io.github.alalkipgen.autoflow.core.store.ArtifactStore
import io.github.alalkipgen.autoflow.platform.JvmFs
import io.github.alalkipgen.autoflow.ui.BurmeseTestFont
import io.github.alalkipgen.autoflow.ui.components.GlassCard
import io.github.alalkipgen.autoflow.ui.components.LocalCompact
import io.github.alalkipgen.autoflow.ui.dubbing.*
import io.github.alalkipgen.autoflow.ui.i18n.LocalUiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.UiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.recap.*
import io.github.alalkipgen.autoflow.ui.shell.StudioV2Dest
import io.github.alalkipgen.autoflow.ui.shell.StudioV2Shell
import io.github.alalkipgen.autoflow.ui.subtitles.SubtitlesFixture
import io.github.alalkipgen.autoflow.ui.textFitProblems
import io.github.alalkipgen.autoflow.ui.theme.LocalUiFontFamily
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** P11-2b: AudioCheck pills on Recap takes, Dubbing lines and exports; the dialog in plain words; flag off = no pill. */
@OptIn(ExperimentalTestApi::class)
class AudioCheckPillTest {
    private val clean = AudioMetrics(2.0, leadSec = .1, tailSec = .2, longestPauseSec = .3, silenceSec = .6, lufs = -16.0, truePeakDb = -2.0)
    private val bad = clean.copy(clippedRuns = 3, truePeakDb = .4, longestPauseSec = 1.6)
    private val file = "/P/artifacts/x.wav"

    private fun checks(m: AudioMetrics): AudioChecks {
        val fs = InMemoryFileSystem().apply { createDirectories("/P/artifacts"); writeDurably(file, ByteArray(4)) }
        AudioCheckCache(fs, "/P").put(AudioCheckResult("au_0123456789ab", m, emptyList()))
        return AudioChecks(fs, null)
    }

    private fun ComposeUiTest.show(checks: AudioChecks?, language: UiLanguage = UiLanguage.ENGLISH, font: Float = 1f, mix: Boolean = false) = setContent {
        CompositionLocalProvider(LocalAudioChecks provides checks, LocalUiLanguage provides language, LocalDensity provides Density(1f, font),
            LocalUiFontFamily provides BurmeseTestFont.family) {
            Column(Modifier.padding(16.dp)) {
                GlassCard {
                    if (mix) MixCheck("/P", file, "s", -14.0, "pill")
                    else AudioCheckPill("/P", "au_0123456789ab", file, "pill", findings = { c, m -> c.findings(m) })
                }
            }
        }
    }

    private fun ComposeUiTest.pillText(): String =
        onNodeWithTag("pill").fetchSemanticsNode().config[SemanticsProperties.ContentDescription].joinToString()

    @Test fun aCleanTakeIsATickAndItsDialogSaysSoWithTheMeasuredNumbers() = runDesktopComposeUiTest(width = 360, height = 800) {
        show(checks(clean))
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("pill").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("pill").assert(hasText("✓"))
        assertEquals("Audio check: Audio looks fine", pillText())
        onNodeWithTag("pill").performSemanticsAction(SemanticsActions.OnClick)
        onNodeWithTag("pill-ok").assertTextEquals("Audio looks fine")
        onNodeWithTag("pill-row-lufs").assert(hasAnyDescendant(hasText("-16.0 LUFS")))
        onNodeWithTag("pill-row-peak").assert(hasAnyDescendant(hasText("-2.0 dBTP")))
        onNodeWithTag("pill-row-length").assert(hasAnyDescendant(hasText("2.0 s")))
        onNodeWithTag("pill-close").performClick()
        onNodeWithTag("pill-dialog").assertDoesNotExist()
    }

    @Test fun findingsAreCountedAndEachIsOnePlainSentence() {
        for (language in UiLanguage.entries) runDesktopComposeUiTest(width = 360, height = 800) {
            show(checks(bad), language)
            waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("pill").fetchSemanticsNodes().isNotEmpty() }
            onNodeWithTag("pill").assert(hasText("⚠ 3"))
            onNodeWithTag("pill").performSemanticsAction(SemanticsActions.OnClick)
            for (f in listOf(AudioFinding(AudioFindingKind.PEAK, .4), AudioFinding(AudioFindingKind.CLIPPING, 3.0), AudioFinding(AudioFindingKind.LONG_PAUSE, 1.6)))
                onNodeWithTag("pill-${f.kind.name.lowercase()}").assertTextEquals(AudioChecks.text(f, language))
            onNodeWithTag("pill-ok").assertDoesNotExist()
        }
    }

    @Test fun anExportIsCheckedAsAMixAgainstItsTarget() = runDesktopComposeUiTest(width = 360, height = 800) {
        val fs = InMemoryFileSystem().apply { createDirectories("/P/artifacts"); writeDurably(file, ByteArray(4)) }
        val hash = AudioChecks.MIX + io.github.alalkipgen.autoflow.core.hash.Sha256.hex("$file|s".encodeToByteArray()).take(24)
        AudioCheckCache(fs, "/P").put(AudioCheckResult(hash, clean.copy(lufs = -10.0, longestPauseSec = 5.0), emptyList()))
        show(AudioChecks(fs, null), mix = true)
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("pill").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText("Audio check").assertExists()
        onNodeWithTag("pill").performSemanticsAction(SemanticsActions.OnClick)
        onNodeWithTag("pill-louder").assertTextEquals("Louder than the export target")
        onNodeWithTag("pill-long_pause").assertDoesNotExist() // a mix gets no speech rules
    }

    @Test fun withTheFlagOffThereIsNoPill() = runDesktopComposeUiTest(width = 360, height = 800) {
        show(null)
        waitForIdle()
        onNodeWithTag("pill").assertDoesNotExist()
    }

    /** Every Dubbing line with a take gets its pill; the loud one is compared with the project's median take. */
    @Test fun dubbingLinesShowTheirPillAgainstTheMedianTake() = runDesktopComposeUiTest(width = 360, height = 1600) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val f = SubtitlesFixture((1..3).map { n -> SubtitlesFixture.Line(n * 5_000L - 4_000, n * 5_000L - 2_000, "Line $n.", "စာကြောင်း $n") },
                20_000, "Dub", scope, dub = true)
            val script = DubScriptModel(f.session, f.fs)
            script.open(); check(script.approve())
            val open = f.session.open!!
            val art = ArtifactStore(f.fs, open.dir)
            val lock = io.github.alalkipgen.autoflow.core.recap.VoiceLock("gemini", "tts-a", "Kore", "my")
            val takes = script.state.value.doc!!.cues.associate { c ->
                c.id to DubTake((art.put("RIFF-${c.id}".encodeToByteArray(), ArtifactKind.AUDIO, "wav") as CoreResult.Ok).value.id,
                    io.github.alalkipgen.autoflow.core.dubbing.DubRules.takeKey(c, io.github.alalkipgen.autoflow.core.recap.Lexicon.EMPTY, lock, null), 1_500)
            }
            check(f.session.update(open.dir, open.project.id) { it.copy(dubbing = (it.dubbing ?: DubbingTool()).copy(lock = lock, takes = takes)) } is CoreResult.Ok)
            val cache = AudioCheckCache(f.fs, open.dir)
            takes.forEach { (id, t) -> cache.put(AudioCheckResult(t.au.value, clean.copy(lufs = if (id == "c2") -8.0 else -16.0), emptyList())) }
            val voice = DubVoiceModel(f.session, null, null, scope)
            setContent {
                CompositionLocalProvider(LocalAudioChecks provides AudioChecks(f.fs, null), LocalUiFontFamily provides BurmeseTestFont.family) {
                    DubbingScreen(script, f.model, f.session, f.editor, onBack = {}, player = { _, _, m, _ -> androidx.compose.foundation.layout.Box(m) }, voice = voice)
                }
            }
            waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("dub-voice-rows").fetchSemanticsNodes().isNotEmpty() }
            onNodeWithTag("dub-voice-rows").performScrollToKey("c1")
            waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("dub-audio-c1").fetchSemanticsNodes().isNotEmpty() }
            onNodeWithTag("dub-audio-c1").assert(hasText("✓"))
            onNodeWithTag("dub-voice-rows").performScrollToKey("c2")
            waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("dub-audio-c2").fetchSemanticsNodes().isNotEmpty() }
            onNodeWithTag("dub-audio-c2").assert(hasText("⚠ 1"))
            onNodeWithTag("dub-audio-c2").performSemanticsAction(SemanticsActions.OnClick)
            onNodeWithTag("dub-audio-c2-louder").assertTextEquals("Louder than the other takes")
        } finally { scope.cancel() }
    }

    /** The selected Recap take is measured by the real ffmpeg in the background; its audio file stays byte for byte. */
    @Test fun aRecapTakeIsMeasuredInTheBackgroundAndNoAudioFileChanges() = runDesktopComposeUiTest(width = 412, height = 900) {
        val root = Files.createTempDirectory("audio-check-pill").toFile()
        val f = TakeWaveformFixture.create(root)
        val artifacts = File(f.dir, "artifacts")
        val before = TakeWaveformFixture.bytes(artifacts)
        val (session, _) = TakeWaveformFixture.session(f)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val media = TakeWaveformFixture.media(root)
        val model = RecapModel(session, JvmFs(), media, null, scope, thumbnailCacheDir = File(root, "cache").path)
        try {
            setContent {
                CompositionLocalProvider(LocalCompact provides true, LocalAudioChecks provides AudioChecks(JvmFs(), media),
                    LocalUiFontFamily provides BurmeseTestFont.family) {
                    StudioV2Shell(StudioV2Dest.PROJECTS, {}, 0, 412f) { StudioRecapScreen(model, RecapStep.VOICE, 412f, {}, RecapNavigation({}, {}, {})) }
                }
            }
            onNodeWithTag("voice-open-0").performScrollTo().performMouseInput { click() }
            val block = f.story.blocks.first().id
            val n = f.project.recap!!.takes.count { it.block == block }
            val take = f.project.recap!!.takeFor(block)!!.audio.value
            waitUntil(timeoutMillis = 30_000) { onAllNodesWithTag("voice-take-audio-$n").fetchSemanticsNodes().isNotEmpty() }
            assertTrue(File(f.dir, ".cache/audio-check/$take.json").isFile, "cached under the project's .cache by the take's hash")
            onNodeWithTag("voice-take-audio-$n").performSemanticsAction(SemanticsActions.OnClick)
            onNodeWithTag("voice-take-audio-$n-row-length").assertExists()
            assertEquals(before, TakeWaveformFixture.bytes(artifacts), "no audio file changed")
        } finally { scope.cancel(); root.deleteRecursively() }
    }

    /** Layout matrix (next-level R2): the dialog with three findings, 360 / 412 / 840 / 1024 dp × font 1.0 / 1.3 / 2.0 × EN / MY. */
    @Test fun theDialogFitsEveryWidthFontAndLanguage() {
        for (width in listOf(360, 412, 840, 1024)) for (font in listOf(1f, 1.3f, 2f)) for (language in UiLanguage.entries) {
            runDesktopComposeUiTest(width = width, height = 1400) {
                show(checks(bad), language, font)
                waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("pill").fetchSemanticsNodes().isNotEmpty() }
                onNodeWithTag("pill").performSemanticsAction(SemanticsActions.OnClick)
                onNodeWithTag("pill-clipping").assertExists()
                assertEquals(emptyList(), textFitProblems(width, font, strict = true), "$width dp × $font × ${language.code}")
            }
        }
    }
}
