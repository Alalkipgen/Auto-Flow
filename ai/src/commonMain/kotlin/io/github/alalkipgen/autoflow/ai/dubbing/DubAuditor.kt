package io.github.alalkipgen.autoflow.ai.dubbing

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.JsonSchema
import io.github.alalkipgen.autoflow.ai.TextProvider
import io.github.alalkipgen.autoflow.ai.Usage
import io.github.alalkipgen.autoflow.ai.subtitles.SubtitleTranslator
import io.github.alalkipgen.autoflow.ai.validate.IdItem
import io.github.alalkipgen.autoflow.ai.validate.IdRepair
import io.github.alalkipgen.autoflow.ai.validate.IdRules
import io.github.alalkipgen.autoflow.core.audio.AudioCheck
import io.github.alalkipgen.autoflow.core.recap.AiTimingStage
import io.github.alalkipgen.autoflow.core.recap.timedAiStage
import io.github.alalkipgen.autoflow.core.subtitles.TranslateCast
import io.github.alalkipgen.autoflow.core.text.BurmeseLint
import io.github.alalkipgen.autoflow.core.text.LATIN_WORD
import kotlinx.serialization.json.JsonArray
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

/** What the auditor may flag: nothing else — not style, word choice or tone. */
enum class AuditIssue { MEANING, PRONOUN, LATIN, LENGTH }

/** One dub line to check: its [original] dialogue, the Burmese the voice says ([textMy]) and its syllable limit. */
data class AuditLine(val id: String, val original: String, val textMy: String, val maxSyllables: Int? = null)

/** The auditor's word on a line: [issues] (empty = nothing to fix) and, when there are some, [fixMy] = the line fixed for them only. */
data class AuditVerdict(val issues: List<AuditIssue>, val fixMy: String? = null)

/** Every line's verdict in asked order; [unresolved] = lines still without a usable answer after the repair rounds (with why). */
data class AuditAnswer(val verdicts: Map<String, AuditVerdict>, val unresolved: Map<String, String>, val usage: Usage?)

/**
 * The dub auditor: one ID-locked request per chunk with each line's original, its Burmese, its
 * syllable limit and — with speakers — who says it to whom and the pronoun table. It only flags meaning
 * drift, pronoun mismatch, Latin letters and length, and suggests a fixed line for a flagged one; the caller shows the
 * suggestions and the user applies them line by line. Checked by the shared [IdRepair]: each asked id
 * once, a known issue kind, a flagged line with a different fixed line in Burmese script (no Latin left when it says
 * latin, within the limit when it says length), a sane length; invalid lines are asked again on their own (≤ 2 rounds). Code checks what it can measure: a Latin flag stays only while the
 * line has Latin letters, a length flag only while the line has more syllables than its limit.
 */
class DubAuditor(private val text: TextProvider) {
    /** Who answers ([TextProvider.service]). */
    val service: String get() = text.service

    suspend fun audit(lines: List<AuditLine>, lang: String?, cast: TranslateCast? = null): AiResult<AuditAnswer> {
        val byId = lines.associateBy { it.id }
        val rules = IdRules(maxLength = { id -> byId[id]?.let { maxLength(it.textMy) } }, checks = listOf { id, t -> problem(byId[id], t) })
        val r = IdRepair().run(lines.map { it.id }, rules, { timedAiStage(AiTimingStage.PARSE) { items(it) } }) { ids, problems ->
            val p = prompt(lines.filter { it.id in ids }, lang, cast)
            text.json(if (problems.isEmpty()) p else p + "\n\n" + IdRepair.repairNote(ids, problems), schema(ids.size), SYSTEM)
        }
        return when (r) {
            is AiResult.Ok -> AiResult.Ok(AuditAnswer(r.value.texts.mapValues { (id, t) -> measured(byId.getValue(id), decode(t)!!) }, r.value.unresolved, r.value.usage), r.value.usage)
            is AiResult.RateLimited -> r
            is AiResult.Failed -> r
            is AiResult.Deferred -> r
        }
    }

