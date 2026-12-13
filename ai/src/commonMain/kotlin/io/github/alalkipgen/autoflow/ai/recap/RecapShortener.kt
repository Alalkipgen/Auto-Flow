package io.github.alalkipgen.autoflow.ai.recap

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.JsonSchema
import io.github.alalkipgen.autoflow.ai.TextProvider
import io.github.alalkipgen.autoflow.ai.validate.IdItem
import io.github.alalkipgen.autoflow.ai.validate.IdRepair
import io.github.alalkipgen.autoflow.ai.validate.IdRules
import io.github.alalkipgen.autoflow.core.audio.AudioCheck
import io.github.alalkipgen.autoflow.core.config.LintConfig
import io.github.alalkipgen.autoflow.core.recap.AiTimingStage
import io.github.alalkipgen.autoflow.core.recap.RecapRegister
import io.github.alalkipgen.autoflow.core.recap.timedAiStage
import io.github.alalkipgen.autoflow.core.text.BurmeseLint
import io.github.alalkipgen.autoflow.core.text.LATIN_WORD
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

/** One block ✨ Shorten sends: its [id], the Burmese [textMy] its voice says and at most [maxSyllables] for the new text. */
data class RecapShortenBlock(val id: String, val textMy: String, val maxSyllables: Int)

/**
 * ✨ Shorten for Recap blocks (docs/prompts/recap-shorten-v1.md) on any [TextProvider]: one ID-locked request,
 * `{register, names, blocks:[{id, textMy, maxSyllables}]}` → `{blocks:[{id, textMy}]}`, checked by the shared
 * [IdRepair]: each asked id once, no unknown, duplicate or blank answer, a sane length, then [problem] — at most
 * `maxSyllables` syllables, no Latin letters, no quote marks, no other script, the story's register kept. An id that
 * fails is asked again once with its reason; what still fails comes back in `unresolved`, never dropped or invented.
 * The texts are suggestions: the owner sees old next to new and applies them block by block.
 */
class RecapShortener(private val text: TextProvider) {
    /** Who answers ([TextProvider.service]). */
    val service: String get() = text.service

    suspend fun shorten(blocks: List<RecapShortenBlock>, register: RecapRegister, names: List<String> = emptyList()): AiResult<IdRepair.Outcome> {
        val byId = blocks.associateBy { it.id }
        val rules = IdRules(maxLength = { id -> byId[id]?.let { 2 * it.textMy.length + 40 } },
            checks = listOf { id, t -> byId[id]?.let { problem(it, t, register) } })
        return IdRepair(rounds = 1).run(blocks.map { it.id }, rules, { timedAiStage(AiTimingStage.PARSE) { items(it) } }) { ids, problems ->
            val p = prompt(blocks.filter { it.id in ids }, register, names)
            text.json(if (problems.isEmpty()) p else p + "\n\n" + IdRepair.repairNote(ids, problems), schema(ids.size), SYSTEM)
        }
    }

    companion object {
        private val LINT = BurmeseLint()
        private val QUOTES = LintConfig().quoteMarks.filter { it.isNotEmpty() }
        /** Sentence endings of each register, as the script prompt names them; a sentence ends at ။, ၊ or the end. */
        private val SPOKEN_END = Regex("(?:တယ်|မယ်)\\s*(?:[။၊]|$)")
        private val WRITTEN_END = Regex("(?:သည်|မည်)\\s*(?:[။၊]|$)")

        const val SYSTEM = "You make the Burmese (Myanmar Unicode) narration of a movie recap shorter, block by block, so each " +
            "block's voice fits the time of its scenes. Every new textMy has at most maxSyllables Burmese syllables. Keep what " +
            "happens, who does it, in what order and its numbers as written; leave out side details and repeated words first, and never add anything " +
            "the block does not say. End every sentence in the register the request names (spoken: တယ်, ပါတယ်; written: သည်, " +
            "ပါသည်) and never mix the two. Tell what someone says as reported speech, never with quotation marks. Write only " +
            "Myanmar script, no Latin letters: spell each name as the names list gives it. Return one item for every id, in " +
            "the same order, with no notes or explanations."

        fun prompt(blocks: List<RecapShortenBlock>, register: RecapRegister, names: List<String>): String = buildJsonObject {
            put("register", register.name.lowercase())
            if (names.isNotEmpty()) putJsonArray("names") { names.forEach { add(it) } }
            putJsonArray("blocks") {
                blocks.forEach { b -> addJsonObject { put("id", b.id); put("textMy", b.textMy); put("maxSyllables", b.maxSyllables) } }
            }
        }.toString()

        fun schema(count: Int): JsonSchema = JsonSchema(buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
                putJsonObject("blocks") {
                    put("type", "array"); put("minItems", count); put("maxItems", count)
                    putJsonObject("items") {
                        put("type", "object")
                        putJsonObject("properties") {
                            putJsonObject("id") { put("type", "string") }
                            putJsonObject("textMy") { put("type", "string") }
                        }
                        putJsonArray("required") { add("id"); add("textMy") }
                    }
                }
            }
            putJsonArray("required") { add("blocks") }
        })

        /** The answer's items, in answer order; throws when it is not `{blocks:[…]}`. */
        fun items(json: JsonElement): List<IdItem> {
            val items = (json as? JsonObject)?.get("blocks")?.jsonArray ?: error("missing \"blocks\"")
            return items.map { item ->
                val o = item as? JsonObject
                IdItem((o?.get("id") as? JsonPrimitive)?.contentOrNull, (o?.get("textMy") as? JsonPrimitive)?.contentOrNull)
            }
        }

        /**
         * Why the new [text] for [block] cannot be used, in plain English for the repair request, or null. The register
         * is checked only when the old text keeps it, so a block that already mixed is not refused for it.
         */
        fun problem(block: RecapShortenBlock, text: String, register: RecapRegister): String? {
            val n = AudioCheck.syllables(text)
            if (n > block.maxSyllables) return "it has $n syllables, at most ${block.maxSyllables}"
            LATIN_WORD.find(text)?.let { return "it has Latin letters (\"${it.value}\"); write them in Myanmar script" }
            QUOTES.firstOrNull { it in text }?.let { return "it has the quote mark $it; retell what is said as reported speech" }
            LINT.otherScriptProblem(text)?.let { return it }
            if (registerProblem(block.textMy, register) == null) registerProblem(text, register)?.let { return it }
            return null
        }

        /** [text] ends a sentence in the other register's way, or null. */
        fun registerProblem(text: String, register: RecapRegister): String? = when (register) {
            RecapRegister.WRITTEN -> SPOKEN_END.find(text)?.let { "it ends a sentence the spoken way (${it.value.trim()}) in a written story; use written endings such as သည်" }
            RecapRegister.SPOKEN -> WRITTEN_END.find(text)?.let { "it ends a sentence the written way (${it.value.trim()}) in a spoken story; use spoken endings such as တယ်" }
        }
    }
}
