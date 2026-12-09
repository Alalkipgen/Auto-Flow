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
import io.github.alalkipgen.autoflow.core.library.Library
import io.github.alalkipgen.autoflow.core.library.LibraryStore
import io.github.alalkipgen.autoflow.core.library.SavedVoice
import io.github.alalkipgen.autoflow.core.model.CastGender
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

/**
 * Character voice cards on Dubbing → Speakers — a speaker's own style and speed, Save as voice card (the
 * Library gets the name, voice, style and speed; the row says "Card: name"), another speaker uses that card in one tap
 * (its gender stays the user's), and an edit unlinks it. Every text fits at 360 dp × 2.0 and 1024 dp × 1.0, EN / MY.
 */
@OptIn(ExperimentalTestApi::class)
class DubVoiceCardsTest {
    private val edge = EdgeTtsConfig(model = "edge-tts", voices = listOf(
        EdgeVoice("my-MM-ThihaNeural", "Thiha", "male", "my"), EdgeVoice("my-MM-NilarNeural", "Nilar", "female", "my")))
    private val nilar = VoiceLock(EdgeVoices.PROVIDER, "edge-tts", "my-MM-NilarNeural", "my")

    private fun ComposeUiTest.text(tag: String) = onNodeWithTag(tag).fetchSemanticsNode().config[SemanticsProperties.Text].joinToString { it.text }
    private fun ComposeUiTest.tap(tag: String) { onNodeWithTag(tag).performScrollTo(); onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick); waitForIdle() }
    private fun ComposeUiTest.selected(tag: String) = onNodeWithTag(tag).assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "selected"))

    /** A Library file that cannot be read: Save as voice card says how to fix the Library, not the file error. */
    @Test fun aDamagedLibrarySaysHowToFixItWhenACardIsSaved() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val f = SubtitlesFixture(DubSpeakerEditsTest.lines, 60_000, "Dub", scope, dub = true).also { DubSpeakerEditsTest.seed(it) }
            val open = f.session.open!!
            f.session.update(open.dir, open.project.id) { p ->
                p.copy(dubbing = p.dubbing!!.copy(speakers = p.dubbing!!.speakers.map { if (it.id == "S2") it.copy(voice = nilar) else it }))
            }
            LibraryStore(f.fs, "/lib").save(Library())
            f.fs.writeDurably("/lib/library.json", "not json".encodeToByteArray())
            val model = DubSpeakersModel(f.session, null, null, scope, fs = f.fs, library = LibraryStore(f.fs, "/lib"))
            kotlin.test.assertFalse(model.saveCard("S2", "Nilar"))
            assertEquals(io.github.alalkipgen.autoflow.ui.i18n.UiNotice(UiText.LIBRARY_DAMAGED_NOT_SAVED), model.state.value.notice)
            assertEquals("not json", f.fs.read("/lib/library.json").decodeToString(), "the damaged file is left as it is")
        } finally { scope.cancel() }
    }

    @Test fun aSpeakerIsSavedAsAVoiceCardAndAnotherOneUsesIt() {
        for ((width, font) in listOf(360 to 2f, 1024 to 1f)) for (language in UiLanguage.entries)
            runDesktopComposeUiTest(width = width, height = 2400) {
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
                try {
                    val f = SubtitlesFixture(DubSpeakerEditsTest.lines, 60_000, "Dub", scope, dub = true).also { DubSpeakerEditsTest.seed(it) }
                    val library = LibraryStore(f.fs, "/lib").apply { save(Library(voices = listOf(SavedVoice("v1", "Narrator", VoiceLock("gemini", "tts-a", "Charon", "my"))))) }
                    val model = DubSpeakersModel(f.session, null, null, scope, fs = f.fs, library = library)
                    val voice = DubVoiceModel(f.session, null, null, scope, models = listOf("tts-a"), edgeVoices = { edge })
                    fun sp(id: String) = f.session.open!!.project.dubbing!!.speakers.single { it.id == id }
                    setContent {
                        CompositionLocalProvider(LocalCompact provides (width < 600), LocalDensity provides Density(1f, font),
                            LocalUiLanguage provides language, LocalUiFontFamily provides BurmeseTestFont.family, LocalDubSpeakers provides model) {
                            val open by f.current.state.collectAsState()
                            val o = open!!
                            val doc = SubtitleVersions(f.session, f.fs, kotlin.time.Clock.System).read(o.dir, o.project.subtitles!!.current!!)!!
                            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(12.dp)) {
                                DubSpeakersCard(o, doc, idle = true, voice = voice)
                            }
                        }
                    }
                    waitForIdle()
                    val where = "${language.code} $width/$font"
                    val mine = listOf(UiText.VA_TONE, UiText.VOICE_SPEED, UiText.VOICE_SPEED_SLOW, UiText.VOICE_SPEED_NORMAL, UiText.VOICE_SPEED_FAST,
                        UiText.VOICE_SPEED_HINT, UiText.VOICE_CARDS, UiText.VOICE_CARD_SAVE, UiText.VOICE_CARD_NAME).map { it.text(language) }
                    fun fits() {
                        assertEquals(emptyList(), textFitProblems(width, font, minNodes = 3), where)
                        assertEquals(emptyList(), textFitProblems(width, font, strict = true, minNodes = 3)
                            .filter { p -> mine.any { it.take(10) in p.replace("\u200B", "") } }, where)
                    }
                    tap("dub-speaker-voice-S2-expand")
                    tap("dub-speaker-voice-S2-edge-Nilar")
                    tap("dub-speaker-voice-S2-tone-calm")
                    tap("dub-speaker-voice-S2-speed-0.9")
                    // How the speed is made is behind Speed's ⓘ.
                    onNodeWithTag("dub-speaker-voice-S2-speed-hint").assertDoesNotExist()
                    tap("dub-speaker-voice-S2-speed-info")
                    onNode(hasText(My.breakSyllables(UiText.VOICE_SPEED_HINT.text(language))) and hasAnyAncestor(hasTestTag("info-dialog"))).assertExists()
                    fits()
                    tap("info-close")
                    selected("dub-speaker-voice-S2-speed-0.9")
                    assertEquals("calm" to 0.9, sp("S2").tone to sp("S2").speed, where)
                    // A Gemini voice offers no Elder; Nilar (Edge) does.
                    onNodeWithTag("dub-speaker-voice-S2-tone-elder").assertExists()
                    tap("dub-speaker-voice-S2-save-card")
                    val field = onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag("dub-speaker-voice-S2-card-name")))
                    field.assert(hasText("S2"))
                    fits()
                    field.performTextReplacement("Grandma")
                    waitForIdle()
                    tap("dub-speaker-voice-S2-card-save")
                    val saved = library.load().voices.single { it.name == "Grandma" }
                    assertEquals(SavedVoice("v2", "Grandma", nilar, "calm", 0.9), saved, where)
                    assertEquals("v2", sp("S2").card, where)
                    assertEquals(My.breakSyllables(UiText.VOICE_CARD_LINKED.text(language, "name" to "Grandma")), text("dub-speaker-voice-S2-card"), where)

                    // Speaker S1 uses the card: its voice, style and speed; the gender stays Male.
                    tap("dub-speaker-voice-S1-expand")
                    onNodeWithTag("dub-speaker-voice-S1-card-v1").assertExists()
                    tap("dub-speaker-voice-S1-card-v2")
                    assertEquals(listOf(nilar, "calm", 0.9, "v2"), sp("S1").let { listOf(it.voice, it.tone, it.speed, it.card) }, where)
                    assertEquals(CastGender.MALE, sp("S1").gender, where)
                    selected("dub-speaker-voice-S1-card-v2")
                    onNodeWithTag("dub-speaker-voice-S1-card").assertExists()
                    fits()
                    // An edit unlinks the card (the row stops saying it); a tap on the chosen speed is Normal again.
                    tap("dub-speaker-voice-S1-speed-1.0")
                    assertNull(sp("S1").speed, where)
                    onNodeWithTag("dub-speaker-voice-S1-card").assertDoesNotExist()
                    tap("dub-speaker-voice-S1-tone-calm")
                    assertNull(sp("S1").tone, "a tap on the chosen style: the project's again")
                } finally { scope.cancel() }
            }
    }
}
