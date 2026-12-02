package io.github.alalkipgen.autoflow.ai.subtitles

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.JsonSchema
import io.github.alalkipgen.autoflow.ai.TextProvider
import io.github.alalkipgen.autoflow.ai.prompts.PromptsV2
import io.github.alalkipgen.autoflow.ai.validate.IdItem
import io.github.alalkipgen.autoflow.ai.validate.IdRepair
import io.github.alalkipgen.autoflow.ai.validate.IdRules
import io.github.alalkipgen.autoflow.core.recap.AiTimingStage
import io.github.alalkipgen.autoflow.core.recap.timedAiStage
import io.github.alalkipgen.autoflow.core.config.PronounWords
import io.github.alalkipgen.autoflow.core.model.CastAge
import io.github.alalkipgen.autoflow.core.model.CastGender
import io.github.alalkipgen.autoflow.core.subtitles.TranslateCast
import io.github.alalkipgen.autoflow.core.text.BurmeseLint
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

/** One batch to translate (specs/quick-tools.md §8): [lines] in order, the lines before them as [context]. */
data class TranslateBrief(
    /** The original language when known (`en`, `ko`, …), null = not known. */
    val lang: String?,
    /** `spoken` (everyday, default, Q-39) or `formal`. */
    val style: String,
    /** Names to keep the same: original → Burmese. */
    val names: List<Pair<String, String>> = emptyList(),
    /** The previous lines: original and Burmese when there is one. */
    val context: List<Pair<String, String?>> = emptyList(),
    /** id → original text. */
    val lines: List<Pair<String, String>>,
    /** P11-8a: Dubbing (spoken over the picture) rather than on-screen subtitles; only the v2 prompts differ. */
    val speech: Boolean = false,
    /** P11-8a: id → the line's time in ms; v2 Dubbing asks at most `lint.maxSyllablesPerSecond` × that many syllables. */
    val slotsMs: Map<String, Long> = emptyMap(),
    /** P11-11: the project's story memory (Dubbing; D-157); empty = no `storyMemory`, the prompt of before. */
    val memory: io.github.alalkipgen.autoflow.core.prompt.StoryFacts = io.github.alalkipgen.autoflow.core.prompt.StoryFacts(),
    /** P12-4: who says each line to whom (Dubbing, flag `labs.speakerDub`); null or none of [lines] = the prompt of before. */
    val cast: TranslateCast? = null,
) {
    /** The cast's part for these lines: null when none of them has a speaker. */
    val castHere: TranslateCast? get() = cast?.takeIf { c -> lines.any { it.first in c.lines } }
}

/**
 * Subtitle lines to natural Burmese on any [TextProvider] (D-81): line-aligned JSON `{lines:[{id, textMy}]}`, matched
 * by id (P11-10, §6.7): each asked id once, no unknown or duplicate ids, non-empty text of a sane length. Lines that
 * are not usable are asked again on their own, with the reasons, at most twice ([IdRepair]); the answer holds every
 * usable line in the asked order and never a made-up one — lines still missing stay untranslated for the caller to
 * show. A line with letters of another script (lint L2, P11-6a) is not usable. When no line is usable the batch fails alone (`Failed("invalid_output")`); busy / failed first requests are
 * returned as they are.
 */
class SubtitleTranslator(private val text: TextProvider) {
    /** [v2]: the P11-8a rule pack (flag `prompts.v2`); null = the v1 prompts, byte-identical. */
    suspend fun translate(brief: TranslateBrief, v2: PromptsV2? = null): AiResult<List<Pair<String, String>>> {
        val originals = brief.lines.toMap()
        // P11-6a: lint L2 joins the shared rules (§6.7) — a line with letters of another script is asked again.
        val rules = IdRules(maxLength = { id -> originals[id]?.let { maxLength(it) } }, checks = listOf { _, t -> LINT.otherScriptProblem(t) })
        val r = IdRepair().run(brief.lines.map { it.first }, rules, { timedAiStage(AiTimingStage.PARSE) { items(it) } }) { ids, problems ->
            val p = if (problems.isEmpty()) prompt(brief, v2)
            else prompt(brief.copy(lines = brief.lines.filter { it.first in ids }), v2) + "\n\n" + IdRepair.repairNote(ids, problems)
            text.json(p, schema(ids.size), when { v2 == null -> system(brief.style); brief.speech -> PromptsV2.DUB_SYSTEM; else -> PromptsV2.SUBTITLES_SYSTEM } +
                (if (brief.memory.isEmpty) "" else MEMORY_RULE) + (if (brief.cast == null) "" else CAST_RULE))
        }
        return when (r) {
            is AiResult.Ok -> if (r.value.texts.isEmpty()) {
                AiResult.Failed(INVALID_OUTPUT, "The model returned no usable lines: " + r.value.unresolved.values.distinct().joinToString("; "))
            } else AiResult.Ok(r.value.texts.toList(), r.value.usage)
            is AiResult.RateLimited -> r
            is AiResult.Failed -> r
            is AiResult.Deferred -> r
        }
    }

