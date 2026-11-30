package io.github.alalkipgen.autoflow.ai.bench

import io.github.alalkipgen.autoflow.core.text.LintRule
import java.util.Locale
import kotlinx.serialization.json.put
import kotlin.random.Random

/** The P11-8b gate (next-level §7): needed, not enough — the default changes only after the owner's blind reading. */
data class PromptGate(val lintV1: Int, val lintV2: Int, val regressions: List<String>, val driftV1: Int, val driftV2: Int, val audited: Int, val missingAudits: Int,
    val pairs: Int = 0, val capped: Int = 0) {
    /** v1 had no finding: only zero for v2 counts as the fall. */
    val lintFall: Double get() = if (lintV1 == 0) (if (lintV2 == 0) 1.0 else 0.0) else 1.0 - lintV2.toDouble() / lintV1
    val lintPass: Boolean get() = lintFall >= 0.5
    val driftPass: Boolean get() = driftV2 <= driftV1 && missingAudits == 0
    val passed: Boolean get() = pairs > 0 && lintPass && regressions.isEmpty() && driftPass
}

/** `prompt-v2-eval.md` and the blind A/B reading sheet with its key (desktop test code only). */
object PromptEvalReport {
    fun gate(set: EvalSet, outputs: List<EvalOutput>, score: PromptEvalScore): PromptGate {
        val items = set.items.associateBy { it.id }
        val regressions = mutableListOf<String>()
        var driftV1 = 0; var driftV2 = 0; var audited = 0; var missing = 0; var lintV1 = 0; var lintV2 = 0; var pairs = 0; var capped = 0
        outputs.filter { !it.v2 }.forEach { a ->
            val b = outputs.firstOrNull { it.v2 && it.item == a.item && it.task == a.task } ?: return@forEach
            // A pair the token cap cut short is left out, not counted against either version.
            if (a.capped || b.capped) { capped++; return@forEach }
            pairs++
            lintV1 += score.lint(a).values.sum(); lintV2 += score.lint(b).values.sum()
            val keptA = score.kept(items.getValue(a.item), a); val keptB = score.kept(items.getValue(b.item), b)
            keptA.forEach { (k, v) -> if (v && keptB[k] != true) regressions += "${a.item} ${a.task.name.lowercase()} $k" }
            if (a.drift != null && b.drift != null) { driftV1 += a.drift.total; driftV2 += b.drift.total; audited++ }
            else if (a.texts.isNotEmpty() || b.texts.isNotEmpty()) missing++
        }
        return PromptGate(lintV1, lintV2, regressions, driftV1, driftV2, audited, missing, pairs, capped)
    }

