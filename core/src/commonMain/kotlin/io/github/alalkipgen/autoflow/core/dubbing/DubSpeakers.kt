package io.github.alalkipgen.autoflow.core.dubbing

import io.github.alalkipgen.autoflow.core.model.CastAge
import io.github.alalkipgen.autoflow.core.model.CastGender
import io.github.alalkipgen.autoflow.core.model.DubSpeaker
import io.github.alalkipgen.autoflow.core.subtitles.SpeakerConfidence
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleCue
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleDoc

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

    /** A speaker the user adds (P12-3, splitting a voice off): the next id, confirmed, nothing else known yet. */
    fun added(speakers: List<DubSpeaker>): DubSpeaker = DubSpeaker(nextId(speakers), confirmed = true)

    /**
     * [cue]'s speaker as the user sees it now: a suggested speaker becomes confirmed; "unsure" becomes "nobody" (no
     * speaker, nothing to check); a confirmed or empty line is returned as it is.
     */
    fun confirm(cue: SubtitleCue): SubtitleCue = when (confidence(cue)) {
        SpeakerConfidence.SUGGESTED -> cue.copy(speakerConfidence = SpeakerConfidence.CONFIRMED)
        SpeakerConfidence.UNSURE -> cue.copy(speaker = null, speakerConfidence = null)
        else -> cue
    }

    /** Every suggested line of speaker [id] in [doc] confirmed (the speaker card's "Confirm n lines"). */
    fun confirmLines(doc: SubtitleDoc, id: String): SubtitleDoc =
        doc.copy(cues = doc.cues.map { if (it.speaker == id && confidence(it) == SpeakerConfidence.SUGGESTED) confirm(it) else it })

    /**
     * [from] and [into] are one person: [from]'s lines go to [into] (each as sure as it was) and [from] leaves the list;
     * [into] keeps what it has and takes [from]'s name, gender, age, voice, cast id and sample only where it has none;
     * confirmed when either was. Null when either is missing or they are the same.
     */
    fun merge(doc: SubtitleDoc, speakers: List<DubSpeaker>, from: String, into: String): Pair<SubtitleDoc, List<DubSpeaker>>? {
        if (from == into) return null
        val a = speakers.firstOrNull { it.id == from } ?: return null
        val b = speakers.firstOrNull { it.id == into } ?: return null
        val merged = b.copy(
            nameMy = b.nameMy.ifBlank { a.nameMy },
            gender = if (b.gender == CastGender.UNKNOWN) a.gender else b.gender,
            ageGroup = if (b.ageGroup == CastAge.UNKNOWN) a.ageGroup else b.ageGroup,
            voice = b.voice ?: a.voice,
            castId = b.castId ?: a.castId,
            confirmed = b.confirmed || a.confirmed,
            voiceEn = b.voiceEn.ifBlank { a.voiceEn },
            sampleCue = b.sampleCue ?: a.sampleCue,
        )
        val cues = doc.cues.map { if (it.speaker == from) it.copy(speaker = into) else it }
        return doc.copy(cues = cues) to sorted(speakers.filter { it.id != from }.map { if (it.id == into) merged else it })
    }

    /**
     * Who each line is said to (P12-4, §6.8): cue id → the listener's speaker id = the speaker of the nearest line
     * before or after it said by someone else, at most [gapMs] away (the gap between the two lines; a tie goes to the
     * line before — a line usually answers the one before it). Lines without a speaker, "unsure" ones, and lines with
     * nobody else near have none.
     */
    fun listeners(cues: List<SubtitleCue>, gapMs: Long): Map<String, String> {
        val said = cues.filter { it.speaker != null && confidence(it) != SpeakerConfidence.UNSURE }.sortedBy { it.startMs }
        val out = mutableMapOf<String, String>()
        said.forEachIndexed { i, c ->
            val before = (i - 1 downTo 0).firstOrNull { said[it].speaker != c.speaker }?.let { said[it] }
            val after = (i + 1 until said.size).firstOrNull { said[it].speaker != c.speaker }?.let { said[it] }
            val gapBefore = before?.let { (c.startMs - it.endMs).coerceAtLeast(0) }
            val gapAfter = after?.let { (it.startMs - c.endMs).coerceAtLeast(0) }
            val near = when {
                gapBefore != null && (gapAfter == null || gapBefore <= gapAfter) -> before.takeIf { gapBefore <= gapMs }
                gapAfter != null -> after.takeIf { gapAfter <= gapMs }
                else -> null
            }
            near?.speaker?.let { out[c.id] = it }
        }
        return out
    }

    /** What the user sees for speaker [s]: their name, else their id. */
    fun label(s: DubSpeaker): String = s.nameMy.trim().ifBlank { s.id }
}
