package io.github.alalkipgen.autoflow.core.dubbing

import io.github.alalkipgen.autoflow.core.config.PronounWords
import io.github.alalkipgen.autoflow.core.model.CastAge
import io.github.alalkipgen.autoflow.core.model.CastGender
import io.github.alalkipgen.autoflow.core.model.Character
import io.github.alalkipgen.autoflow.core.model.DubSpeaker
import io.github.alalkipgen.autoflow.core.subtitles.CastFact
import io.github.alalkipgen.autoflow.core.subtitles.CastLine
import io.github.alalkipgen.autoflow.core.subtitles.CastPair
import io.github.alalkipgen.autoflow.core.subtitles.SpeakerConfidence
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleDoc
import io.github.alalkipgen.autoflow.core.subtitles.TranslateCast
import io.github.alalkipgen.autoflow.core.text.BurmesePronouns
import io.github.alalkipgen.autoflow.core.text.PronounLine

/**
 * What a Dubbing translation is told about who speaks (P12-4, next-level §6.8): each line's speaker and listener
 * ([DubSpeakers.listeners]), the speakers' gender, age and relations, and the register each pair already keeps in the
 * Burmese. Pure.
 */
object DubCast {
    /**
     * The cast of [doc] with [speakers] (and the story memory's [characters] for a linked speaker's relations and any
     * gender, age or name the speaker lacks); null when no line has a known speaker ("unsure" lines and ids missing from
     * [speakers] do not count).
     */
    fun of(doc: SubtitleDoc, speakers: List<DubSpeaker>, characters: List<Character>, pronouns: BurmesePronouns): TranslateCast? {
        val ids = speakers.map { it.id }.toSet()
        val known = doc.cues.filter { it.speaker in ids && DubSpeakers.confidence(it) != SpeakerConfidence.UNSURE }
        if (known.isEmpty()) return null
        val listeners = DubSpeakers.listeners(known, pronouns.config.listenerGapMs)
        val lines = known.associate { it.id to CastLine(it.speaker!!, listeners[it.id]) }
        val pairs = pronouns.registers(known.map { c -> PronounLine(c.id, (c.spokenMy ?: c.textMy).orEmpty(), c.speaker, listeners[c.id]) })
            .map { (p, r) -> CastPair(p.speaker, p.listener, r.register) }
        val named = lines.values.flatMap { listOfNotNull(it.speaker, it.listener) }.toSet()
        val facts = DubSpeakers.sorted(speakers).filter { it.id in named }.map { s ->
            val c = s.castId?.let { id -> characters.firstOrNull { it.castId == id } }
            CastFact(s.id, s.nameMy.trim().ifBlank { c?.nameMy?.trim().orEmpty() },
                s.gender.takeIf { it != CastGender.UNKNOWN } ?: c?.gender ?: CastGender.UNKNOWN,
                s.ageGroup.takeIf { it != CastAge.UNKNOWN } ?: c?.ageGroup ?: CastAge.UNKNOWN,
                c?.relationsMy?.trim()?.ifEmpty { null }, s.confirmed)
        }
        return TranslateCast(facts, lines, pairs, table(pronouns.config.male), table(pronouns.config.female))
    }

    /** The table's words only: the first of each list. */
    private fun table(w: PronounWords) = PronounWords(w.iPolite.take(1), w.iClose.take(1), w.youPolite.take(1), w.youClose.take(1))
}
