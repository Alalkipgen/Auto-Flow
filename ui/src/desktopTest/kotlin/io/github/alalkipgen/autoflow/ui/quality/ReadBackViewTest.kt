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
import io.github.alalkipgen.autoflow.ai.fake.FakeTranscribeProvider
import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.audio.*
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.model.ArtifactKind
import io.github.alalkipgen.autoflow.core.model.DubTake
import io.github.alalkipgen.autoflow.core.model.DubbingTool
import io.github.alalkipgen.autoflow.core.store.ArtifactStore
import io.github.alalkipgen.autoflow.ui.BurmeseTestFont
import io.github.alalkipgen.autoflow.ui.components.GlassCard
import io.github.alalkipgen.autoflow.ui.dubbing.*
import io.github.alalkipgen.autoflow.ui.i18n.LocalUiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.UiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.subtitles.SubtitlesFixture
import io.github.alalkipgen.autoflow.ui.textFitProblems
import io.github.alalkipgen.autoflow.ui.theme.LocalUiFontFamily
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** P11-3b: ✨ Read back in the take dialog and "Read back all" on the Voice step; every run asks with its cost first. */
@OptIn(ExperimentalTestApi::class)
class ReadBackViewTest {
    private val clean = AudioMetrics(2.0, leadSec = .1, tailSec = .2, longestPauseSec = .3, silenceSec = .6, lufs = -16.0, truePeakDb = -2.0)
    private val file = "/P/artifacts/x.wav"
    private val hash = "au_0123456789ab"
    private val fs = InMemoryFileSystem().apply { createDirectories("/P/artifacts"); writeDurably(file, ByteArray(32_000)) }
    private val unconfined = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    init { AudioCheckCache(fs, "/P").put(AudioCheckResult(hash, clean, emptyList())) }

    private fun ComposeUiTest.show(readBacks: ReadBacks?, language: UiLanguage = UiLanguage.ENGLISH, font: Float = 1f) = setContent {
        CompositionLocalProvider(LocalAudioChecks provides AudioChecks(fs, null), LocalReadBacks provides readBacks, LocalUiLanguage provides language,
            LocalDensity provides Density(1f, font), LocalUiFontFamily provides BurmeseTestFont.family) {
            Column(Modifier.padding(16.dp)) {
                GlassCard {
                    AudioCheckPill("/P", hash, file, "pill", findings = { c, m -> c.findings(m) },
                        readBack = ReadBacks.Clip(hash, file, "ကျွန်တော် သွားမယ်"))
                }
            }
        }
    }

    private fun ComposeUiTest.openPill() {
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("pill").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("pill").performSemanticsAction(SemanticsActions.OnClick)
    }

    @Test fun theTakeDialogAsksWithTheCostRangeThenShowsTheDiff() = runDesktopComposeUiTest(width = 412, height = 1000) {
        val fake = FakeTranscribeProvider(readBack = { "ကျွန်တော် သွားဘူး" })
        show(ReadBacks(fs, fake, scope = unconfined))
        openPill()
        onNodeWithTag("pill").assert(hasText("✓"))
        onNodeWithTag("pill-read-back-info").assertTextEquals(UiText.READ_BACK_INFO.text(UiLanguage.ENGLISH))
        onNodeWithTag("pill-read-back").performClick()
        // 2 s × (32 + 12) tokens + 300 for the request = 388 → × 0.8 … × 1.3
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("About 310–504 tokens · 1 requests").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(0, fake.calls, "nothing is sent before the approval")
        onNodeWithTag("pill-read-back-go").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("pill-read-back-result").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(1, fake.calls)
        onNodeWithTag("pill-read-back-result").assertTextEquals("25 % different")
        onNodeWithTag("pill-diff-missing").assertTextEquals("မယ်")
        onNodeWithTag("pill-diff-extra").assertTextEquals("ဘူး")
        onNodeWithTag("pill").assert(hasText("⚠ 1"))
        assertTrue(fs.exists("/P/.cache/read-back/$hash.json"), "kept by the take's hash")
    }

