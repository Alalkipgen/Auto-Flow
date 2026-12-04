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
 * A voice per speaker (P12-3b, next-level §6.8 voiceId): null = the project voice. The default by gender takes the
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
 * The Speakers card's "Voice per speaker" (P12-3b): each speaker's gender — Male / Female chips, the user's choice only
 * (F5 U-6g, R-1: Find speakers never sets it, D-162) — and voice (Project voice until one is picked) with a caret that
 * opens Project voice, the Gemini voices and Edge Thiha / Nilar (when offered); "Voices by gender (n)" gives every speaker
 * without a voice whose gender is chosen the default above. Speak says each speaker's lines in their voice (P12-6).
 */
@Composable
internal fun SpeakerVoicesSection(model: DubSpeakersModel, open: OpenProject, voice: DubVoiceModel?, idle: Boolean) {
    val speakers = model.speakers(open)
    if (speakers.isEmpty()) return
    val project = open.project.dubbing?.lock
    val edge = voice?.edgeVoices?.invoke()
    val models = voice?.models.orEmpty()
    Column(Modifier.fillMaxWidth().testTag("dub-speaker-voices"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        AfText(My.breakSyllables(tr(UiText.SPEAKER_VOICES)), muted = true, size = 12.sp)
        if (speakers.any { it.gender == CastGender.UNKNOWN }) AfText(My.breakSyllables(tr(UiText.SPEAKER_GENDER_HINT)),
            Modifier.testTag("dub-speaker-gender-hint"), muted = true, size = 12.sp)
        speakers.forEach { s -> SpeakerVoiceRow(model, s, project, edge, models, idle) }
        val missing = speakers.count { it.voice == null && SpeakerVoices.byGender(it.gender, project, edge, models) != null }
        if (missing > 0) GlassButton(My.breakSyllables(tr(UiText.SPEAKER_VOICES_BY_GENDER, "n" to missing)),
            { model.voicesByGender(project, edge, models) }, Modifier.testTag("dub-speaker-voices-gender"), enabled = idle,
            icon = AfIcons.Regular.UsersThree, small = true)
        AfText(My.breakSyllables(tr(UiText.SPEAKER_VOICES_NOTE)), Modifier.testTag("dub-speaker-voices-note"), muted = true, size = 12.sp)
    }
}

@Composable
private fun SpeakerVoiceRow(model: DubSpeakersModel, s: DubSpeaker, project: VoiceLock?, edge: EdgeTtsConfig?, models: List<String>, idle: Boolean) {
    var expanded by remember(s.id) { mutableStateOf(false) }
    val tag = "dub-speaker-voice-${s.id}"
    val current = s.voice?.let { voiceLabel(it, edge) }
        ?: project?.let { tr(UiText.SPEAKER_VOICE_PROJECT_IS, "voice" to voiceLabel(it, edge)) } ?: tr(UiText.SPEAKER_VOICE_PROJECT)
    val state = tr(if (expanded && idle) UiText.V3_EXPANDED else UiText.V3_COLLAPSED)
    Column(Modifier.fillMaxWidth().testTag(tag), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                AfText(My.breakSyllables(DubSpeakers.label(s)), bold = true, size = 14.sp)
                AfText(My.breakSyllables(current), Modifier.testTag("$tag-current"), muted = true, size = 12.sp)
            }
            GlassIconButton(if (expanded && idle) AfIcons.Regular.CaretUp else AfIcons.Regular.CaretDown,
                tr(UiText.SPEAKER_VOICE_OF, "name" to DubSpeakers.label(s)), { expanded = !expanded },
                Modifier.testTag("$tag-expand").semantics { stateDescription = state }, enabled = idle)
        }
        // F5 U-6g: the gender is the user's; a tap on the chosen one clears it.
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
                    GlassFilterChip(My.breakSyllables("$name · ${ttsVoiceKind(name)}"), s.voice?.provider != EdgeVoices.PROVIDER && s.voice?.voice == name,
                        { gemini?.let { model.setVoice(s.id, VoiceLock("gemini", it, name, "my")) } }, Modifier.testTag("$tag-$name"), enabled = gemini != null)
                }
            }
            edge?.let { EdgeVoiceChips(it, s.voice, true, tag, glass = true) { l -> model.setVoice(s.id, l) } }
        }
    }
}
