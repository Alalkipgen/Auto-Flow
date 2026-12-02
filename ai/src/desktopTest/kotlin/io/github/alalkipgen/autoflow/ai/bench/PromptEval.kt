package io.github.alalkipgen.autoflow.ai.bench

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.JsonSchema
import io.github.alalkipgen.autoflow.ai.TextProvider
import io.github.alalkipgen.autoflow.ai.prompts.PromptsV2
import io.github.alalkipgen.autoflow.ai.retry.isBusy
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
import io.github.alalkipgen.autoflow.core.text.LintFinding
import io.github.alalkipgen.autoflow.core.text.LintLine
import io.github.alalkipgen.autoflow.core.text.LintOptions
import io.github.alalkipgen.autoflow.core.text.LintRule
import kotlinx.coroutines.delay
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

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

/** C-3 / C-6 (G-MODEL, G-PROMPT): one model asked with one prompt version; "" = whatever the provider answers with (a fake). */
data class EvalArm(val model: String, val v2: Boolean) {
    val label: String get() = listOf(model, if (v2) "v2" else "v1").filter { it.isNotEmpty() }.joinToString(" ")
}

/**
 * What one arm wrote for one task of one item in one [run]. [answeredBy] = the models that answered (another one than
 * [model] only through a fallback); [busy] = still busy after the retries — like [capped], not the model's writing, so
 * left out of the gates.
 */
data class EvalOutput(val item: String, val task: EvalTask, val v2: Boolean, val units: List<EvalUnit>, val texts: Map<String, String>,
    val error: String? = null, val capped: Boolean = false, val model: String = "", val answeredBy: String = model,
    val run: Int = 1, val busy: Boolean = false) {
    val arm: EvalArm get() = EvalArm(model, v2)
    val unanswered: Boolean get() = capped || busy
}

/**
 * The eval: for every run, item and task, each arm writes the Recap script, the Dubbing or the Subtitles translation
 * with the app's own generator and translator (in that order, so a token cap or a busy spell cuts every arm at the same
 * place); a busy answer is asked again after [busyWaitMs] (then twice that) before it counts as [EvalOutput.busy]. The
 * gates are machine checks only (lint, IDs, names, numbers); P11-8b's meaning-drift audit is gone, so four arms × three
 * runs fit one live run's token cap. Any [TextProvider]: Gemini (and its Chatbox fallback) in [PromptEvalLiveTest], a
 * fake in [PromptEvalTest].
 */
class PromptEval(private val text: (EvalArm) -> TextProvider, private val v2: PromptsV2, private val busyRetries: Int = 2,
    private val busyWaitMs: Long = 30_000) {
    suspend fun run(set: EvalSet, arms: List<EvalArm>, runs: Int = 1): List<EvalOutput> = (1..runs).flatMap { r ->
        set.items.flatMap { item -> EvalTask.entries.flatMap { task -> arms.map { arm -> one(item, task, arm, r) } } }
    }

    private suspend fun one(item: EvalItem, task: EvalTask, arm: EvalArm, run: Int): EvalOutput {
        val provider = text(arm)
        var waits = 0
        while (true) {
            val before = (provider as? CappedText)?.refused ?: 0
            val seen = Seen(provider)
            val (written, busy) = generate(seen, item, task, arm.v2)
            val o = written.copy(model = arm.model, answeredBy = seen.models.joinToString("+"), run = run)
            if (((provider as? CappedText)?.refused ?: 0) > before) return o.copy(capped = true)
            if (busy && waits < busyRetries) { waits++; delay(busyWaitMs * waits); continue }
            return if (busy) o.copy(busy = true) else o
        }
    }

    /** The models that answered through it. */
    private class Seen(private val inner: TextProvider) : TextProvider {
        val models = linkedSetOf<String>()
        override suspend fun json(prompt: String, schema: JsonSchema, system: String?): AiResult<JsonElement> =
            inner.json(prompt, schema, system).also { r -> (r as? AiResult.Ok)?.usage?.model?.let { models += it } }
    }

    fun units(item: EvalItem, task: EvalTask): List<EvalUnit> = if (task == EvalTask.RECAP) item.scenes.indices.map { i ->
        EvalUnit("s${i + 1}", item.linesIn(i).joinToString(" ") { it.text }, (item.scenes[i][1] - item.scenes[i][0]) / 1000.0)
    } else item.lines.map { EvalUnit(it.id, it.text, (it.endMs - it.startMs) / 1000.0) }

    /** The output and whether the failure (if any) was only busy. */
    private suspend fun generate(text: TextProvider, item: EvalItem, task: EvalTask, v: Boolean): Pair<EvalOutput, Boolean> {
        val units = units(item, task)
        val pack = v2.takeIf { v }
        val r: AiResult<Map<String, String>> = if (task == EvalTask.RECAP) {
            val brief = RecapBrief(item.title, item.summary, item.style, item.scenes.mapIndexed { i, s -> SceneBrief(s[0], s[1], units[i].source) },
                item.register, item.names.map { "${it.my} (${it.from})" })
            when (val w = RecapScriptGenerator(text).write(brief, v2 = pack)) {
                is AiResult.Ok -> AiResult.Ok(units.zip(w.value) { u, t -> u.id to t }.toMap())
                is AiResult.RateLimited -> w
                is AiResult.Failed -> w
                is AiResult.Deferred -> w
            }
        } else {
            val brief = TranslateBrief("en", item.translateStyle, item.names.map { it.from to it.my }, lines = item.lines.map { it.id to it.text },
                speech = task == EvalTask.DUB, slotsMs = item.lines.associate { it.id to it.endMs - it.startMs })
            when (val t = SubtitleTranslator(text).translate(brief, pack)) {
                is AiResult.Ok -> AiResult.Ok(t.value.toMap())
                is AiResult.RateLimited -> t
                is AiResult.Failed -> t
                is AiResult.Deferred -> t
            }
        }
        return when (r) {
            is AiResult.Ok -> EvalOutput(item.id, task, v, units, r.value) to false
            else -> EvalOutput(item.id, task, v, units, emptyMap(), error = r.toString()) to r.isBusy()
        }
    }
}

