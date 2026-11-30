package io.github.alalkipgen.autoflow.ai.lexicon

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.JsonSchema
import io.github.alalkipgen.autoflow.ai.TextProvider
import io.github.alalkipgen.autoflow.ai.validate.IdItem
import io.github.alalkipgen.autoflow.ai.validate.IdRepair
import io.github.alalkipgen.autoflow.ai.validate.IdRules
import io.github.alalkipgen.autoflow.core.recap.AiTimingStage
import io.github.alalkipgen.autoflow.core.recap.LexiconWord
import io.github.alalkipgen.autoflow.core.recap.timedAiStage
import io.github.alalkipgen.autoflow.core.text.BurmeseLint
import io.github.alalkipgen.autoflow.core.text.BurmeseSyllables
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * ✨ Suggest pronunciations (next-level §6.1, §6.7, R7; P11-7) on any [TextProvider]: one request with the words only,
 * `{words:[{id, written, context}]}` → `{words:[{id, spoken}]}`, checked by the shared [IdRepair] — each ID once, no
 * blank answer, a sane length, Myanmar script only (no Latin or other letters). Invalid IDs are asked again (≤ 2 rounds);
 * the rest come back in `unresolved`. The answers are suggestions: the caller saves them as `suggested` entries.
 */
class LexiconSuggester(private val text: TextProvider) {
    /** Answers by word ID: `w1` = the first of [words], … ([ids]). */
    suspend fun suggest(words: List<LexiconWord>): AiResult<IdRepair.Outcome> {
        val byId = ids(words).zip(words).toMap()
        val rules = IdRules(maxLength = { id -> byId[id]?.let { maxLength(it.word) } }, checks = listOf { _, t -> problem(t) })
        return IdRepair().run(byId.keys.toList(), rules, { timedAiStage(AiTimingStage.PARSE) { items(it) } }) { ids, problems ->
            val p = prompt(ids.map { it to byId.getValue(it) })
            text.json(if (problems.isEmpty()) p else p + "\n\n" + IdRepair.repairNote(ids, problems), schema(ids.size), SYSTEM)
        }
    }

    companion object {
        private val LINT = BurmeseLint()

        const val SYSTEM = "You tell a Burmese text-to-speech voice how to say English words, names and letter words. " +
            "For each word write how a Burmese speaker says it, in Myanmar Unicode script only (Facebook → ဖေ့စ်ဘွတ်, " +
            "CEO → စီအီးအို, Anna → အန်နာ). Spell the sound; translate only when Burmese speakers always say the Burmese word. " +
            "Return one answer per given id, in the same order, with no notes."

        fun ids(words: List<LexiconWord>): List<String> = words.indices.map { "w${it + 1}" }

        fun prompt(words: List<Pair<String, LexiconWord>>): String = buildJsonObject {
            putJsonArray("words") { words.forEach { (id, w) -> addJsonObject { put("id", id); put("written", w.word); put("context", w.context) } } }
        }.toString()

        fun schema(count: Int): JsonSchema = JsonSchema(buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
                putJsonObject("words") {
                    put("type", "array"); put("minItems", count); put("maxItems", count)
                    putJsonObject("items") {
                        put("type", "object")
                        putJsonObject("properties") {
                            putJsonObject("id") { put("type", "string") }
                            putJsonObject("spoken") { put("type", "string") }
                        }
                        putJsonArray("required") { add("id"); add("spoken") }
                    }
                }
            }
            putJsonArray("required") { add("words") }
        })

        /** A spoken form longer than this is a runaway answer (§6.7 length bounds). */
        fun maxLength(written: String): Int = 4 * written.length + 16

        /** Why [spoken] is not usable, or null: it must be Myanmar script, without Latin or other letters. */
        fun problem(spoken: String): String? = when {
            spoken.any { it in 'A'..'Z' || it in 'a'..'z' } -> "Latin letters left: write the sound in Myanmar script"
            spoken.none { BurmeseSyllables.isBurmese(it) } -> "no Myanmar script"
            else -> LINT.otherScriptProblem(spoken)
        }

        /** The answer's items, in answer order; throws when it is not `{words:[…]}`. */
        fun items(json: JsonElement): List<IdItem> {
            val items = (json as? JsonObject)?.get("words")?.jsonArray ?: error("missing \"words\"")
            return items.map { item ->
                val o = item as? JsonObject
                IdItem((o?.get("id") as? JsonPrimitive)?.contentOrNull, (o?.get("spoken") as? JsonPrimitive)?.contentOrNull)
            }
        }
    }
}