    companion object {
        const val INVALID_OUTPUT = "invalid_output"
        private val LINT = BurmeseLint()
        const val STYLE_SPOKEN = "spoken"
        const val STYLE_FORMAL = "formal"

        fun system(style: String): String = "You translate film subtitles into natural Burmese (Myanmar Unicode) for on-screen reading. " +
            (if (style == STYLE_FORMAL) "Use formal written Burmese (စာစကား). " else "Use everyday spoken Burmese (ပြောစကား) as people really talk. ") +
            "Keep each line short like a subtitle and keep its meaning and tone. Use the given Burmese for the listed names. " +
            "Keep numbers as they are. Return one Burmese line per given id, in the same order, with no notes or explanations."

        /** P11-11 (D-157): appended to the system text only while the request has a story memory. */
        const val MEMORY_RULE = " storyMemory is read-only context about the characters: storyMemory.confirmed are locked facts " +
            "(use those Burmese names exactly; keep gender, age and relations in how they speak and are spoken to); " +
            "storyMemory.suggested are unconfirmed hints that may be wrong — never state them as fact."

        /**
         * P12-4 (§6.8): appended to the system text when the job has a cast — in every batch of it, C-4 (D-197): the
         * system text stays the same from batch to batch, so Gemini's implicit cache can read it.
         */
        const val CAST_RULE = " speakers says who talks: a line's speaker and listener are ids in speakers (confirmed false = " +
            "a suggestion that may be wrong). Choose the Burmese words for \"I\" and \"you\" from pronouns by the speaker's " +
            "gender: polite to elders, strangers and anyone the speaker respects; close between friends and close family, and to " +
            "someone younger. A speaker of unknown gender gets no word for \"I\" or \"you\": use the name or the role instead. " +
            "A speaker → listener pair keeps one register in every line; pairs gives the register a pair already has."

        fun prompt(brief: TranslateBrief, v2: PromptsV2? = null): String = buildJsonObject {
            put("lang", brief.lang ?: "unknown")
            put("style", brief.style)
            putJsonArray("names") { brief.names.forEach { (from, my) -> addJsonObject { put("from", from); put("my", my) } } }
            if (!brief.memory.isEmpty) putJsonObject("storyMemory") {
                putJsonArray("confirmed") { brief.memory.confirmed.forEach { add(it) } }
                putJsonArray("suggested") { brief.memory.suggested.forEach { add(it) } }
            }
            val cast = brief.castHere
            if (cast != null) castPart(cast, brief.lines.map { it.first })
            putJsonArray("context") { brief.context.forEach { (t, my) -> addJsonObject { put("text", t); my?.let { put("textMy", it) } } } }
            putJsonArray("lines") {
                brief.lines.forEach { (id, t) ->
                    addJsonObject {
                        put("id", id); put("text", t)
                        if (v2 != null && brief.speech) brief.slotsMs[id]?.let { put("maxSyllables", v2.syllables(it)) }
                        cast?.lines?.get(id)?.let { l -> put("speaker", l.speaker); l.listener?.let { put("listener", it) } }
                    }
                }
            }
        }.toString()

        /** P12-4: the speakers of [ids] (and their listeners), the pronoun table and the pairs among them (the auditor sends the same). */
        internal fun kotlinx.serialization.json.JsonObjectBuilder.castPart(cast: TranslateCast, ids: List<String>) {
            val here = ids.mapNotNull { cast.lines[it] }
            val named = here.flatMap { listOfNotNull(it.speaker, it.listener) }.toSet()
            val pairs = here.filter { it.listener != null }.map { it.speaker to it.listener!! }.toSet()
            putJsonArray("speakers") {
                cast.speakers.filter { it.id in named }.forEach { s ->
                    addJsonObject {
                        put("id", s.id); if (s.nameMy.isNotBlank()) put("name", s.nameMy)
                        put("gender", gender(s.gender)); put("age", age(s.ageGroup))
                        s.relationsMy?.let { put("relations", it) }
                        put("confirmed", s.confirmed)
                    }
                }
            }
            putJsonObject("pronouns") { putJsonObject("male") { words(cast.male) }; putJsonObject("female") { words(cast.female) } }
            val known = cast.pairs.filter { (it.speaker to it.listener) in pairs }
            if (known.isNotEmpty()) putJsonArray("pairs") {
                known.forEach { p -> addJsonObject { put("speaker", p.speaker); put("listener", p.listener); put("register", p.register.name.lowercase()) } }
            }
        }

        private fun kotlinx.serialization.json.JsonObjectBuilder.words(w: PronounWords) {
            putJsonObject("I") { w.iPolite.firstOrNull()?.let { put("polite", it) }; w.iClose.firstOrNull()?.let { put("close", it) } }
            putJsonObject("you") { w.youPolite.firstOrNull()?.let { put("polite", it) }; w.youClose.firstOrNull()?.let { put("close", it) } }
        }

        private fun gender(g: CastGender) = when (g) { CastGender.MALE -> "male"; CastGender.FEMALE -> "female"; CastGender.UNKNOWN -> "unknown" }
        private fun age(a: CastAge) = when (a) { CastAge.CHILD -> "child"; CastAge.ADULT -> "adult"; CastAge.ELDER -> "elder"; CastAge.UNKNOWN -> "unknown" }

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

        /** A translation longer than this is a runaway answer, not a subtitle (§6.7 length bounds). */
        fun maxLength(original: String): Int = 8 * original.length + 80

        /** The answer's items, in answer order; throws when it is not `{lines:[…]}`. */
        fun items(json: JsonElement): List<IdItem> {
            val items = (json as? JsonObject)?.get("lines")?.jsonArray ?: error("missing \"lines\"")
            return items.map { item ->
                val o = item as? JsonObject
                IdItem((o?.get("id") as? JsonPrimitive)?.contentOrNull, (o?.get("textMy") as? JsonPrimitive)?.contentOrNull)
            }
        }
    }
}
