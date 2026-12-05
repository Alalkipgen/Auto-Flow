package io.github.alalkipgen.autoflow.ui.dubbing

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.alalkipgen.autoflow.ai.config.EdgeTtsConfig
import io.github.alalkipgen.autoflow.ai.config.EdgeVoice
import io.github.alalkipgen.autoflow.core.model.CastGender
import io.github.alalkipgen.autoflow.core.model.DubbingTool
import io.github.alalkipgen.autoflow.core.recap.VoiceLock
import io.github.alalkipgen.autoflow.ui.BurmeseTestFont
import io.github.alalkipgen.autoflow.ui.components.LocalCompact
import io.github.alalkipgen.autoflow.ui.i18n.LocalUiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.My
import io.github.alalkipgen.autoflow.ui.i18n.UiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.subtitles.SubtitleVersions
import io.github.alalkipgen.autoflow.ui.subtitles.SubtitlesFixture
import io.github.alalkipgen.autoflow.ui.textFitProblems
import io.github.alalkipgen.autoflow.ui.theme.LocalUiFontFamily
import io.github.alalkipgen.autoflow.ui.voice.EdgeVoices
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A voice per speaker on the Voice step's Speakers card — Project voice until one is picked, the Gemini voices and
 * Edge Thiha / Nilar; Voices by gender fills the empty ones (the project voice's provider; none: Edge, else Gemini).
 * Each speaker's gender is the user's Male / Female chip (a tap on the chosen one clears it; the hint shows while one
 * is not chosen). Every text fits at 360 / 412 / 840 / 1024 dp × font 1.0 / 1.3 / 2.0 × EN / MY.
 */
@OptIn(ExperimentalTestApi::class)
class DubSpeakerVoicesTest {
    private val edge = EdgeTtsConfig(model = "edge-tts", voices = listOf(
        EdgeVoice("my-MM-ThihaNeural", "Thiha", "male", "my"), EdgeVoice("my-MM-NilarNeural", "Nilar", "female", "my")))
    private val thiha = VoiceLock(EdgeVoices.PROVIDER, "edge-tts", "my-MM-ThihaNeural", "my")
    private val nilar = VoiceLock(EdgeVoices.PROVIDER, "edge-tts", "my-MM-NilarNeural", "my")

    @Test fun theDefaultFollowsGenderAndTheProjectVoicesProvider() {
        val models = listOf("tts-a")
        assertEquals(thiha, SpeakerVoices.byGender(CastGender.MALE, null, edge, models), "no project voice: Edge (free) first")
        assertEquals(nilar, SpeakerVoices.byGender(CastGender.FEMALE, nilar, edge, models))
        val gemini = VoiceLock("gemini", "tts-b", "Puck", "my")
        assertEquals(VoiceLock("gemini", "tts-b", "Charon", "my"), SpeakerVoices.byGender(CastGender.MALE, gemini, edge, models), "the project's model")
        assertEquals(VoiceLock("gemini", "tts-a", "Kore", "my"), SpeakerVoices.byGender(CastGender.FEMALE, null, null, models), "no Edge: Gemini")
        assertEquals(VoiceLock("gemini", "tts-b", "Charon", "my"), SpeakerVoices.byGender(CastGender.MALE, gemini, edge, emptyList()))
        assertEquals(nilar, SpeakerVoices.byGender(CastGender.FEMALE, VoiceLock("gemini", "", "Puck", "my"), edge, emptyList()), "no Gemini model: Edge")
        assertNull(SpeakerVoices.byGender(CastGender.UNKNOWN, null, edge, models), "unknown: the project voice")
        assertNull(SpeakerVoices.byGender(CastGender.MALE, null, null, emptyList()), "nothing to offer")
    }

    private class Harness(scope: CoroutineScope) {
        val f = SubtitlesFixture(DubSpeakerEditsTest.lines, 60_000, "Dub", scope, dub = true).also { DubSpeakerEditsTest.seed(it) }
        val model = DubSpeakersModel(f.session, null, null, scope, fs = f.fs)
        val open get() = f.session.open!!
        val version get() = open.project.subtitles!!.current!!
        val doc get() = SubtitleVersions(f.session, f.fs, kotlin.time.Clock.System).read(open.dir, version)!!
        fun voice(id: String) = open.project.dubbing!!.speakers.single { it.id == id }.voice
        fun gender(id: String) = open.project.dubbing!!.speakers.single { it.id == id }.gender
    }

    private fun run(body: Harness.() -> Unit) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try { Harness(scope).body() } finally { scope.cancel() }
    }

    @Test fun voicesAreSpeakerFactsAndByGenderFillsOnlyTheEmptyOnes() = run {
        val v = version
        assertTrue(model.setVoice("S2", VoiceLock("gemini", "tts-a", "Aoede", "my")))
        assertEquals(1, model.voicesByGender(null, edge, listOf("tts-a")), "S1 only: S2 has one")
        assertEquals(thiha, voice("S1"))
        assertEquals(VoiceLock("gemini", "tts-a", "Aoede", "my"), voice("S2"))
        assertEquals(0, model.voicesByGender(null, edge, listOf("tts-a")))
        assertTrue(model.setVoice("S1", null))
        assertNull(voice("S1"))
        assertEquals(v, version, "no line changed")
    }

    private fun ComposeUiTest.text(tag: String) = onNodeWithTag(tag).fetchSemanticsNode().config[SemanticsProperties.Text].joinToString { it.text }
    private fun ComposeUiTest.tap(tag: String) { onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick); waitForIdle() }

    @Test fun theCardPicksAVoicePerSpeakerAndFitsEveryLayout() {
        for (width in listOf(360, 412, 840, 1024)) for (font in listOf(1f, 1.3f, 2f)) for (language in UiLanguage.entries)
            runDesktopComposeUiTest(width = width, height = 1800) {
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
                try {
                    val h = Harness(scope)
                    val voice = DubVoiceModel(h.f.session, null, null, scope, models = listOf("tts-a"), edgeVoices = { edge })
                    setContent {
                        CompositionLocalProvider(LocalCompact provides (width < 600), LocalDensity provides Density(1f, font),
                            LocalUiLanguage provides language, LocalUiFontFamily provides BurmeseTestFont.family, LocalDubSpeakers provides h.model) {
                            val open by h.f.current.state.collectAsState()
                            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(12.dp)) {
                                DubSpeakersCard(open, h.doc, idle = true, voice = voice)
                            }
                        }
                    }
                    waitForIdle()
                    val where = "${language.code} $width/$font"
                    val mine = listOf(UiText.SPEAKER_VOICES, UiText.SPEAKER_VOICE_PROJECT, UiText.SPEAKER_VOICES_NOTE, UiText.SPEAKER_GENDER_HINT,
                        UiText.CAST_MALE, UiText.CAST_FEMALE).map { it.text(language) } +
                        UiText.SPEAKER_VOICES_BY_GENDER.text(language, "n" to 2)
                    fun fits() {
                        assertEquals(emptyList(), textFitProblems(width, font, minNodes = 3), where)
                        assertEquals(emptyList(), textFitProblems(width, font, strict = true, minNodes = 3)
                            .filter { p -> mine.any { it.take(10) in p.replace("\u200B", "") } }, where)
                    }
                    assertEquals(My.breakSyllables(UiText.SPEAKER_VOICE_PROJECT.text(language)), text("dub-speaker-voice-S1-current"), where)
                    // How voices and genders work is behind the label's ⓘ, not on the card.
                    listOf("dub-speaker-voices-note", "dub-speaker-gender-hint").forEach { onNodeWithTag(it).assertDoesNotExist() }
                    tap("dub-speaker-voices-info")
                    listOf(UiText.SPEAKER_VOICES_NOTE, UiText.SPEAKER_GENDER_HINT).forEach { t ->
                        onNode(hasText(My.breakSyllables(t.text(language))) and hasAnyAncestor(hasTestTag("info-dialog"))).assertExists()
                    }
                    fits()
                    tap("info-close")
                    onNodeWithTag("dub-speaker-voice-S1-gender-male").assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "selected"))
                    onNodeWithTag("dub-speaker-voice-S2-gender-female").assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "selected"))
                    // The user's gender: a tap on the chosen one clears it (the hint shows, Voices by gender skips speaker S2), a tap sets it.
                    tap("dub-speaker-voice-S2-gender-female")
                    assertEquals(CastGender.UNKNOWN, h.gender("S2"), where)
                    onNodeWithTag("dub-speaker-gender-hint").assertDoesNotExist()
                    assertEquals(My.breakSyllables(UiText.SPEAKER_VOICES_BY_GENDER.text(language, "n" to 1)), text("dub-speaker-voices-gender"), where)
                    fits()
                    tap("dub-speaker-voice-S2-gender-female")
                    assertEquals(CastGender.FEMALE, h.gender("S2"), where)
                    onNodeWithTag("dub-speaker-gender-hint").assertDoesNotExist()
                    tap("dub-speaker-voices-gender")
                    assertEquals(thiha to nilar, h.voice("S1") to h.voice("S2"), where)
                    assertEquals("Thiha · Edge", text("dub-speaker-voice-S1-current").replace("\u200B", ""), where)
                    onNodeWithTag("dub-speaker-voices-gender").assertDoesNotExist()

                    tap("dub-speaker-voice-S1-expand")
                    onNodeWithTag("dub-speaker-voice-S1-chips").assertExists()
                    onNodeWithTag("dub-speaker-voice-S1-edge-Thiha").assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "selected"))
                    fits()
                    tap("dub-speaker-voice-S1-Kore")
                    assertEquals(VoiceLock("gemini", "tts-a", "Kore", "my"), h.voice("S1"), where)
                    onNodeWithTag("dub-speaker-voice-S1-Kore").assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "selected"))
                    tap("dub-speaker-voice-S1-project")
                    assertNull(h.voice("S1"), where)
                    onNodeWithTag("dub-speaker-voices-gender").assertExists()
                    fits()
                } finally { scope.cancel() }
            }
    }

    @Test fun theProjectVoiceIsNamedWhenSet() {
        runDesktopComposeUiTest(width = 412, height = 1400) {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            try {
                val h = Harness(scope)
                h.f.session.update(h.open.dir, h.open.project.id) { p -> p.copy(dubbing = (p.dubbing ?: DubbingTool()).copy(lock = nilar)) }
                val voice = DubVoiceModel(h.f.session, null, null, scope, models = listOf("tts-a"), edgeVoices = { edge })
                setContent {
                    CompositionLocalProvider(LocalUiFontFamily provides BurmeseTestFont.family, LocalDubSpeakers provides h.model) {
                        val open by h.f.current.state.collectAsState()
                        DubSpeakersCard(open, h.doc, idle = true, voice = voice)
                    }
                }
                waitForIdle()
                assertEquals("Project voice · Nilar · Edge", text("dub-speaker-voice-S1-current").replace("\u200B", ""))
                tap("dub-speaker-voice-S1-expand")
                onNodeWithTag("dub-speaker-voice-S1-project").assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "selected"))
            } finally { scope.cancel() }
        }
    }
}