    @Test fun cancelSendsNothingAndAMatchingTakeSaysSo() {
        for (language in UiLanguage.entries) runDesktopComposeUiTest(width = 360, height = 1000) {
            val fake = FakeTranscribeProvider(readBack = { "ကျွန်တော်သွားမယ်။" })
            show(ReadBacks(InMemoryFileSystem().also { copy -> copy.createDirectories("/P/artifacts"); copy.writeDurably(file, ByteArray(32_000)) }, fake,
                scope = unconfined), language)
            openPill()
            onNodeWithTag("pill-read-back").performClick()
            onNodeWithTag("pill-read-back-cancel").performClick()
            assertEquals(0, fake.calls)
            onNodeWithTag("pill-read-back").performClick()
            onNodeWithTag("pill-read-back-go").performClick()
            waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("pill-read-back-result").fetchSemanticsNodes().isNotEmpty() }
            onNodeWithTag("pill-read-back-result").assertTextEquals(UiText.READ_BACK_SAME.text(language))
            onNodeWithTag("pill-diff").assertDoesNotExist()
        }
    }

    @Test fun withTheFlagOffThereIsNoReadBack() = runDesktopComposeUiTest(width = 360, height = 800) {
        show(null)
        openPill()
        onNodeWithTag("pill-row-length").assertExists()
        onNodeWithTag("pill-read-back").assertDoesNotExist()
        onNodeWithTag("pill-read-back-info").assertDoesNotExist()
    }

    /** The Dubbing Voice step reads back every voiced line in one approved run and says how many differ. */
    @Test fun readBackAllOnTheDubbingVoiceStep() = runDesktopComposeUiTest(width = 360, height = 1600) {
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
            val voice = DubVoiceModel(f.session, null, null, scope)
            val fake = FakeTranscribeProvider(readBack = { if (it.n == 2) "စာကြောင်း ၂" else "တခြား" })
            setContent {
                CompositionLocalProvider(LocalReadBacks provides ReadBacks(f.fs, fake, scope = scope), LocalUiFontFamily provides BurmeseTestFont.family) {
                    DubbingScreen(script, f.model, f.session, f.editor, onBack = {}, player = { _, _, m, _ -> androidx.compose.foundation.layout.Box(m) }, voice = voice)
                }
            }
            waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("dub-voice-rows").fetchSemanticsNodes().isNotEmpty() }
            onNodeWithTag("dub-voice-rows").performScrollToKey("read-back")
            onNodeWithTag("dub-read-back-all").performClick()
            onNodeWithTag("dub-read-back-all-dialog").assertExists()
            onNodeWithTag("dub-read-back-all-read-back-info").assertExists()
            waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("· 1 requests", substring = true).fetchSemanticsNodes().isNotEmpty() }
            assertEquals(0, fake.calls)
            onNodeWithTag("dub-read-back-all-go").performClick()
            waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("dub-read-back-all-differ").fetchSemanticsNodes().isNotEmpty() }
            assertEquals(1, fake.calls, "three lines, one request")
            onNodeWithTag("dub-read-back-all-differ").assertTextEquals("2 differ from the text")
            onNodeWithTag("dub-read-back-all").assertDoesNotExist() // every line is read back
        } finally { scope.cancel() }
    }

    /** C-2 (D-196): with an Edge voice, Read back all sends the lines with a number or a name and a 5 % sample first. */
    @Test fun readBackAllSendsTheRiskyEdgeLinesFirst() = runDesktopComposeUiTest(width = 360, height = 1600) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val texts = listOf("ဒါဆို သွားကြစို့။", "ငါးဖမ်းသမား ၃ ယောက်။", "ဟုတ်ကဲ့။", "John ပြန်လာပြီ။", "မင်္ဂလာပါ။", "ကျေးဇူးပါ။")
            val f = SubtitlesFixture(texts.mapIndexed { i, t -> SubtitlesFixture.Line(i * 3_000L + 500, i * 3_000L + 2_500, "Line $i.", t) },
                20_000, "Dub", scope, dub = true)
            val script = DubScriptModel(f.session, f.fs)
            script.open(); check(script.approve())
            val open = f.session.open!!
            val art = ArtifactStore(f.fs, open.dir)
            val lock = io.github.alalkipgen.autoflow.core.recap.VoiceLock("edge", "edge", "my-MM-ThihaNeural", "my")
            val takes = script.state.value.doc!!.cues.associate { c ->
                c.id to DubTake((art.put("RIFF-${c.id}".encodeToByteArray(), ArtifactKind.AUDIO, "wav") as CoreResult.Ok).value.id,
                    io.github.alalkipgen.autoflow.core.dubbing.DubRules.takeKey(c, io.github.alalkipgen.autoflow.core.recap.Lexicon.EMPTY, lock, null), 1_500)
            }
            check(f.session.update(open.dir, open.project.id) { it.copy(dubbing = (it.dubbing ?: DubbingTool()).copy(lock = lock, takes = takes)) } is CoreResult.Ok)
            val voice = DubVoiceModel(f.session, null, null, scope)
            val heard = mutableListOf<Int>()
            val fake = FakeTranscribeProvider(readBack = { heard += it.n; "x" })
            setContent {
                CompositionLocalProvider(LocalReadBacks provides ReadBacks(f.fs, fake, scope = scope), LocalUiFontFamily provides BurmeseTestFont.family) {
                    DubbingScreen(script, f.model, f.session, f.editor, onBack = {}, player = { _, _, m, _ -> androidx.compose.foundation.layout.Box(m) }, voice = voice)
                }
            }
            waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("dub-voice-rows").fetchSemanticsNodes().isNotEmpty() }
            onNodeWithTag("dub-voice-rows").performScrollToKey("read-back")
            onNodeWithTag("dub-read-back-all").performClick()
            onNodeWithTag("dub-read-back-all-pick").assertTextContains("3 of 6 takes are worth checking", substring = true)
            onNodeWithTag("dub-read-back-all-every").assertTextEquals("All 6 takes")
            onNodeWithTag("dub-read-back-all-go").assertTextEquals("✨ Read back 3")
            assertEquals(0, fake.calls)
            onNodeWithTag("dub-read-back-all-go").performClick()
            waitUntil(timeoutMillis = 5_000) { fake.calls == 1 && onAllNodesWithTag("dub-read-back-all-running").fetchSemanticsNodes().isEmpty() }
            assertEquals(3, heard.size, "the number line, the name line and one sample")
            onNodeWithTag("dub-read-back-all").performClick()
            onNodeWithTag("dub-read-back-all-pick").assertDoesNotExist()
            onNodeWithTag("dub-read-back-all-every").assertDoesNotExist()
            onNodeWithTag("dub-read-back-all-go").performClick()
            waitUntil(timeoutMillis = 5_000) { fake.calls == 2 && onAllNodesWithTag("dub-read-back-all").fetchSemanticsNodes().isEmpty() }
            assertEquals(6, heard.size, "then the other three")
        } finally { scope.cancel() }
    }

    /** Layout matrix (next-level R2): the dialog with a diff, 360 / 412 / 840 / 1024 dp × font 1.0 / 1.3 / 2.0 × EN / MY. */
    @Test fun theDiffFitsEveryWidthFontAndLanguage() {
        for (width in listOf(360, 412, 840, 1024)) for (font in listOf(1f, 1.3f, 2f)) for (language in UiLanguage.entries) {
            runDesktopComposeUiTest(width = width, height = 1600) {
                val copy = InMemoryFileSystem().apply { createDirectories("/P/artifacts"); writeDurably(file, ByteArray(32_000)) }
                AudioCheckCache(copy, "/P").put(AudioCheckResult(hash, clean, emptyList()))
                io.github.alalkipgen.autoflow.core.quality.ReadBackCache(copy, "/P").put(io.github.alalkipgen.autoflow.core.quality.ReadBackHeard(hash, "ကျွန်တော် အခု သွားဘူး"))
                setContent {
                    CompositionLocalProvider(LocalAudioChecks provides AudioChecks(copy, null), LocalReadBacks provides ReadBacks(copy, null, scope = unconfined),
                        LocalUiLanguage provides language, LocalDensity provides Density(1f, font), LocalUiFontFamily provides BurmeseTestFont.family) {
                        Column(Modifier.padding(16.dp)) {
                            GlassCard { AudioCheckPill("/P", hash, file, "pill", findings = { c, m -> c.findings(m) }, readBack = ReadBacks.Clip(hash, file, "ကျွန်တော် သွားမယ်")) }
                        }
                    }
                }
                openPill()
                waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("pill-diff").fetchSemanticsNodes().isNotEmpty() }
                assertEquals(emptyList(), textFitProblems(width, font, strict = true), "$width dp × $font × ${language.code}")
            }
        }
    }
}
