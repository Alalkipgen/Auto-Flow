package io.github.alalkipgen.autoflow.ai.watch

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.JsonSchema
import io.github.alalkipgen.autoflow.ai.TextProvider
import io.github.alalkipgen.autoflow.ai.Usage
import io.github.alalkipgen.autoflow.core.watch.Beat
import io.github.alalkipgen.autoflow.core.watch.StoryAnchor
import io.github.alalkipgen.autoflow.core.watch.StoryOutline
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

/**
 * Watch Mode's story outline (next-level §9 P13-4, D-176): one text request over the approved ledger's beats → title,
 * the story in Burmese, the anchors (beats that must be told, with a note) and the skip list. Ids are checked against
 * the ledger: an answer with unknown ids, no story or the wrong shape is asked again once with the problem (§6.7); ids
 * still unknown after that are left out (never guessed); no story twice = `Failed("invalid_output")`. A beat both
 * anchored and skipped stays an anchor.
 */
class StoryOutlinePass(private val text: TextProvider) {
    /** [dropped] = ids the answer named that are not in the ledger (left out); [requests] = 1 or 2. */
    class Outcome(val outline: StoryOutline, val dropped: List<String>, val requests: Int)

    suspend fun run(beats: List<Beat>, title: String, summary: String, targetMs: Long): AiResult<Outcome> {
        val known = beats.map { it.id }.toSet()
        var note: String? = null
        var usage: Usage? = null
        for (request in 1..2) {
            val r = text.json(StoryOutlinePrompt.text(beats, title, summary, targetMs, note), StoryOutlinePrompt.SCHEMA, StoryOutlinePrompt.SYSTEM)
            if (r !is AiResult.Ok) return r.notOk()
            usage = usage.plus(r.usage)
            val raw = decode(r.value)
            val unknown = raw?.let { o -> (o.anchors.map { it.beat } + o.skip).filter { it !in known }.distinct() }.orEmpty()
            val problem = when {
                raw == null -> "it was not the asked JSON"
                raw.summaryMy.isBlank() -> "summaryMy was empty"
                unknown.isNotEmpty() && request == 1 -> "these ids are not in the list: ${unknown.joinToString(", ")}"
                else -> null
            }
            if (problem == null && raw != null) return AiResult.Ok(Outcome(clean(raw, known), unknown, request), usage)
            note = StoryOutlinePrompt.repairNote(problem ?: "invalid answer")
            if (request == 2) return AiResult.Failed(INVALID_OUTPUT, "The model returned an unusable story outline twice: $problem")
        }
        return AiResult.Failed(INVALID_OUTPUT, "unreachable")
    }

    /** Known ids only, each once; an anchored beat is never skipped. */
    private fun clean(o: StoryOutline, known: Set<String>): StoryOutline {
        val anchors = o.anchors.filter { it.beat in known }.distinctBy { it.beat }
        val anchored = anchors.map { it.beat }.toSet()
        return StoryOutline(o.title.trim(), o.summaryMy.trim(), anchors, o.skip.filter { it in known && it !in anchored }.distinct())
    }

    private fun decode(value: JsonElement): StoryOutline? {
        val o = value as? JsonObject ?: return null
        val anchors = (o["anchors"] as? JsonArray ?: return null).mapNotNull { a ->
            val ao = a as? JsonObject ?: return@mapNotNull null
            StoryAnchor(ao.str("beat")?.uppercase() ?: return@mapNotNull null, ao.str("note").orEmpty().take(MAX_NOTE))
        }
        val skip = (o["skip"] as? JsonArray ?: return null).mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.uppercase() }
        return StoryOutline(o.str("title").orEmpty().take(MAX_TITLE), o.str("summaryMy").orEmpty().take(MAX_SUMMARY), anchors, skip)
    }

    private fun JsonObject.str(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull?.trim()

    companion object {
        const val INVALID_OUTPUT = "invalid_output"
        private const val MAX_TITLE = 200
        private const val MAX_SUMMARY = 4_000
        private const val MAX_NOTE = 300

        private fun Usage?.plus(other: Usage?): Usage? = when {
            other == null -> this
            this == null -> other
            else -> Usage(other.model, attempts + other.attempts, latencyMs + other.latencyMs, sum(promptTokens, other.promptTokens),
                sum(outputTokens, other.outputTokens), sum(thoughtTokens, other.thoughtTokens))
        }

        private fun sum(a: Int?, b: Int?) = if (a == null && b == null) null else (a ?: 0) + (b ?: 0)

        private fun AiResult<*>.notOk(): AiResult<Nothing> = when (this) {
            is AiResult.Ok -> AiResult.Failed("internal", "not a failure")
            is AiResult.RateLimited -> this
            is AiResult.Failed -> this
            is AiResult.Deferred -> this
        }
    }
}

