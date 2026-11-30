package io.github.alalkipgen.autoflow.ai.speakers

import io.github.alalkipgen.autoflow.ai.JsonSchema
import io.github.alalkipgen.autoflow.ai.retry.WirePart
import io.github.alalkipgen.autoflow.core.model.CastAge
import io.github.alalkipgen.autoflow.core.model.CastGender
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

/** One line of a speaker-pass request: its number [n] in the request and its own sound (the line, a little padded). */
class SpeakerLineIn(val n: Int, val audio: ByteArray, val mime: String = "audio/wav")

/**
 * A known speaker's voice: one of their earlier lines, sent so a later request can compare voices, not descriptions;
 * [lineId] = that line's id (a cue id), so a resumed job can cut it again (P12-2).
 */
class VoiceSample(val speakerId: String, val audio: ByteArray, val mime: String = "audio/wav", val lineId: String? = null)

/**
 * A speaker already heard (an earlier request) or set by the user: [id] S1…, [voice] a short English description of how
 * they sound (the model's own words), [name] only when [confirmed] (R7).
 */
data class KnownSpeaker(
    val id: String,
    val gender: CastGender = CastGender.UNKNOWN,
    val ageGroup: CastAge = CastAge.UNKNOWN,
    val voice: String = "",
    val name: String? = null,
    val confirmed: Boolean = false,
)

/** One speaker-pass request (P12-0 / P12-2): the lines' sounds, the speakers so far and their samples, a language hint, a repair note. */
class SpeakerRequest(
    val lines: List<SpeakerLineIn>,
    val known: List<KnownSpeaker>,
    val samples: List<VoiceSample> = emptyList(),
    val lang: String? = null,
    val note: String? = null,
)

/**
 * Speaker pass prompt v1 (next-level §8, D-162). The request is: each known speaker's voice sample between its
 * markers, each line's sound between its markers, then [text] = [INSTRUCTIONS] (versioned word for word in
 * `docs/prompts/speaker-pass.md`) + the known speakers + the line numbers + a repair note. No words of the lines are
 * sent: who speaks is told by the voice. The answer `{"lines":[{n, heard, gender, speaker}], "speakers":[{id, gender,
 * age, voice}]}` — in that order, so each line's voice is judged before its speaker is named — is checked by [SpeakerPass].
 */
object SpeakerPrompt {
    const val UNSURE = "unsure"

    val INSTRUCTIONS: String = """
        Each numbered clip above is one spoken line of a film or video, in the order they are said, between its markers (--- START OF LINE n --- and --- END OF LINE n ---). Say who speaks each line.
        Rules:
        1. For every line, in this order: write the words you hear in its clip (heard), give the gender of that voice (MALE, FEMALE or UNKNOWN), then say who speaks it (speaker).
        2. Decide who speaks by comparing the voice with the other clips and with the known speakers' voice samples (--- VOICE OF Sn ---): pitch, timbre, accent. Never decide by the order of the lines: one person often says several lines in a row, and people do not simply take turns.
        3. Use a known speaker's id for their voice. Give a new id (the next free S number) only to a voice that is none of them.
        4. Then, for every speaker you used, give the gender (MALE, FEMALE or UNKNOWN), the age group (CHILD, ADULT, ELDER or UNKNOWN) and a short English description of the voice that helps to recognise it later.
        5. When you cannot tell who says a line (too short, overlapping or noisy), answer "unsure" for it instead of guessing.
        6. Answer every line number exactly once.
    """.trimIndent()

    fun sampleStart(id: String) = "--- VOICE OF $id ---"
    fun sampleEnd(id: String) = "--- END OF VOICE OF $id ---"
    fun lineStart(n: Int) = "--- START OF LINE $n ---"
    fun lineEnd(n: Int) = "--- END OF LINE $n ---"

    /** The request's parts in order: samples, lines, then [text]. */
    fun parts(request: SpeakerRequest): List<WirePart> =
        request.samples.flatMap { listOf(WirePart.Text(sampleStart(it.speakerId)), WirePart.Media(it.mime, it.audio), WirePart.Text(sampleEnd(it.speakerId))) } +
            request.lines.flatMap { listOf(WirePart.Text(lineStart(it.n)), WirePart.Media(it.mime, it.audio), WirePart.Text(lineEnd(it.n))) } +
            WirePart.Text(text(request))

    fun text(request: SpeakerRequest): String = buildString {
        append(INSTRUCTIONS).append("\n\n")
        if (!request.lang.isNullOrBlank()) append("The language is probably ").append(request.lang).append(".\n\n")
        val sampled = request.samples.map { it.speakerId }.toSet()
        append("Known speakers:\n")
        if (request.known.isEmpty()) append("none yet\n")
        request.known.forEach { s ->
            append(s.id).append(": ").append(s.gender.name).append(", ").append(s.ageGroup.name)
            if (s.confirmed && !s.name.isNullOrBlank()) append(", named ").append(s.name)
            if (s.voice.isNotBlank()) append(", voice: ").append(s.voice)
            if (s.id in sampled) append(" (voice sample above)")
            append('\n')
        }
        append("\nLines: ").append(request.lines.joinToString(", ") { it.n.toString() }).append('.')
        if (!request.note.isNullOrBlank()) append("\n\n").append(request.note)
    }

    val SCHEMA = JsonSchema(
        Json.parseToJsonElement(
            """{"type":"object","properties":{"lines":{"type":"array","items":{"type":"object","properties":{""" +
                """"n":{"type":"integer"},"heard":{"type":"string"},"gender":{"type":"string","enum":["MALE","FEMALE","UNKNOWN"]},""" +
                """"speaker":{"type":"string"}},"required":["n","heard","gender","speaker"]}},""" +
                """"speakers":{"type":"array","items":{"type":"object","properties":{"id":{"type":"string"},""" +
                """"gender":{"type":"string","enum":["MALE","FEMALE","UNKNOWN"]},"age":{"type":"string","enum":["CHILD","ADULT","ELDER","UNKNOWN"]},""" +
                """"voice":{"type":"string"}},"required":["id","gender","age","voice"]}}},"required":["lines","speakers"]}""",
        ).jsonObject,
    )
}
