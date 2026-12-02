package io.github.alalkipgen.autoflow.ai.bench

import io.github.alalkipgen.autoflow.core.text.LintRule
import java.util.Locale
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** One (item, task, run): the unit every comparison is made on. */
data class EvalCell(val item: String, val task: EvalTask, val run: Int)

/**
 * C-6 (G-PROMPT, spec §7): v1 against v2 on [model], cell by cell — only cells both answered with the same model.
 * [regressions] = checks (an ID, a name, a number) v2 lost in more runs than v1.
 */
data class PromptGate(val model: String, val cells: Int, val left: Int, val lintV1: Double, val lintV2: Double, val regressions: List<String>) {
    val decided: Boolean get() = cells >= MIN_CELLS
    /** v2 replaces v1 only with a higher lint mean and no regression; otherwise v1 (the default today) stays. */
    val v2Wins: Boolean get() = decided && lintV2 > lintV1 && regressions.isEmpty()

    companion object {
        /** Half of the 45 cells (5 items × 3 tasks × 3 runs), rounded up. */
        const val MIN_CELLS = 23
    }
}

/** C-3 (G-MODEL, spec §7): one task, the cheaper model against the default one with the winning prompt version. */
data class ModelGate(val task: EvalTask, val main: String, val lite: String, val cells: Int, val left: Int, val scoreMain: Double, val scoreLite: Double) {
    val decided: Boolean get() = cells >= MIN_CELLS
    val liteWins: Boolean get() = decided && scoreLite >= scoreMain - MARGIN

    companion object {
        const val MARGIN = 2.0
        /** Half of the 15 cells (5 items × 3 runs), rounded up. */
        const val MIN_CELLS = 8
    }
}

/** `model-prompt-eval.md` and `outputs.json` (desktop test code only). */
object PromptEvalReport {
    /** The model that answered, without the route (`chatbox:gemini-3.5-flash` is gemini-3.5-flash). */
    fun answered(o: EvalOutput): String = o.answeredBy.removePrefix(UsageLimitFallback.CHATBOX_PREFIX)

    private fun cellOf(o: EvalOutput) = EvalCell(o.item, o.task, o.run)

    private fun of(outputs: List<EvalOutput>, arm: EvalArm): Map<EvalCell, EvalOutput> =
        outputs.filter { it.arm == arm && !it.unanswered }.associateBy(::cellOf)

    fun promptGate(set: EvalSet, outputs: List<EvalOutput>, score: PromptEvalScore, model: String): PromptGate {
        val items = set.items.associateBy { it.id }
        val a = of(outputs, EvalArm(model, false)); val b = of(outputs, EvalArm(model, true))
        val all = outputs.filter { it.model == model }.map(::cellOf).toSet()
        val cells = a.keys.filter { c -> b[c]?.let { answered(it) == answered(a.getValue(c)) && answered(it).isNotEmpty() } == true }
        val lost = mutableMapOf<String, IntArray>()
        cells.forEach { c ->
            val item = items.getValue(c.item)
            listOf(a.getValue(c), b.getValue(c)).forEachIndexed { i, o ->
                score.kept(item, o).forEach { (k, kept) -> if (!kept) lost.getOrPut("${c.item} ${c.task.name.lowercase()} $k") { IntArray(2) }[i]++ }
            }
        }
        val regressions = lost.filter { it.value[1] > it.value[0] }.map { (k, n) -> "$k (v1 lost it in ${n[0]}, v2 in ${n[1]} of the runs compared)" }
        return PromptGate(model, cells.size, all.size - cells.size, mean(cells.map { score.lintScore(a.getValue(it)) }),
            mean(cells.map { score.lintScore(b.getValue(it)) }), regressions.sorted())
    }

    fun modelGates(set: EvalSet, outputs: List<EvalOutput>, score: PromptEvalScore, main: String, lite: String, v2: Boolean): List<ModelGate> {
        val items = set.items.associateBy { it.id }
        val a = of(outputs, EvalArm(main, v2)); val b = of(outputs, EvalArm(lite, v2))
        return EvalTask.entries.map { task ->
            val all = outputs.filter { it.task == task && it.v2 == v2 && (it.model == main || it.model == lite) }.map(::cellOf).toSet()
            val cells = a.keys.filter { c -> c.task == task && answered(a.getValue(c)) == main && b[c]?.let { answered(it) == lite } == true }
            ModelGate(task, main, lite, cells.size, all.size - cells.size, mean(cells.map { score.score(items.getValue(it.item), a.getValue(it)) }),
                mean(cells.map { score.score(items.getValue(it.item), b.getValue(it)) }))
        }
    }