    companion object {
        private val LINT = BurmeseLint()
        private const val SEP = '\u0001' // not whitespace: the shared checks trim texts

        const val SYSTEM = "You check Burmese (Myanmar Unicode) dub lines against the original film dialogue. For every given id " +
            "list only these issues: meaning = the Burmese says something the original does not, or drops or changes what it " +
            "says (a name, a number, who does what to whom); pronoun = a word for \"I\" or \"you\" that does not fit the speaker's " +
            "gender, or the register their speaker → listener pair keeps (see speakers, pronouns and pairs, when given); latin = " +
            "Latin letters left in the Burmese; length = more Burmese syllables than maxSyllables. Never flag style, word choice " +
            "or tone. For a line with issues, textMy = the line fixed for those issues only, keeping everything else. For a line " +
            "without issues, issues is empty and textMy is the line as it is. Return one item for every id, in the same order, " +
            "with no notes or explanations."

        fun prompt(lines: List<AuditLine>, lang: String?, cast: TranslateCast? = null): String = buildJsonObject {
            put("lang", lang ?: "unknown")
            val here = cast?.takeIf { c -> lines.any { it.id in c.lines } }
            if (here != null) with(SubtitleTranslator) { castPart(here, lines.map { it.id }) }
            putJsonArray("lines") {
                lines.forEach { l ->
                    addJsonObject {
                        put("id", l.id); put("text", l.original); put("textMy", l.textMy)
                        l.maxSyllables?.let { put("maxSyllables", it) }
                        here?.lines?.get(l.id)?.let { c -> put("speaker", c.speaker); c.listener?.let { put("listener", it) } }
                    }
                }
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
                            putJsonObject("issues") {
                                put("type", "array")
                                putJsonObject("items") { put("type", "string"); putJsonArray("enum") { AuditIssue.entries.forEach { add(it.name.lowercase()) } } }
                            }
                            putJsonObject("textMy") { put("type", "string") }
                        }
                        putJsonArray("required") { add("id"); add("issues"); add("textMy") }
                    }
                }
            }
            putJsonArray("required") { add("lines") }
        })

        /** A fixed line longer than this is a runaway answer (the AI answer check's length bound). */
        fun maxLength(line: String): Int = 2 * line.length + 40

        /**
         * The answer's items, in answer order; each item's text = its issue names, a separator, its textMy (so the
         * shared checks see one string). Throws when it is not `{lines:[…]}`.
         */
        fun items(json: JsonElement): List<IdItem> {
            val items = (json as? JsonObject)?.get("lines")?.jsonArray ?: error("missing \"lines\"")
            return items.map { item ->
                val o = item as? JsonObject
                val issues = (o?.get("issues") as? JsonArray)?.map { (it as? JsonPrimitive)?.contentOrNull?.trim().orEmpty() }
                val my = (o?.get("textMy") as? JsonPrimitive)?.contentOrNull
                IdItem((o?.get("id") as? JsonPrimitive)?.contentOrNull, if (issues == null) null else issues.joinToString(",") + SEP + my.orEmpty())
            }
        }

        /** [t] (see [items]) as a verdict; null when an issue is not one of [AuditIssue]. */
        fun decode(t: String): AuditVerdict? {
            val names = t.substringBefore(SEP).split(',').map { it.trim() }.filter { it.isNotEmpty() }
            val issues = names.map { n -> AuditIssue.entries.firstOrNull { it.name.equals(n, ignoreCase = true) } ?: return null }.distinct()
            return AuditVerdict(issues, t.substringAfter(SEP, "").trim().takeIf { issues.isNotEmpty() && it.isNotEmpty() })
        }

        /** Why answer [t] for [line] is not usable, or null. */
        private fun problem(line: AuditLine?, t: String): String? {
            val v = decode(t) ?: return "an issue is not one of ${AuditIssue.entries.joinToString { it.name.lowercase() }}"
            if (v.issues.isEmpty()) return null
            val fix = v.fixMy ?: return "it lists issues but gives no fixed textMy"
            if (line != null && fix == line.textMy.trim()) return "it lists issues but textMy is the same line; fix it, or list no issues"
            if (AuditIssue.LATIN in v.issues) LATIN_WORD.find(fix)?.let { return "it lists latin but textMy still has \"${it.value}\"; write it in Burmese" }
            val max = line?.maxSyllables
            if (AuditIssue.LENGTH in v.issues && max != null && AudioCheck.syllables(fix) > max)
                return "it lists length but textMy has ${AudioCheck.syllables(fix)} syllables, more than maxSyllables $max"
            return LINT.otherScriptProblem(fix)
        }

        /** Code checks what it can measure: Latin only while the line has Latin letters, length only while it is over its limit. */
        private fun measured(line: AuditLine, v: AuditVerdict): AuditVerdict {
            val issues = v.issues.filter { i ->
                when (i) {
                    AuditIssue.LATIN -> LATIN_WORD.containsMatchIn(line.textMy)
                    AuditIssue.LENGTH -> line.maxSyllables?.let { AudioCheck.syllables(line.textMy) > it } ?: false
                    else -> true
                }
            }
            return if (issues.isEmpty()) AuditVerdict(emptyList()) else v.copy(issues = issues)
        }
    }
}