    fun markdown(set: EvalSet, outputs: List<EvalOutput>, score: PromptEvalScore, date: String, notes: List<String>): String = buildString {
        val g = gate(set, outputs, score)
        val items = set.items.associateBy { it.id }
        appendLine("# Prompt v2 eval (P11-8b)")
        appendLine()
        appendLine("Run $date on `docs/perf/prompt-eval/eval-set.json` (${set.items.size} transcripts × Recap script, Dubbing and Subtitles translation × v1 / v2, " +
            "each output audited once for meaning drift). Written by `PromptEvalLiveTest` (Live AI test, suite = prompt-eval).")
        appendLine()
        appendLine("## Gate (machine checks)")
        appendLine()
        appendLine("| Check | v1 | v2 | Needed | Result |")
        appendLine("|---|---|---|---|---|")
        appendLine("| Lint findings, all tasks | ${g.lintV1} | ${g.lintV2} | ≥ 50 % fewer (${pct(g.lintFall)} fewer) | ${mark(g.lintPass)} |")
        appendLine("| ID / name / number regressions | — | ${g.regressions.size} | 0 | ${mark(g.regressions.isEmpty())} |")
        appendLine("| Meaning-drift findings (${g.audited} audited pairs, ${g.missingAudits} without a valid audit) | ${g.driftV1} | ${g.driftV2} | v2 ≤ v1 | ${mark(g.driftPass)} |")
        appendLine()
        appendLine("Compared: ${g.pairs} v1 / v2 pairs; ${g.capped} left out because the token cap was reached.")
        appendLine()
        appendLine("**Machine gate ${if (g.passed) "passed" else "failed"}.** `prompts.v2` stays opt-in (Self-test → Preview features): it becomes the default " +
            "only when this gate passes **and** the owner's blind reading (`prompt-v2-reading.md`) prefers v2 or rates it equal with no more \"meaning wrong\" " +
            "marks than v1. Owner reading: **PENDING**.")
        appendLine()
        appendLine("## Lint findings by task and rule")
        appendLine()
        appendLine("| Task | Prompt | Lines | " + LintRule.entries.joinToString(" | ") { it.code } + " | All | Per 100 lines |")
        appendLine("|---|---|---|" + LintRule.entries.joinToString("") { "---|" } + "---|---|")
        outputs.forEach { o ->
            val l = score.lint(o); val n = o.texts.size; val all = l.values.sum()
            appendLine("| ${o.item} ${o.task.name.lowercase()} | ${v(o)} | $n | " + LintRule.entries.joinToString(" | ") { "${l[it] ?: 0}" } +
                " | $all | ${if (n == 0) "—" else fmt(100.0 * all / n)} |")
        }
        appendLine()
        appendLine("## Preservation, length and drift")
        appendLine()
        appendLine("| Task | Prompt | IDs missing | Names missing | Numbers missing | Mean length / target | Over target | Added | Dropped | Changed | Error |")
        appendLine("|---|---|---|---|---|---|---|---|---|---|---|")
        outputs.forEach { o ->
            val k = score.kept(items.getValue(o.item), o).filterValues { !it }.keys
            val r = score.lengthRatios(o)
            appendLine("| ${o.item} ${o.task.name.lowercase()} | ${v(o)} | ${k.count { it.startsWith("id:") }} | ${k.count { it.startsWith("name:") }} | " +
                "${k.count { it.startsWith("number:") }} | ${if (r.isEmpty()) "—" else fmt(r.average())} | ${r.count { it > 1.0 }} | " +
                "${o.drift?.added?.size ?: "—"} | ${o.drift?.dropped?.size ?: "—"} | ${o.drift?.changed?.size ?: "—"} | ${o.error?.take(80) ?: ""} |")
        }
        appendLine()
        appendLine("## Regressions (kept by v1, lost by v2)")
        appendLine()
        if (g.regressions.isEmpty()) appendLine("None.") else g.regressions.forEach { appendLine("- $it") }
        appendLine()
        appendLine("## Drift findings")
        appendLine()
        outputs.filter { (it.drift?.total ?: 0) > 0 }.forEach { o ->
            appendLine("- **${o.item} ${o.task.name.lowercase()} ${v(o)}:** " + listOf("added" to o.drift!!.added, "dropped" to o.drift.dropped, "changed" to o.drift.changed)
                .filter { it.second.isNotEmpty() }.joinToString("; ") { (k, l) -> "$k — " + l.joinToString(" / ") })
        }
        appendLine()
        appendLine("## Notes")
        appendLine()
        notes.forEach { appendLine("- $it") }
    }

    /** One pair of the reading sheet: [a] and [b] are the two versions in a random order; [aIsV2] is in the key only. */
    data class ReadingPair(val n: Int, val title: String, val what: String, val source: String, val a: String, val b: String, val aIsV2: Boolean)

    /**
     * About ten pairs: per transcript one Recap scene (the second) and one Dubbing excerpt (three lines from the third),
     * in a random order, A / B swapped at random ([seed] makes it repeatable). Pairs where a version wrote nothing are left out.
     */
    fun pairs(set: EvalSet, outputs: List<EvalOutput>, seed: Int = 811): List<ReadingPair> {
        val random = Random(seed)
        val raw = set.items.flatMap { item ->
            fun of(task: EvalTask, v2: Boolean) = outputs.firstOrNull { it.item == item.id && it.task == task && it.v2 == v2 }
            listOfNotNull(
                excerpt(item, "Recap narration, scene 2", of(EvalTask.RECAP, false), of(EvalTask.RECAP, true), listOf("s2")),
                excerpt(item, "Dubbing lines l3–l5", of(EvalTask.DUB, false), of(EvalTask.DUB, true), listOf("l3", "l4", "l5")),
            )
        }.shuffled(random)
        return raw.mapIndexed { i, (title, what, src, texts) ->
            val swap = random.nextBoolean()
            ReadingPair(i + 1, title, what, src, if (swap) texts.second else texts.first, if (swap) texts.first else texts.second, aIsV2 = swap)
        }
    }

