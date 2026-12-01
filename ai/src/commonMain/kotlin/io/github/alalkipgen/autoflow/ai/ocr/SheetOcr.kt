package io.github.alalkipgen.autoflow.ai.ocr

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.JsonSchema
import io.github.alalkipgen.autoflow.ai.Usage
import io.github.alalkipgen.autoflow.ai.validate.IdItem
import io.github.alalkipgen.autoflow.ai.validate.IdRepair
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

/**
 * Reads the subtitle strips of one sheet picture (N-9, D-189; `media/ocr/OcrSheets`). Ok = the raw answer
 * `{"strips":[{"n":1,"text":"…"}]}` for the strips in [ask], checked by [SheetOcr]; [note] = what a repair asks again.
 */
interface OcrProvider {
    suspend fun readStrips(sheet: ByteArray, mime: String, rows: Int, ask: List<Int>, note: String?): AiResult<JsonElement>
}

/**
 * One sheet → the text of each strip (top = 1). The answer passes the shared rules (§6.7, [IdRepair]): every asked
 * strip exactly once; repair rounds send the same picture and ask only the strips still missing. An empty `text` is a
 * strip without a subtitle (kept as ""); a strip that stays unusable comes back in [Outcome.unresolved] — nothing is
 * invented.
 */
class SheetOcr(private val provider: OcrProvider, private val repair: IdRepair = IdRepair()) {
    /** By strip number (1 = top): what is written there ("" = nothing), and why the rest could not be read. */
    data class Outcome(val texts: Map<Int, String>, val unresolved: Map<Int, String>, val usage: Usage?, val requests: Int)

    suspend fun read(sheet: ByteArray, rows: Int, mime: String = "image/jpeg"): AiResult<Outcome> {
        val r = repair.run((1..rows).map { it.toString() }, decode = ::items) { ids, problems ->
            provider.readStrips(sheet, mime, rows, ids.map { it.toInt() }, if (problems.isEmpty()) null else IdRepair.repairNote(ids, problems))
        }
        return when (r) {
            is AiResult.Ok -> AiResult.Ok(Outcome(r.value.texts.entries.associate { (id, t) -> id.toInt() to (if (t == NONE) "" else t) },
                r.value.unresolved.mapKeys { it.key.toInt() }, r.value.usage, r.value.requests), r.value.usage)
            is AiResult.Failed -> r
            is AiResult.RateLimited -> r
            is AiResult.Deferred -> r
        }
    }

    /** An explicit empty `text` = no subtitle ([NONE], so the blank rule keeps meaning "no text field"). */
    private fun items(value: JsonElement): List<IdItem> {
        val strips = (value as? JsonObject)?.get("strips") as? JsonArray ?: throw IllegalArgumentException("no strips list")
        return strips.map { item ->
            val o = item as? JsonObject
            val n = (o?.get("n") as? JsonPrimitive)?.contentOrNull?.trim()?.toDoubleOrNull()?.takeIf { it % 1.0 == 0.0 }?.toInt()
            val text = (o?.get("text") as? JsonPrimitive)?.takeIf { it.isString }?.content
            IdItem(n?.toString(), text?.let { t -> if (t.isBlank()) NONE else t })
        }
    }

    companion object {
        private const val NONE = "\u2205"

        val SCHEMA = JsonSchema(Json.parseToJsonElement(
            """{"type":"object","properties":{"strips":{"type":"array","items":{"type":"object","properties":{"n":{"type":"integer"},"text":{"type":"string"}},"required":["n","text"]}}},"required":["strips"]}""",
        ).jsonObject)

        /** The request text after the picture: the layout, the rule (exactly what is written, never translated), the strips to answer. */
        fun prompt(rows: Int, ask: List<Int>, note: String?): String = buildString {
            append("The picture stacks ").append(rows).append(" strips from top to bottom, separated by thin magenta lines; strip 1 is at the top. ")
            append("Each strip is the bottom part of one video frame, in time order. For each strip, write the subtitle text burned into it ")
            append("exactly as shown — the same words, spelling and punctuation, each subtitle line on its own line — in the language shown: ")
            append("do not translate, correct or complete it. Ignore anything that is not a subtitle (logos, signs, the picture itself). ")
            append("A strip without a subtitle, or all magenta: text \"\".\n")
            append("Answer for strips: ").append(ask.joinToString(", ")).append('.')
            if (!note.isNullOrBlank()) append("\n\n").append(note)
        }
    }
}
