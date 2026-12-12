package io.github.alalkipgen.autoflow.ui.voice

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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.alalkipgen.autoflow.ai.config.EdgeTtsConfig
import io.github.alalkipgen.autoflow.core.library.SavedVoice
import io.github.alalkipgen.autoflow.core.voice.VoiceTakes
import io.github.alalkipgen.autoflow.ui.components.*
import io.github.alalkipgen.autoflow.ui.i18n.*
import io.github.alalkipgen.autoflow.ui.icons.AfIcons

/** The speed chips' labels, in [VoiceTakes.SPEEDS] order. */
internal val SPEEDS = listOf(0.9 to UiText.VOICE_SPEED_SLOW, 1.0 to UiText.VOICE_SPEED_NORMAL, 1.1 to UiText.VOICE_SPEED_FAST)

/** The style's chip label, or null for none / an unknown id. */
@Composable
internal fun toneLabel(tone: String?): String? = TONES.firstOrNull { it.first == tone }?.second?.let { tr(it) }

/** The speed's chip label; normal (or none) = null. */
@Composable
internal fun speedLabel(speed: Double?): String? = VoiceTakes.speedOrNull(speed)?.let { s -> SPEEDS.firstOrNull { it.first == s }?.second?.let { tr(it) } }

/** A voice card as people say it: "Nilar · Edge · Calm · Slower" (the style and speed only when set). */
@Composable
internal fun cardSummary(card: SavedVoice, edge: EdgeTtsConfig?): String {
    val voice = if (freeVoice(card.lock) || card.lock.provider == "gemini") voiceLabel(card.lock, edge, LocalUiLanguage.current)
        else "${card.lock.voice} · ${card.lock.provider}"
    return listOfNotNull(voice, toneLabel(card.tone), speedLabel(card.speed)).joinToString(" · ")
}

/**
 * The Speed chips — Slower / Normal / Faster (0.9 / 1 / 1.1, ffmpeg `atempo` after TTS, the pitch kept) under a
 * 12 sp label with its ⓘ (how the speed is made, `<tag>-speed-info`); [speed] null = Normal. Tags `<tag>-speed-<0.9|1.0|1.1>`.
 */
@Composable
internal fun SpeedChips(speed: Double?, enabled: Boolean, tag: String, onSpeed: (Double) -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            AfText(My.breakSyllables(tr(UiText.VOICE_SPEED)), Modifier.weight(1f, fill = false), muted = true, size = 12.sp)
            GlassInfoButton(tr(UiText.VOICE_SPEED), Modifier.testTag("$tag-speed-info"), size = LabelInfoSize) { InfoParagraph(tr(UiText.VOICE_SPEED_HINT)) }
        }
        WrapRow(Modifier.testTag("$tag-speed")) {
            SPEEDS.forEach { (v, label) ->
                GlassFilterChip(My.breakSyllables(tr(label)), (speed ?: 1.0) == v, { onSpeed(v) }, Modifier.testTag("$tag-speed-$v"), enabled = enabled)
            }
        }
    }
}

/**
 * The Library's voice cards as chips under "Voice cards" ([selected] = the card in use); a tap uses that card.
 * Nothing shows without cards.
 */
@Composable
internal fun VoiceCardChips(cards: List<SavedVoice>, selected: String?, enabled: Boolean, tag: String, onCard: (SavedVoice) -> Unit) {
    if (cards.isEmpty()) return
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        AfText(My.breakSyllables(tr(UiText.VOICE_CARDS)), muted = true, size = 12.sp)
        WrapRow(Modifier.testTag("$tag-cards")) {
            cards.forEach { c -> GlassFilterChip(My.breakSyllables(c.name), c.id == selected, { onCard(c) }, Modifier.testTag("$tag-card-${c.id}"), enabled = enabled) }
        }
    }
}

/**
 * "Save as voice card" — a small glass button that opens the character name field ([defaultName] first) with
 * Save / Cancel; Save keeps the voice, its style and its speed in the Library under that name (the same name replaces
 * that card). Tags `<tag>-save-card`, `<tag>-card-name`, `<tag>-card-save`.
 */
@Composable
internal fun VoiceCardSave(enabled: Boolean, tag: String, defaultName: String, onSave: (String) -> Unit) {
    var name by remember(tag) { mutableStateOf<String?>(null) }
    val draft = name
    if (draft == null) {
        GlassButton(My.breakSyllables(tr(UiText.VOICE_CARD_SAVE)), { name = defaultName }, Modifier.testTag("$tag-save-card"), enabled = enabled,
            icon = AfIcons.Regular.FloppyDisk, small = true)
        return
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        AfText(My.breakSyllables(tr(UiText.VOICE_CARD_NAME)), muted = true, size = 12.sp)
        AfTextField(draft, { name = it }, tr(UiText.VOICE_CARD_NAME), Modifier.fillMaxWidth().testTag("$tag-card-name"), mono = false, glass = true,
            enabled = enabled)
        WrapRow {
            GlassButton(tr(UiText.SAVE), { onSave(draft.trim()); name = null }, Modifier.testTag("$tag-card-save"), kind = ButtonKind.Primary,
                enabled = enabled && draft.isNotBlank(), icon = AfIcons.Regular.FloppyDisk, small = true)
            GlassButton(tr(UiText.CANCEL), { name = null }, Modifier.testTag("$tag-card-cancel"), small = true)
        }
    }
}

/** The ⓘ beside a 12 sp label (Speed, Voice per speaker): smaller than [InfoButtonSize], so the label row stays low. */
internal val LabelInfoSize = 28.dp
