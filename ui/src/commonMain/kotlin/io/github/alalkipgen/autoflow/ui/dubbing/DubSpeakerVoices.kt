package io.github.alalkipgen.autoflow.ui.dubbing

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.alalkipgen.autoflow.ai.config.EdgeTtsConfig
import io.github.alalkipgen.autoflow.core.dubbing.DubSpeakers
import io.github.alalkipgen.autoflow.core.model.CastGender
import io.github.alalkipgen.autoflow.core.model.DubSpeaker
import io.github.alalkipgen.autoflow.core.recap.VoiceLock
import io.github.alalkipgen.autoflow.ui.components.*
import io.github.alalkipgen.autoflow.ui.i18n.*
import io.github.alalkipgen.autoflow.ui.icons.AfIcons
import io.github.alalkipgen.autoflow.ui.projects.OpenProject
import io.github.alalkipgen.autoflow.ui.recap.RecapModel
import io.github.alalkipgen.autoflow.ui.voice.EdgeVoiceChips
import io.github.alalkipgen.autoflow.ui.voice.EdgeVoices
import io.github.alalkipgen.autoflow.ui.voice.voiceLabel

/**
 * A voice per speaker (`voiceId`): null = the project voice. The default by gender takes the
 * project voice's provider (none set: Edge when offered — free, no key — else Gemini): a man Thiha / Charon, a woman
 * Nilar / Kore; an unknown gender keeps the project voice.
 */
internal object SpeakerVoices {
    const val GEMINI_MALE = "Charon"
    const val GEMINI_FEMALE = "Kore"

    fun byGender(gender: CastGender, project: VoiceLock?, edge: EdgeTtsConfig?, models: List<String>): VoiceLock? {
        val want = when (gender) { CastGender.MALE -> "male"; CastGender.FEMALE -> "female"; CastGender.UNKNOWN -> return null }
        val edgeLock = edge?.voicesFor("my")?.firstOrNull { it.gender.equals(want, ignoreCase = true) }
            ?.let { VoiceLock(EdgeVoices.PROVIDER, edge.model, it.id, "my") }
        val gemini = EdgeVoices.geminiModel(project, models)
            ?.let { VoiceLock("gemini", it, if (want == "male") GEMINI_MALE else GEMINI_FEMALE, "my") }
        val edgeFirst = project == null || project.provider == EdgeVoices.PROVIDER
        return if (edgeFirst) edgeLock ?: gemini else gemini ?: edgeLock
    }
}

/**
 * The Speakers card's "Voice per speaker": each speaker's gender — Male / Female chips, the user's choice only
 * (Find speakers never sets it) — and voice (Project voice until one is picked) with a caret that
 * opens Project voice, the Gemini voices and Edge Thiha / Nilar (when offered); "Voices by gender (n)" gives every speaker
 * without a voice whose gender is chosen the default above. Speak says each speaker's lines in their voice.
 */
@Composable
internal fun SpeakerVoicesSection(model: DubSpeakersModel, open: OpenProject, voice: DubVoiceModel?, idle: Boolean) {
    val speakers = model.speakers(open)
    if (speakers.isEmpty()) return
    val project = open.project.dubbing?.lock
    val edge = voice?.edgeVoices?.invoke()
    val models = voice?.models.orEmpty()
    Column(Modifier.fillMaxWidth().testTag("dub-speaker-voices"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // How the voices and the genders work sits behind the label's ⓘ; the rows show the state.
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            AfText(My.breakSyllables(tr(UiText.SPEAKER_VOICES)), Modifier.weight(1f, fill = false), muted = true, size = 12.sp)
            GlassInfoButton(tr(UiText.SPEAKER_VOICES), Modifier.testTag("dub-speaker-voices-info"), size = io.github.alalkipgen.autoflow.ui.voice.LabelInfoSize) {
                InfoParagraph(tr(UiText.SPEAKER_VOICES_NOTE))
                InfoParagraph(tr(UiText.SPEAKER_GENDER_HINT))
            }
        }
        // The Library's voice cards, read again when the speakers change (a card saved from a row changes it).
        val cards = remember(open.project.dubbing?.speakers) { model.cards() }
        speakers.forEach { s -> SpeakerVoiceRow(model, s, project, edge, models, idle, cards) }
        val missing = speakers.count { it.voice == null && SpeakerVoices.byGender(it.gender, project, edge, models) != null }
        if (missing > 0) GlassButton(My.breakSyllables(tr(UiText.SPEAKER_VOICES_BY_GENDER, "n" to missing)),
            { model.voicesByGender(project, edge, models) }, Modifier.testTag("dub-speaker-voices-gender"), enabled = idle,
            icon = AfIcons.Regular.UsersThree, small = true)
    }
}

/**
 * One speaker's row: name, the voice (with its own style and speed), the card it came from, the gender chips;
 * open: the voice chips, then this speaker's style and speed chips, the Library's voice cards and
 * Save as voice card.
 */