    private data class Raw(val title: String, val what: String, val source: String, val texts: Pair<String, String>)

    private fun excerpt(item: EvalItem, what: String, v1: EvalOutput?, v2: EvalOutput?, ids: List<String>): Raw? {
        if (v1 == null || v2 == null) return null
        fun text(o: EvalOutput) = ids.mapNotNull { o.texts[it] }.joinToString("\n")
        val a = text(v1); val b = text(v2)
        if (a.isBlank() || b.isBlank()) return null
        val source = v1.units.filter { it.id in ids }.joinToString("\n") { it.source }
        return Raw(item.title, what, source, a to b)
    }

    fun sheet(pairs: List<ReadingPair>): String = buildString {
        appendLine("# Prompt v2 — blind A/B reading sheet (P11-8b)")
        appendLine()
        appendLine("For the owner, 10–15 minutes, reading only. Each pair is the same excerpt written two ways; which one is v1 and which is v2 changes " +
            "at random and is only in `prompt-v2-reading-key.md` — do not open it before you finish.")
        appendLine()
        appendLine("တစ်တွဲချင်းစီမှာ စာနှစ်မျိုး ရှိပါတယ်။ ပိုကောင်းတဲ့ဘက် (A / B) ဒါမှမဟုတ် \"တူတူပဲ\" ကို ရွေးပါ။ အဓိပ္ပာယ် မှားနေတဲ့ဘက် ရှိရင်လည်း အမှတ်အသား လုပ်ပါ။")
        appendLine()
        pairs.forEach { p ->
            appendLine("## Pair ${p.n} — ${p.title} (${p.what})")
            appendLine()
            appendLine("Source (English):")
            appendLine()
            p.source.lines().forEach { appendLine("> $it") }
            appendLine()
            appendLine("**A**")
            appendLine()
            p.a.lines().forEach { appendLine("> $it") }
            appendLine()
            appendLine("**B**")
            appendLine()
            p.b.lines().forEach { appendLine("> $it") }
            appendLine()
            appendLine("Better: ☐ A ☐ B ☐ Same — Meaning wrong: ☐ A ☐ B")
            appendLine()
        }
    }

    fun key(pairs: List<ReadingPair>): String = buildString {
        appendLine("# Prompt v2 reading — key (open only after the sheet is filled in)")
        appendLine()
        appendLine("| Pair | A | B |")
        appendLine("|---|---|---|")
        pairs.forEach { appendLine("| ${it.n} | ${if (it.aIsV2) "v2" else "v1"} | ${if (it.aIsV2) "v1" else "v2"} |") }
        appendLine()
        appendLine("v2 can become the default when the machine gate in `prompt-v2-eval.md` passed, the pairs where v2 is better plus the pairs marked Same " +
            "are at least the pairs where v1 is better, and v2 has no more \"meaning wrong\" marks than v1. Otherwise v1 stays the default.")
    }

    /** Every output as JSON, for the record (`outputs.json`). */
    fun outputsJson(outputs: List<EvalOutput>): String = kotlinx.serialization.json.buildJsonArray {
        outputs.forEach { o ->
            add(kotlinx.serialization.json.buildJsonObject {
                put("item", o.item); put("task", o.task.name.lowercase()); put("prompt", v(o)); o.error?.let { put("error", it) }
                put("texts", kotlinx.serialization.json.buildJsonObject { o.texts.forEach { (k, t) -> put(k, t) } })
                o.drift?.let { d -> put("drift", kotlinx.serialization.json.buildJsonObject {
                    put("added", kotlinx.serialization.json.JsonArray(d.added.map { kotlinx.serialization.json.JsonPrimitive(it) }))
                    put("dropped", kotlinx.serialization.json.JsonArray(d.dropped.map { kotlinx.serialization.json.JsonPrimitive(it) }))
                    put("changed", kotlinx.serialization.json.JsonArray(d.changed.map { kotlinx.serialization.json.JsonPrimitive(it) }))
                }) }
            })
        }
    }.toString()

    private fun v(o: EvalOutput) = if (o.v2) "v2" else "v1"
    private fun mark(ok: Boolean) = if (ok) "✓" else "✗"
    private fun pct(x: Double) = String.format(Locale.ROOT, "%.0f %%", x * 100)
    private fun fmt(x: Double) = String.format(Locale.ROOT, "%.2f", x)
}
