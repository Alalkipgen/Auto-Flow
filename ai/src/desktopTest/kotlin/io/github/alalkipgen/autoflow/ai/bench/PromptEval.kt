package io.github.alalkipgen.autoflow.ai.bench

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.JsonSchema
import io.github.alalkipgen.autoflow.ai.TextProvider
import io.github.alalkipgen.autoflow.ai.prompts.PromptsV2
import io.github.alalkipgen.autoflow.ai.recap.RecapBrief
import io.github.alalkipgen.autoflow.ai.recap.RecapScriptGenerator
import io.github.alalkipgen.autoflow.ai.recap.SceneBrief
import io.github.alalkipgen.autoflow.ai.subtitles.SubtitleTranslator
import io.github.alalkipgen.autoflow.ai.subtitles.TranslateBrief
import io.github.alalkipgen.autoflow.core.audio.AudioCheck
import io.github.alalkipgen.autoflow.core.recap.RecapRegister
import io.github.alalkipgen.autoflow.core.recap.RecapStyle
import io.github.alalkipgen.autoflow.core.recap.RpmPacer
import io.github.alalkipgen.autoflow.core.text.BurmeseLint
import io.github.alalkipgen.autoflow.core.text.LintLine
import io.github.alalkipgen.autoflow.core.text.LintOptions
import io.github.alalkipgen.autoflow.core.text.LintRule
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** `docs/perf/prompt-eval/eval-set.json` (P11-8b): five short transcripts written for the eval, no media. */
@Serializable
data class EvalSet(val schemaVersion: Int = 1, val items: List<EvalItem>) {
    companion object {
        fun parse(text: String): EvalSet = Json { ignoreUnknownKeys = true }.decodeFromString(serializer(), text)
    }
}

@Serializable data class EvalName(val from: String, val my: String)
@Serializable data class EvalLine(val id: String, val startMs: Long, val endMs: Long, val text: String)

@Serializable
data class EvalItem(
    val id: String, val title: String, val category: String = "", val style: RecapStyle = RecapStyle.PLAIN,
    val register: RecapRegister = RecapRegister.SPOKEN, val translateStyle: String = SubtitleTranslator.STYLE_SPOKEN,
    val summary: String = "", val names: List<EvalName> = emptyList(), val scenes: List<List<Long>>, val lines: List<EvalLine>,
) {
    /** The lines inside scene [i] (by start time). */
    fun linesIn(i: Int): List<EvalLine> = lines.filter { it.startMs >= scenes[i][0] && it.startMs < scenes[i][1] }
}

enum class EvalTask { RECAP, DUB, SUBTITLES }

/** One checked unit: a scene (Recap) or a line (translation), its source text and the time it has. */
data class EvalUnit(val id: String, val source: String, val slotSec: Double)

data class Drift(val added: List<String>, val dropped: List<String>, val changed: List<String>) {
    val total: Int get() = added.size + dropped.size + changed.size
}

/** What one prompt version wrote for one task of one item, and its audit (null = the audit answer stayed invalid). */
data class EvalOutput(val item: String, val task: EvalTask, val v2: Boolean, val units: List<EvalUnit>, val texts: Map<String, String>,
    val error: String? = null, val drift: Drift? = null, val capped: Boolean = false)

/**
 * The P11-8b run: for every item, Recap script, Dubbing and Subtitles translation with v1 and with v2, each followed by one
 * meaning-drift audit request. Any [TextProvider]: Gemini in [PromptEvalLiveTest], a fake in [PromptEvalTest].
 */
class PromptEval(private val text: TextProvider, private val v2: PromptsV2) {
    suspend fun run(set: EvalSet): List<EvalOutput> = set.items.flatMap { item ->
        EvalTask.entries.flatMap { task ->
            listOf(false, true).map { v ->
                val before = (text as? CappedText)?.refused ?: 0
                audited(generate(item, task, v)).let { o -> o.copy(capped = ((text as? CappedText)?.refused ?: 0) > before) }
            }
        }
    }

    fun units(item: EvalItem, task: EvalTask): List<EvalUnit> = if (task == EvalTask.RECAP) item.scenes.indices.map { i ->
        EvalUnit("s${i + 1}", item.linesIn(i).joinToString(" ") { it.text }, (item.scenes[i][1] - item.scenes[i][0]) / 1000.0)
    } else item.lines.map { EvalUnit(it.id, it.text, (it.endMs - it.startMs) / 1000.0) }

