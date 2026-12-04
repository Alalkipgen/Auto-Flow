package io.github.alalkipgen.autoflow.core.library

import io.github.alalkipgen.autoflow.core.model.DubSpeaker
import io.github.alalkipgen.autoflow.core.model.DubbingTool
import io.github.alalkipgen.autoflow.core.model.VoiceTool
import io.github.alalkipgen.autoflow.core.recap.VoiceLock
import io.github.alalkipgen.autoflow.core.voice.VoiceTakes

/**
 * Character voice cards (F5 U-2, v1-final-plan §3.4 #4, D-222): one character = a [SavedVoice] in the Library — a name,
 * the voice, its style ([VoiceTakes.TONES]) and its speed ([VoiceTakes.SPEEDS]) — saved from a Dubbing speaker or the
 * Voice & Audio voice and used again in any project: a Dubbing speaker (voice + style + speed, linked by [DubSpeaker.card]),
 * the Voice & Audio voice (the same three) or the Movie Recap narrator (the voice; Recap has no style or speed).
 * Saving a card under a name that is already there replaces that card (same id), so a character keeps one card.
 */
object VoiceCards {
    /** A card named [name] with [speaker]'s voice, style and speed (each falls back to the project's); null = no voice yet. */
    fun fromSpeaker(library: Library, name: String, speaker: DubSpeaker, tool: DubbingTool?): SavedVoice? {
        val lock = speaker.voice ?: tool?.lock ?: return null
        return card(library, name, lock, speaker.tone ?: tool?.tone, speaker.speed ?: 1.0)
    }

    /** A card named [name] with the Voice & Audio voice; null = no voice yet. */
    fun fromVoice(library: Library, name: String, voice: VoiceTool): SavedVoice? {
        val lock = voice.lock ?: return null
        return card(library, name, lock, voice.tone, voice.speed ?: 1.0)
    }

    /** [speaker] speaking as [card]: its voice, style (offered with that voice) and speed; the gender stays the user's (D-162). */
    fun apply(card: SavedVoice, speaker: DubSpeaker): DubSpeaker = speaker.copy(voice = card.lock,
        tone = card.tone?.takeIf { VoiceTakes.offered(it, card.lock) }, speed = VoiceTakes.speedOrNull(card.speed), card = card.id)

    /** The Voice & Audio voice as [card]. */
    fun apply(card: SavedVoice, voice: VoiceTool): VoiceTool = voice.copy(lock = card.lock,
        tone = card.tone?.takeIf { VoiceTakes.offered(it, card.lock) }, speed = VoiceTakes.speedOrNull(card.speed))

    /** [library] with [card] added, or replacing the card with its id. */
    fun put(library: Library, card: SavedVoice): Library =
        library.copy(voices = if (library.voices.any { it.id == card.id }) library.voices.map { if (it.id == card.id) card else it } else library.voices + card)

    fun remove(library: Library, id: String): Library = library.copy(voices = library.voices.filterNot { it.id == id })

    /** The card [speaker] came from, while it still has that card's voice, style and speed (an edit after it unlinks it). */
    fun linked(library: Library, speaker: DubSpeaker): SavedVoice? = speaker.card?.let { id -> library.voices.firstOrNull { it.id == id } }
        ?.takeIf { it.lock == speaker.voice && it.tone == speaker.tone && it.speed == (speaker.speed ?: 1.0) }

    private fun card(library: Library, name: String, lock: VoiceLock, tone: String?, speed: Double): SavedVoice? {
        val clean = name.trim().ifEmpty { return null }
        val same = library.voices.firstOrNull { it.name.trim().equals(clean, ignoreCase = true) }
        val id = same?.id ?: "v" + ((library.voices.mapNotNull { it.id.removePrefix("v").toIntOrNull() }.maxOrNull() ?: 0) + 1)
        return SavedVoice(id, clean, lock, tone?.takeIf { VoiceTakes.offered(it, lock) }, speed.takeIf { it in VoiceTakes.SPEEDS } ?: 1.0)
    }
}