/**
 * Story outline prompt v1 (P13-4, D-176): [INSTRUCTIONS] (word for word in `docs/prompts/story-outline.md`) + the film's
 * title, the recap length, the owner's summary and every approved beat (id, time, importance, type, seen, said).
 */
object StoryOutlinePrompt {
    const val SYSTEM = "You plan Burmese movie recaps from a list of story beats seen in the film. Return only JSON that matches the schema."

    val INSTRUCTIONS: String = """
        The beats below were seen and heard in a film, in time order. Plan a Burmese recap of the film from them.
        Rules:
        1. title: the film's title as the recap should name it; keep the given title when there is one.
        2. summaryMy: the story in Burmese (Myanmar script), 5 to 10 sentences in time order: who wants what, what stands in the way, how it ends. Use only what the beats and the owner's summary say. Never invent names.
        3. anchors: the beats the recap must tell (the set-up, the turning points, the ending), each with a short note in Burmese of what to say there.
        4. skip: the beats the recap should leave out (titles, credits, repeats, moments that do not move the story).
        5. Use only the beat ids listed. A beat is never both an anchor and skipped. The beats not skipped should run about the recap length given below.
    """.trimIndent()

    /** Seen / said text sent per beat. */
    const val BEAT_CHARS = 240

    fun text(beats: List<Beat>, title: String, summary: String, targetMs: Long, note: String? = null): String = buildString {
        append(INSTRUCTIONS).append("\n\n")
        append("Film: ").append(if (title.isBlank()) "(no title given)" else "\"${title.trim()}\"").append('\n')
        append("Recap length: about ").append(clock(targetMs)).append(" of the film shown (the beats below run ")
            .append(clock(beats.sumOf { it.endMs - it.startMs })).append(").\n")
        if (summary.isNotBlank()) append("Owner's summary (follow it; it may be Burmese or English):\n").append(summary.trim()).append('\n')
        append("\nBeats (id, time, importance, type: seen — said):\n")
        beats.sortedBy { it.startMs }.forEach { b ->
            append(b.id).append(' ').append(clock(b.startMs)).append('–').append(clock(b.endMs)).append(" (").append(b.importance).append(") ")
                .append(b.type.name).append(": ").append(b.visualMy.trim().take(BEAT_CHARS))
            if (b.dialogue.isNotBlank()) append(" — \"").append(b.dialogue.trim().take(BEAT_CHARS)).append('"')
            append('\n')
        }
        if (!note.isNullOrBlank()) append('\n').append(note)
    }

    fun repairNote(problem: String): String = "Your previous answer had a problem: $problem. Answer again with the whole outline, in the same JSON shape, using only the beat ids listed."

    val SCHEMA = JsonSchema(
        Json.parseToJsonElement(
            """{"type":"object","properties":{"title":{"type":"string"},"summaryMy":{"type":"string"},""" +
                """"anchors":{"type":"array","items":{"type":"object","properties":{"beat":{"type":"string"},"note":{"type":"string"}},"required":["beat","note"]}},""" +
                """"skip":{"type":"array","items":{"type":"string"}}},"required":["title","summaryMy","anchors","skip"]}""",
        ).jsonObject,
    )

    private fun clock(ms: Long): String {
        val s = ms / 1000
        return if (s >= 3600) "${s / 3600}:${(s / 60 % 60).toString().padStart(2, '0')}:${(s % 60).toString().padStart(2, '0')}"
        else "${s / 60}:${(s % 60).toString().padStart(2, '0')}"
    }
}