    fun markdown(set: EvalSet, outputs: List<EvalOutput>, score: PromptEvalScore, main: String, lite: String, date: String, notes: List<String>): String = buildString {
        val items = set.items.associateBy { it.id }
        val flash = promptGate(set, outputs, score, main)
        val prompt = if (flash.decided) flash else promptGate(set, outputs, score, lite)
        val runs = outputs.maxOfOrNull { it.run } ?: 0
        appendLine("# Model and prompt eval (C-3 G-MODEL, C-6 G-PROMPT)")
        appendLine()
        appendLine("Run $date on `docs/perf/prompt-eval/eval-set.json`: ${set.items.size} transcripts × Recap script, Dubbing and Subtitles translation × " +
            "v1 / v2 × $main / $lite × $runs runs, thinking as `watch.thinking` asks. Criteria: `docs/perf/model-prompt-eval.md` (written before the run). " +
            "Written by `PromptEvalLiveTest` (Live AI test, suite = prompt-eval).")
        appendLine()
        appendLine("## G-PROMPT")
        appendLine()
        appendLine("| Model | Cells compared | Left out | Lint score v1 | Lint score v2 | Regressions | Winner |")
        appendLine("|---|---|---|---|---|---|---|")
        listOf(flash, promptGate(set, outputs, score, lite)).forEach { g ->
            appendLine("| ${g.model} | ${g.cells} | ${g.left} | ${fmt(g.lintV1)} | ${fmt(g.lintV2)} | ${g.regressions.size} | " +
                "${if (!g.decided) "— (fewer than ${PromptGate.MIN_CELLS} cells)" else if (g.v2Wins) "v2" else "v1"} |")
        }
        appendLine()
        appendLine(if (!prompt.decided) "**G-PROMPT: no result** — fewer than ${PromptGate.MIN_CELLS} cells on either model; v1 stays and the run is reported to the owner."
            else "**G-PROMPT (decided on ${prompt.model}): ${if (prompt.v2Wins) "v2 wins" else "v1 stays"}.**")
        appendLine()
        if (prompt.regressions.isNotEmpty()) { prompt.regressions.forEach { appendLine("- $it") }; appendLine() }
        val winner = prompt.decided && prompt.v2Wins
        appendLine("## G-MODEL (prompt ${if (winner) "v2" else "v1"})")
        appendLine()
        appendLine("| Task | Cells compared | Left out | Score $main | Score $lite | Needed | Model |")
        appendLine("|---|---|---|---|---|---|---|")
        modelGates(set, outputs, score, main, lite, winner).forEach { g ->
            appendLine("| ${g.task.name.lowercase()} | ${g.cells} | ${g.left} | ${fmt(g.scoreMain)} | ${fmt(g.scoreLite)} | ≥ ${fmt(g.scoreMain - ModelGate.MARGIN)} | " +
                "${if (!g.decided) "$main (fewer than ${ModelGate.MIN_CELLS} cells)" else if (g.liteWins) lite else main} |")
        }
        appendLine()
        appendLine("## Every arm by task")
        appendLine()
        appendLine("| Arm | Task | Answered | Busy / capped | Via another model | Lint score | Score | Lint findings | IDs missing | Names missing | Numbers missing | Mean length / target | Over target |")
        appendLine("|---|---|---|---|---|---|---|---|---|---|---|---|---|")
        outputs.groupBy { it.arm to it.task }.forEach { (key, list) ->
            val ok = list.filter { !it.unanswered }
            val k = ok.flatMap { o -> score.kept(items.getValue(o.item), o).filterValues { !it }.keys }
            val r = ok.flatMap { score.lengthRatios(it) }
            appendLine("| ${key.first.label} | ${key.second.name.lowercase()} | ${ok.size} | ${list.size - ok.size} | ${ok.count { answered(it) != it.model }} | " +
                "${fmt(mean(ok.map { score.lintScore(it) }))} | ${fmt(mean(ok.map { score.score(items.getValue(it.item), it) }))} | ${ok.sumOf { score.lint(it).values.sum() }} | " +
                "${k.count { it.startsWith("id:") }} | ${k.count { it.startsWith("name:") }} | ${k.count { it.startsWith("number:") }} | " +
                "${if (r.isEmpty()) "—" else fmt(r.average())} | ${r.count { it > 1.0 }} |")
        }
        appendLine()
        appendLine("## Lint findings by arm and rule")
        appendLine()
        appendLine("| Arm | " + LintRule.entries.joinToString(" | ") { it.code } + " | All |")
        appendLine("|---|" + LintRule.entries.joinToString("") { "---|" } + "---|")
        outputs.filter { !it.unanswered }.groupBy { it.arm }.forEach { (arm, list) ->
            val l = list.map { score.lint(it) }
            appendLine("| ${arm.label} | " + LintRule.entries.joinToString(" | ") { r -> "${l.sumOf { it[r] ?: 0 }}" } + " | ${l.sumOf { it.values.sum() }} |")
        }
        val failed = outputs.filter { it.error != null }
        if (failed.isNotEmpty()) {
            appendLine()
            appendLine("## Not written")
            appendLine()
            failed.forEach { appendLine("- run ${it.run} ${it.item} ${it.task.name.lowercase()} ${it.arm.label}${if (it.busy) " (busy)" else if (it.capped) " (token cap)" else ""}: ${it.error!!.take(120)}") }
        }
        appendLine()
        appendLine("## Notes")
        appendLine()
        notes.forEach { appendLine("- $it") }
    }

    /** Every output as JSON, for the record (`outputs.json`). */
    fun outputsJson(outputs: List<EvalOutput>): String = buildJsonArray {
        outputs.forEach { o ->
            add(buildJsonObject {
                put("run", o.run); put("item", o.item); put("task", o.task.name.lowercase()); put("model", o.model); put("prompt", if (o.v2) "v2" else "v1")
                put("answeredBy", o.answeredBy); o.error?.let { put("error", it) }; if (o.busy) put("busy", true); if (o.capped) put("capped", true)
                put("texts", buildJsonObject { o.texts.forEach { (k, t) -> put(k, t) } })
            })
        }
    }.toString()

    private fun mean(xs: List<Double>) = if (xs.isEmpty()) 0.0 else xs.average()
    private fun fmt(x: Double) = String.format(Locale.ROOT, "%.1f", x)
}
