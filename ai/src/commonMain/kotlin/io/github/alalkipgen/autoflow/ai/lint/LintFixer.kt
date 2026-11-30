package io.github.alalkipgen.autoflow.ai.lint

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.JsonSchema
import io.github.alalkipgen.autoflow.ai.TextProvider
import io.github.alalkipgen.autoflow.ai.validate.IdItem
import io.github.alalkipgen.autoflow.ai.validate.IdRepair
import io.github.alalkipgen.autoflow.ai.validate.IdRules
import io.github.alalkipgen.autoflow.core.recap.AiTimingStage
import io.github.alalkipgen.autoflow.core.recap.timedAiStage
import io.github.alalkipgen.autoflow.core.text.BurmeseLint
import io.github.alalkipgen.autoflow.core.text.LintFinding
import io.github.alalkipgen.autoflow.core.text.LintFix
import io.github.alalkipgen.autoflow.core.text.LintRule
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

/** One flagged line for ✨ Fix flagged lines: its [id], the Burmese [text] to fix and what to fix in it ([problems], plain English). */
data class LintFixLine(val id: String, val text: String, val problems: List<String>)

/**
 * ✨ Fix flagged lines (next-level §6.3, §6.7; P11-6c) on any [TextProvider]: one request with the flagged lines only,
 * `{lines:[{id, text, fix:[…]}]}` → `{lines:[{id, textMy}]}`, checked by the shared [IdRepair] — each asked ID once, no
 * unknown, duplicate or blank answer, a sane length, no letters of another script (L2). Invalid IDs are asked again
 * on their own (at most 2 rounds); what is still invalid comes back in `unresolved`, never dropped or invented. The
 * texts are suggestions: the caller shows them and the user applies them line by line (R5).
 */
class LintFixer(private val text: TextProvider) {
    suspend fun fix(lines: List<LintFixLine>): AiResult<IdRepair.Outcome> {
        val byId = lines.associateBy { it.id }
        val rules = IdRules(maxLength = { id -> byId[id]?.let { maxLength(it.text) } }, checks = listOf { _, t -> LINT.otherScriptProblem(t) })
        return IdRepair().run(lines.map { it.id }, rules, { timedAiStage(AiTimingStage.PARSE) { items(it) } }) { ids, problems ->
            val p = prompt(lines.filter { it.id in ids })
            text.json(if (problems.isEmpty()) p else p + "\n\n" + IdRepair.repairNote(ids, problems), schema(ids.size), SYSTEM)
        }
    }

    companion object {
        private val LINT = BurmeseLint()

        const val SYSTEM = "You fix Burmese (Myanmar Unicode) narration and dub lines. In each line fix only the listed problems; " +
            "keep its meaning, names, numbers, tone and about its length, in everyday spoken Burmese (ပြောစကား). " +
            "Return one line per given id, in the same order, with no notes or explanations."

        fun prompt(lines: List<LintFixLine>): String = buildJsonObject {
            putJsonArray("lines") {
                lines.forEach { l -> addJsonObject { put("id", l.id); put("text", l.text); putJsonArray("fix") { l.problems.forEach { add(it) } } } }
            }
        }.toString()

        fun schema(count: Int): JsonSchema = JsonSchema(buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
                putJsonObject("lines") {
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
            putJsonArray("required") { add("lines") }
        })

        /** A fixed line longer than this is a runaway answer (§6.7 length bounds). */
        fun maxLength(original: String): Int = 2 * original.length + 40

        /** The answer's items, in answer order; throws when it is not `{lines:[…]}`. */
        fun items(json: JsonElement): List<IdItem> {
            val items = (json as? JsonObject)?.get("lines")?.jsonArray ?: error("missing \"lines\"")
            return items.map { item ->
                val o = item as? JsonObject
                IdItem((o?.get("id") as? JsonPrimitive)?.contentOrNull, (o?.get("textMy") as? JsonPrimitive)?.contentOrNull)
            }
        }

        /**
         * What the AI is asked to fix for [f], or null when this request does not fix it: deterministic and warn-only
         * findings, Latin (a pronunciation, P11-7) and too long (the existing Shorten flow) are not sent.
         */
        fun problem(f: LintFinding): String? = if (f.fix != LintFix.AI) null else when (f.rule) {
            LintRule.OTHER_SCRIPT -> "letters of another script (\"${f.params["p"].orEmpty()}\"): write it in Burmese"
            LintRule.SAME_ENDING -> "the same sentence ending as the lines around it (${f.params["n"].orEmpty()} in a row): end it another way"
            LintRule.META_TALK -> "talks about the video itself (\"${f.params["p"].orEmpty()}\"): tell what happens instead"
            LintRule.QUOTE -> "direct-quote marks in reported speech: retell it without quote marks"
            // P12-4 L11: keep the speaker's gender and the pair's one register (§6.8).
            LintRule.PRONOUN -> if (f.messageKey == "lint_pronoun_gender")
                "\"${f.params["p"].orEmpty()}\" is the other gender's word for \"I\"; the speaker is ${if (f.params["g"] == "MALE") "a man" else "a woman"}: use ${f.params["w"].orEmpty()}"
            else "\"${f.params["p"].orEmpty()}\" switches register: the other lines from this speaker to the same listener use \"${f.params["w"].orEmpty()}\"; " +
                "keep that register (the words for I and you, and the polite particles)"
            else -> null
        }
    }
}
