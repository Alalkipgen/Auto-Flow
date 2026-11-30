package io.github.alalkipgen.autoflow.ai.speakers

import io.github.alalkipgen.autoflow.ai.JsonSchema
import io.github.alalkipgen.autoflow.core.model.CastAge
import io.github.alalkipgen.autoflow.core.model.CastGender
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

/** One line of a speaker-pass request: its number [n] in the request, its time in the request audio, its original words. */
data class SpeakerLineIn(val n: Int, val startMs: Long, val endMs: Long, val text: String)

/**
 * A speaker already heard (an earlier chunk) or set by the user: [id] S1…, [voice] a short English description of how
 * they sound (the model's own words, so a later chunk can recognise them), [name] only when [confirmed] (R7).
 */
data class KnownSpeaker(
    val id: String,
    val gender: CastGender = CastGender.UNKNOWN,
    val ageGroup: CastAge = CastAge.UNKNOWN,
    val voice: String = "",
    val name: String? = null,
    val confirmed: Boolean = false,
)

/** One speaker-pass request (P12-0 / P12-2): the chunk's lines, the speakers known so far, a language hint, a repair note. */
data class SpeakerRequest(val lines: List<SpeakerLineIn>, val known: List<KnownSpeaker>, val lang: String? = null, val note: String? = null)

/**
 * Speaker pass prompt v1 (next-level §8, D-162). [INSTRUCTIONS] is versioned word for word in
 * `docs/prompts/speaker-pass.md`; [text] adds the known speakers, the lines and a repair note. The answer is
 * `{"speakers":[{id, gender, age, voice}], "lines":[{n, speaker}]}`, checked by [SpeakerPass].
 */
object SpeakerPrompt {
    const val UNSURE = "unsure"

    val INSTRUCTIONS: String = """
        The audio is a part of a film or video. Below are its spoken lines, numbered, each with the seconds from the start of this audio when it is said and its words. Say who speaks each line.
        Rules:
        1. Tell the speakers apart by their voices. The words and the order of the lines are only hints; one person often says several lines in a row.
        2. Use the ids under "Known speakers" for people who were heard before; their descriptions say how they sound. Give a new id (the next free S number) only to a voice that is none of them.
        3. For every speaker you use, give the gender (MALE, FEMALE or UNKNOWN), the age group (CHILD, ADULT, ELDER or UNKNOWN) and a short English description of the voice (pitch, tone, accent) that helps to recognise it later.
        4. When you cannot tell who says a line (too short, overlapping or noisy), answer "unsure" for it instead of guessing.
        5. Answer every line number exactly once.
    """.trimIndent()

    fun text(request: SpeakerRequest): String = buildString {
        append(INSTRUCTIONS).append("\n\n")
        if (!request.lang.isNullOrBlank()) append("The language is probably ").append(request.lang).append(".\n\n")
        append("Known speakers:\n")
        if (request.known.isEmpty()) append("none yet\n")
        request.known.forEach { s ->
            append(s.id).append(": ").append(s.gender.name).append(", ").append(s.ageGroup.name)
            if (s.confirmed && !s.name.isNullOrBlank()) append(", named ").append(s.name)
            if (s.voice.isNotBlank()) append(", voice: ").append(s.voice)
            append('\n')
        }
        append("\nLines:\n")
        request.lines.forEach { l -> append(l.n).append(". ").append(secs(l.startMs)).append('–').append(secs(l.endMs)).append(" s: ").append(l.text).append('\n') }
        if (!request.note.isNullOrBlank()) append('\n').append(request.note)
    }.trimEnd()

    /** One decimal, rounded: 42_480 → "42.5". */
    private fun secs(ms: Long): String { val d = (ms + 50) / 100; return "${d / 10}.${d % 10}" }

    val SCHEMA = JsonSchema(
        Json.parseToJsonElement(
            """{"type":"object","properties":{"speakers":{"type":"array","items":{"type":"object","properties":{""" +
                """"id":{"type":"string"},"gender":{"type":"string","enum":["MALE","FEMALE","UNKNOWN"]},""" +
                """"age":{"type":"string","enum":["CHILD","ADULT","ELDER","UNKNOWN"]},"voice":{"type":"string"}},""" +
                """"required":["id","gender","age","voice"]}},"lines":{"type":"array","items":{"type":"object","properties":{""" +
                """"n":{"type":"integer"},"speaker":{"type":"string"}},"required":["n","speaker"]}}},"required":["speakers","lines"]}""",
        ).jsonObject,
    )
}