/** The token count of a run, against [cap]; shared by the [CappedText] of every arm; desktop test code only. */
class TokenBudget(val cap: Long, internal val pacer: RpmPacer?, internal val outputGuess: Long = 6_000) {
    var spent = 0L; internal set
    /** C-4 (D-197): the part of the prompts Gemini read from its implicit cache. */
    var cached = 0L; internal set
    var requests = 0; internal set
    var refused = 0; internal set
    val models = linkedSetOf<String>()
    /** C-3: the tokens of each answering model (prompt + output + thinking). */
    val byModel = linkedMapOf<String, Long>()
}

/** Counts tokens against its [budget] (stops asking before it could pass the cap) and paces the requests; desktop test code only. */
class CappedText(private val inner: TextProvider, val budget: TokenBudget) : TextProvider {
    constructor(inner: TextProvider, cap: Long, pacer: RpmPacer?, outputGuess: Long = 6_000) : this(inner, TokenBudget(cap, pacer, outputGuess))

    val spent: Long get() = budget.spent
    val cached: Long get() = budget.cached
    val requests: Int get() = budget.requests
    val refused: Int get() = budget.refused
    val models: Set<String> get() = budget.models

    override suspend fun json(prompt: String, schema: JsonSchema, system: String?): AiResult<JsonElement> = with(budget) {
        val guess = prompt.length + (system?.length ?: 0) + outputGuess
        if (spent + guess > cap) { refused++; return AiResult.Failed("token_cap", "the token cap ($cap) is near") }
        pacer?.pace()
        requests++
        val r = inner.json(prompt, schema, system)
        val u = (r as? AiResult.Ok)?.usage
        u?.model?.let { models += it }
        val t = u?.let { (it.promptTokens ?: 0).toLong() + (it.outputTokens ?: 0) + (it.thoughtTokens ?: 0) }?.takeIf { it > 0 } ?: guess
        spent += t
        u?.model?.let { byModel[it] = (byModel[it] ?: 0) + t }
        cached += u?.cachedTokens ?: 0
        return r
    }
}

/** The P11-8b checks (pure): lint, ID / name / number preservation, length against the slot, drift, the gate. */
class PromptEvalScore(private val lint: BurmeseLint, private val rate: Double) {
    /** Lint findings by rule; Subtitles count only the on-screen rules, as the app shows them (P11-6b). */
    fun lint(o: EvalOutput): Map<LintRule, Int> = findings(o).groupingBy { it.rule }.eachCount()

    private fun findings(o: EvalOutput): List<LintFinding> {
        val lines = o.units.mapNotNull { u -> o.texts[u.id]?.let { LintLine(u.id, it, it, u.slotSec.takeIf { o.task != EvalTask.SUBTITLES }) } }
        return lint.check(lines, LintOptions(reportedSpeech = o.task == EvalTask.RECAP)).filter { o.task != EvalTask.SUBTITLES || it.rule in ON_SCREEN }
    }

    /** C-6 (G-PROMPT): the share of units written with no lint finding, 0–100. */
    fun lintScore(o: EvalOutput): Double {
        if (o.units.isEmpty()) return 0.0
        val linted = findings(o).map { it.lineId }.toSet()
        return 100.0 * o.units.count { u -> !o.texts[u.id].isNullOrBlank() && u.id !in linted } / o.units.size
    }

    /**
     * C-3 (G-MODEL): the share of clean units, 0–100 — written, no lint finding and (a translation) its own line's names
     * and numbers kept — with one unit less for each name or number a Recap script lost.
     */
    fun score(item: EvalItem, o: EvalOutput): Double {
        if (o.units.isEmpty()) return 0.0
        val linted = findings(o).map { it.lineId }.toSet()
        val lost = kept(item, o).filterValues { !it }.keys
        val clean = o.units.count { u -> !o.texts[u.id].isNullOrBlank() && u.id !in linted && lost.none { it.endsWith("@${u.id}") } }
        val scriptLost = if (o.task == EvalTask.RECAP) lost.count { !it.startsWith("id:") } else 0
        return 100.0 * (clean - scriptLost).coerceAtLeast(0) / o.units.size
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