    private suspend fun generate(item: EvalItem, task: EvalTask, v: Boolean): EvalOutput {
        val units = units(item, task)
        val pack = v2.takeIf { v }
        return if (task == EvalTask.RECAP) {
            val brief = RecapBrief(item.title, item.summary, item.style, item.scenes.mapIndexed { i, s -> SceneBrief(s[0], s[1], units[i].source) },
                item.register, item.names.map { "${it.my} (${it.from})" })
            when (val r = RecapScriptGenerator(text).write(brief, v2 = pack)) {
                is AiResult.Ok -> EvalOutput(item.id, task, v, units, units.zip(r.value) { u, t -> u.id to t }.toMap())
                else -> EvalOutput(item.id, task, v, units, emptyMap(), error = r.toString())
            }
        } else {
            val brief = TranslateBrief("en", item.translateStyle, item.names.map { it.from to it.my }, lines = item.lines.map { it.id to it.text },
                speech = task == EvalTask.DUB, slotsMs = item.lines.associate { it.id to it.endMs - it.startMs })
            when (val r = SubtitleTranslator(text).translate(brief, pack)) {
                is AiResult.Ok -> EvalOutput(item.id, task, v, units, r.value.toMap())
                else -> EvalOutput(item.id, task, v, units, emptyMap(), error = r.toString())
            }
        }
    }

    /** One audit request (one repair when the answer is not valid); none when nothing was written. */
    private suspend fun audited(o: EvalOutput): EvalOutput {
        if (o.texts.isEmpty()) return o
        val base = auditPrompt(o)
        var p = base
        repeat(2) {
            val r = text.json(p, AUDIT_SCHEMA, AUDIT_SYSTEM) as? AiResult.Ok ?: return o
            val problem = when (val d = parseDrift(r.value)) {
                is Result.Ok -> return o.copy(drift = d.drift)
                is Result.Bad -> d.problem
            }
            p = "$base\n\nYour previous answer was invalid: $problem. Return only JSON that matches the schema."
        }
        return o
    }

    sealed interface Result { data class Ok(val drift: Drift) : Result; data class Bad(val problem: String) : Result }

    companion object {
        const val AUDIT_SYSTEM = "You check a Burmese narration or translation against its English source for meaning drift. " +
            "List facts the output adds that the source does not support (added), facts of the source the output leaves out (dropped; " +
            "for a recap narration only facts that matter to the story) and facts it changes — names, numbers, who did what (changed). " +
            "Each item is one short English sentence. Use empty lists when there are none. Judge meaning only, not style."

        val AUDIT_SCHEMA = JsonSchema(buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
                listOf("added", "dropped", "changed").forEach { k -> putJsonObject(k) { put("type", "array"); putJsonObject("items") { put("type", "string") } } }
            }
            putJsonArray("required") { add("added"); add("dropped"); add("changed") }
        })

        fun auditPrompt(o: EvalOutput): String = buildJsonObject {
            put("task", when (o.task) { EvalTask.RECAP -> "recap narration (one text per scene)"; EvalTask.DUB -> "dubbing translation"; EvalTask.SUBTITLES -> "subtitle translation" })
            putJsonArray("source") { o.units.forEach { u -> addJsonObject { put("id", u.id); put("text", u.source) } } }
            putJsonArray("output") { o.units.forEach { u -> o.texts[u.id]?.let { t -> addJsonObject { put("id", u.id); put("textMy", t) } } } }
        }.toString()

        /** Validated in code: three lists of non-blank strings, at most 40 items of at most 400 characters each. */
        fun parseDrift(json: JsonElement): Result {
            val o = json as? JsonObject ?: return Result.Bad("the answer is not an object")
            val lists = listOf("added", "dropped", "changed").map { k ->
                val a = o[k] as? JsonArray ?: return Result.Bad("\"$k\" is missing or not a list")
                if (a.size > 40) return Result.Bad("\"$k\" has more than 40 items")
                a.map { e ->
                    val s = (e as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim() ?: return Result.Bad("\"$k\" has an item that is not text")
                    if (s.isEmpty() || s.length > 400) return Result.Bad("\"$k\" has an empty or too long item")
                    s
                }
            }
            return Result.Ok(Drift(lists[0], lists[1], lists[2]))
        }
    }
}

