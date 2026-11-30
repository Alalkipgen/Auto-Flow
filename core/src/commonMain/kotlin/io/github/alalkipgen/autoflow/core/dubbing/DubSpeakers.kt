package io.github.alalkipgen.autoflow.core.dubbing

import io.github.alalkipgen.autoflow.core.model.DubSpeaker
import io.github.alalkipgen.autoflow.core.subtitles.SpeakerConfidence
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleCue

/**
 * Rules for a dub's speakers (P12-1, next-level §6.8, D-163): ids, how sure a line's speaker is, and how many lines each
 * speaker has. Pure; the speaker pass (P12-2) and the speaker card (P12-3) build on it.
 */
object DubSpeakers {
    private val ID = Regex("S([1-9][0-9]{0,2})")

    /** True for `S1` … `S999`. */
    fun isId(id: String): Boolean = ID.matches(id)

    /** The next free id after every `S<n>` in [speakers] (`S1` for none); other ids are skipped. */
    fun nextId(speakers: List<DubSpeaker>): String =
        "S" + ((speakers.mapNotNull { ID.matchEntire(it.id)?.groupValues?.get(1)?.toIntOrNull() }.maxOrNull() ?: 0) + 1)

    /** [speakers] in id order (S2 before S10); other ids last, by name. */
    fun sorted(speakers: List<DubSpeaker>): List<DubSpeaker> =
        speakers.sortedWith(compareBy({ ID.matchEntire(it.id)?.groupValues?.get(1)?.toIntOrNull() ?: Int.MAX_VALUE }, { it.id }))

    /**
     * How sure [cue]'s speaker is: its [SubtitleCue.speakerConfidence], else CONFIRMED for a speaker set by hand, else
     * null (nobody said who speaks).
     */
    fun confidence(cue: SubtitleCue): SpeakerConfidence? =
        cue.speakerConfidence ?: if (cue.speaker != null) SpeakerConfidence.CONFIRMED else null

    /** [cue] said by [speakerId] — the user's choice (confirmed); null = nobody. */
    fun assign(cue: SubtitleCue, speakerId: String?): SubtitleCue =
        cue.copy(speaker = speakerId, speakerConfidence = if (speakerId == null) null else SpeakerConfidence.CONFIRMED)

    /** Lines per speaker id among [cues]; lines without a speaker are under null. */
    fun lineCounts(cues: List<SubtitleCue>): Map<String?, Int> = cues.groupingBy { it.speaker }.eachCount()

    /** The cues whose speaker still needs the user: suggested, unsure, or an id missing from [speakers]. */
    fun toCheck(cues: List<SubtitleCue>, speakers: List<DubSpeaker>): List<SubtitleCue> {
        val ids = speakers.map { it.id }.toSet()
        return cues.filter { c ->
            val conf = confidence(c)
            conf == SpeakerConfidence.SUGGESTED || conf == SpeakerConfidence.UNSURE || (c.speaker != null && c.speaker !in ids)
        }
    }
}
