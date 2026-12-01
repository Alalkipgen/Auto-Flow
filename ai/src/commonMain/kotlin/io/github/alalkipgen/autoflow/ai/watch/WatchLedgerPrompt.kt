package io.github.alalkipgen.autoflow.ai.watch

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.JsonSchema
import io.github.alalkipgen.autoflow.ai.retry.WirePart
import io.github.alalkipgen.autoflow.core.watch.Beat
import io.github.alalkipgen.autoflow.core.watch.BeatWindow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonObject

/** An AI service that can look at a part of an uploaded video (P13-0, D-173): Gemini; a Fake offline. */
interface WatchProvider {
    /** Asks [prompt] about [video] (one window of an uploaded file); Ok = the raw JSON answer, checked by the caller. */
    suspend fun watch(video: WirePart.FileRef, prompt: String, schema: JsonSchema, system: String? = null): AiResult<JsonElement>

    /** P13-0b T2: asks [prompt] alone, without the video (a repair that needs no picture or sound); same models and checks. */
    suspend fun ask(prompt: String, schema: JsonSchema, system: String? = null): AiResult<JsonElement> =
        AiResult.Failed("unsupported", "This AI service cannot answer a beat repair without the video")
}

/** A person the ledger may name by id: [description] is how to recognise them (a name only when the user confirmed it, R7). */
data class CastHint(val id: String, val description: String)

/**
 * Beat ledger prompt v1 (next-level §6.9, D-173). The request is the window of the uploaded proxy (`fileData` +
 * `videoMetadata`), then [text] = [INSTRUCTIONS] (word for word in `docs/prompts/watch-ledger.md`) + the window's times +
 * the cast + the last beats already listed + a repair note. The answer `{"beats":[{n, start, end, type, visualMy,
 * dialogue, castIds, importance}]}` (times in seconds of the whole film) is checked by [BeatLedgerPass].
 */
object WatchLedgerPrompt {
    val INSTRUCTIONS: String = """
        The video above is one part of a film, with its sound. List the story beats in this part: the moments someone retelling the film would mention.
        Rules:
        1. A beat is 1 to 20 seconds long and lies inside this part. start and end are seconds from the start of the whole film, not from the start of this part (the part's times are given below).
        2. type: DIALOGUE when what is said carries the moment, VISUAL when the picture carries it and nobody speaks, MIXED when both matter.
        3. visualMy: one short sentence in Burmese (Myanmar script) saying what is seen: who does what, where. For a person on the cast list use the description given; otherwise describe them (a woman in a red coat). Never invent names.
        4. dialogue: the words spoken in the beat, word for word, in the language spoken; empty when nobody speaks.
        5. castIds: the ids from the cast list of the people in the beat; empty when none are listed.
        6. importance: 1 (background) to 5 (a turning point of the story).
        7. Number the beats n = 1, 2, 3… in time order. Skip black screens, titles and credits. Do not list again a beat from the earlier beats below.
    """.trimIndent()

    /** At most this many earlier beats are sent (those near the window's start: the overlap). */
    const val EARLIER = 3

    fun text(window: BeatWindow, cast: List<CastHint>, earlier: List<Beat>, note: String? = null): String = buildString {
        append(INSTRUCTIONS).append("\n\n")
        append("This part: ").append(sec(window.startMs)).append(" s to ").append(sec(window.endMs)).append(" s of the film (")
            .append(clock(window.startMs)).append("–").append(clock(window.endMs)).append(").\n\n")
        append("Cast:\n")
        if (cast.isEmpty()) append("none known\n")
        cast.forEach { append(it.id).append(": ").append(it.description).append('\n') }
        val last = earlier.filter { it.startMs < window.startMs + 10_000 }.sortedBy { it.startMs }.takeLast(EARLIER)
        if (last.isNotEmpty()) {
            append("\nEarlier beats (already listed):\n")
            last.forEach { b ->
                append(sec(b.startMs)).append("–").append(sec(b.endMs)).append(" s ").append(b.type.name).append(": ").append(b.visualMy)
                if (b.dialogue.isNotBlank()) append(" — \"").append(b.dialogue.take(120)).append('"')
                append('\n')
            }
        }
        if (!note.isNullOrBlank()) append('\n').append(note)
    }

    /** The repair note (§6.7): which beats to answer again, and why. */
    fun repairNote(problems: Map<Int, String>): String =
        "Your previous answer had problems: " + problems.entries.sortedBy { it.key }.joinToString("; ") { (n, p) -> "beat $n: $p" } +
            ". Answer again only beats " + problems.keys.sorted().joinToString(", ") + " (keep their n), with the problems fixed, in the same JSON shape."

    fun shapeNote(reason: String): String = "Your previous answer was not the asked JSON ($reason). Answer again with all beats of this part."

    val SCHEMA = JsonSchema(
        Json.parseToJsonElement(
            """{"type":"object","properties":{"beats":{"type":"array","items":{"type":"object","properties":{""" +
                """"n":{"type":"integer"},"start":{"type":"number"},"end":{"type":"number"},"type":{"type":"string","enum":["DIALOGUE","VISUAL","MIXED"]},""" +
                """"visualMy":{"type":"string"},"dialogue":{"type":"string"},"castIds":{"type":"array","items":{"type":"string"}},""" +
                """"importance":{"type":"integer"}},"required":["n","start","end","type","visualMy","dialogue","castIds","importance"]}}},"required":["beats"]}""",
        ).jsonObject,
    )

    internal fun sec(ms: Long): String = if (ms % 1000 == 0L) (ms / 1000).toString() else (ms / 1000.0).toString()

    internal fun clock(ms: Long): String {
        val s = ms / 1000
        return if (s >= 3600) "${s / 3600}:${(s / 60 % 60).toString().padStart(2, '0')}:${(s % 60).toString().padStart(2, '0')}"
        else "${s / 60}:${(s % 60).toString().padStart(2, '0')}"
    }
}