@Composable
private fun SpeakerVoiceRow(model: DubSpeakersModel, s: DubSpeaker, project: VoiceLock?, edge: EdgeTtsConfig?, models: List<String>, idle: Boolean,
    cards: List<io.github.alalkipgen.autoflow.core.library.SavedVoice>) {
    var expanded by remember(s.id) { mutableStateOf(false) }
    val tag = "dub-speaker-voice-${s.id}"
    val voiceText = s.voice?.let { voiceLabel(it, edge, LocalUiLanguage.current) }
        ?: project?.let { tr(UiText.SPEAKER_VOICE_PROJECT_IS, "voice" to voiceLabel(it, edge, LocalUiLanguage.current)) } ?: tr(UiText.SPEAKER_VOICE_PROJECT)
    val current = listOfNotNull(voiceText, io.github.alalkipgen.autoflow.ui.voice.toneLabel(s.tone),
        io.github.alalkipgen.autoflow.ui.voice.speedLabel(s.speed)).joinToString(" · ")
    val linked = s.card?.let { id -> cards.firstOrNull { it.id == id } }
        ?.takeIf { it.lock == s.voice && it.tone == s.tone && it.speed == (s.speed ?: 1.0) }
    val state = tr(if (expanded && idle) UiText.V3_EXPANDED else UiText.V3_COLLAPSED)
    Column(Modifier.fillMaxWidth().testTag(tag), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                AfText(My.breakSyllables(DubSpeakers.label(s)), bold = true, size = 14.sp)
                AfText(My.breakSyllables(current), Modifier.testTag("$tag-current"), muted = true, size = 12.sp)
                linked?.let { AfText(My.breakSyllables(tr(UiText.VOICE_CARD_LINKED, "name" to it.name)), Modifier.testTag("$tag-card"),
                    color = io.github.alalkipgen.autoflow.ui.theme.AutoFlowColors.Cyan, size = 12.sp) }
            }
            GlassIconButton(if (expanded && idle) AfIcons.Regular.CaretUp else AfIcons.Regular.CaretDown,
                tr(UiText.SPEAKER_VOICE_OF, "name" to DubSpeakers.label(s)), { expanded = !expanded },
                Modifier.testTag("$tag-expand").semantics { stateDescription = state }, enabled = idle)
        }
        // The gender is the user's; a tap on the chosen one clears it.
        WrapRow(Modifier.testTag("$tag-gender")) {
            listOf(CastGender.MALE to UiText.CAST_MALE, CastGender.FEMALE to UiText.CAST_FEMALE).forEach { (g, label) ->
                GlassFilterChip(My.breakSyllables(tr(label)), s.gender == g, { model.setGender(s.id, if (s.gender == g) CastGender.UNKNOWN else g) },
                    Modifier.testTag("$tag-gender-${g.name.lowercase()}"), enabled = idle)
            }
        }
        if (expanded && idle) {
            val gemini = EdgeVoices.geminiModel(project, models)
            WrapRow(Modifier.testTag("$tag-chips")) {
                GlassFilterChip(My.breakSyllables(tr(UiText.SPEAKER_VOICE_PROJECT)), s.voice == null, { model.setVoice(s.id, null) },
                    Modifier.testTag("$tag-project"))
                RecapModel.TTS_VOICES.forEach { (name, _) ->
                    GlassFilterChip(My.breakSyllables("$name · ${ttsVoiceKind(name)}"), !io.github.alalkipgen.autoflow.ui.voice.freeVoice(s.voice) && s.voice?.voice == name,
                        { gemini?.let { model.setVoice(s.id, VoiceLock("gemini", it, name, "my")) } }, Modifier.testTag("$tag-$name"), enabled = gemini != null)
                }
            }
            edge?.let { EdgeVoiceChips(it, s.voice, true, tag, glass = true) { l -> model.setVoice(s.id, l) } }
            io.github.alalkipgen.autoflow.ui.voice.OnDeviceVoiceChips(s.voice, true, tag) { l -> model.setVoice(s.id, l) }
            // This speaker's own style (none chosen = the project's) and speed.
            AfText(My.breakSyllables(tr(UiText.VA_TONE)), muted = true, size = 12.sp)
            WrapRow(Modifier.testTag("$tag-tones")) {
                io.github.alalkipgen.autoflow.ui.voice.TONES.filter { io.github.alalkipgen.autoflow.core.voice.VoiceTakes.offered(it.first, s.voice ?: project) }
                    .forEach { (id, label) ->
                        GlassFilterChip(My.breakSyllables(tr(label)), s.tone == id, { model.setTone(s.id, id) }, Modifier.testTag("$tag-tone-$id"))
                    }
            }
            io.github.alalkipgen.autoflow.ui.voice.SpeedChips(s.speed, true, tag) { model.setSpeed(s.id, it) }
            io.github.alalkipgen.autoflow.ui.voice.VoiceCardChips(cards, linked?.id, true, tag) { model.useCard(s.id, it.id) }
            io.github.alalkipgen.autoflow.ui.voice.VoiceCardSave(true, tag, DubSpeakers.label(s)) { model.saveCard(s.id, it) }
        }
    }
}