/** Counts tokens against [cap] (stops asking before it could pass it) and paces the requests; desktop test code only. */
class CappedText(private val inner: TextProvider, private val cap: Long, private val pacer: RpmPacer?, private val outputGuess: Long = 6_000) : TextProvider {
    var spent = 0L; private set
    /** C-4 (D-197): the part of the prompts Gemini read from its implicit cache. */
    var cached = 0L; private set
    var requests = 0; private set
    var refused = 0; private set
    val models = linkedSetOf<String>()

    override suspend fun json(prompt: String, schema: JsonSchema, system: String?): AiResult<JsonElement> {
        val guess = prompt.length + (system?.length ?: 0) + outputGuess
        if (spent + guess > cap) { refused++; return AiResult.Failed("token_cap", "the token cap ($cap) is near") }
        pacer?.pace()
        requests++
        val r = inner.json(prompt, schema, system)
        val u = (r as? AiResult.Ok)?.usage
        u?.model?.let { models += it }
        spent += u?.let { (it.promptTokens ?: 0).toLong() + (it.outputTokens ?: 0) + (it.thoughtTokens ?: 0) }?.takeIf { it > 0 } ?: guess
        cached += u?.cachedTokens ?: 0
        return r
    }
}

/** The P11-8b checks (pure): lint, ID / name / number preservation, length against the slot, drift, the gate. */
class PromptEvalScore(private val lint: BurmeseLint, private val rate: Double) {
    /** Lint findings by rule; Subtitles count only the on-screen rules, as the app shows them (P11-6b). */
    fun lint(o: EvalOutput): Map<LintRule, Int> {
        val lines = o.units.mapNotNull { u -> o.texts[u.id]?.let { LintLine(u.id, it, it, u.slotSec.takeIf { o.task != EvalTask.SUBTITLES }) } }
        return lint.check(lines, LintOptions(reportedSpeech = o.task == EvalTask.RECAP))
            .filter { o.task != EvalTask.SUBTITLES || it.rule in ON_SCREEN }.groupingBy { it.rule }.eachCount()
    }

    /** The checks one output has to keep: `id:l3`, `name:မီရာ@l1`, `number:204@l1` (Recap: names and numbers over the whole script). */
    fun kept(item: EvalItem, o: EvalOutput): Map<String, Boolean> = buildMap {
        o.units.forEach { u -> put("id:${u.id}", !o.texts[u.id].isNullOrBlank()) }
        if (o.task == EvalTask.RECAP) {
            val all = o.units.joinToString(" ") { it.source }
            val out = o.units.joinToString(" ") { o.texts[it.id].orEmpty() }
            item.names.filter { all.contains(it.from, ignoreCase = true) }.forEach { put("name:${it.my}", out.contains(it.my)) }
            numbers(all).forEach { n -> put("number:$n", n in numbers(out)) }
        } else o.units.forEach { u ->
            val out = o.texts[u.id].orEmpty()
            item.names.filter { u.source.contains(it.from, ignoreCase = true) }.forEach { put("name:${it.my}@${u.id}", out.contains(it.my)) }
            numbers(u.source).forEach { n -> put("number:$n@${u.id}", n in numbers(out)) }
        }
    }

    /** Each output text's syllables against what its slot holds at [rate] (Recap and Dubbing; Subtitles are read). */
    fun lengthRatios(o: EvalOutput): List<Double> = if (o.task == EvalTask.SUBTITLES) emptyList()
    else o.units.mapNotNull { u -> o.texts[u.id]?.let { AudioCheck.syllables(it) / (u.slotSec * rate) } }

    companion object {
        val ON_SCREEN = setOf(LintRule.OTHER_SCRIPT, LintRule.ZAWGYI, LintRule.REPEAT, LintRule.FORMATTING)
        private val NUMBER = Regex("[0-9၀-၉]+(?:[,:.][0-9၀-၉]+)*")

        /** Digit runs, Myanmar digits as ASCII and thousands commas dropped (`၆၀,၀၀၀` = `60,000` = `60000`). */
        fun numbers(text: String): Set<String> = NUMBER.findAll(text).map { m ->
            m.value.map { c -> if (c in '၀'..'၉') '0' + (c - '၀') else c }.joinToString("").replace(",", "")
        }.toSet()
    }
}
