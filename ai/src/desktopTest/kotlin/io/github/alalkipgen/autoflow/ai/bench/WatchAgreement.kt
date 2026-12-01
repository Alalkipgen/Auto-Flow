package io.github.alalkipgen.autoflow.ai.bench

import io.github.alalkipgen.autoflow.core.watch.Beat
import kotlin.random.Random

/**
 * P13-0b T4b: how far two ledgers agree, by the definitions fixed before the run (`docs/perf/watch-bench.md`, "P13-0b
 * criteria"): F / F4 = the share of the baseline's beats (all / importance 4–5) an Arm A beat matches — two 1 fps runs,
 * the noise floor; R / R4 = the share of Arm A's beats an Arm B beat matches. Also a blind file for the owner's reading.
 */
object WatchAgreement {
    /** Two beats of different ledgers match when they overlap in time by ≥ 50 % of the shorter one (type aside). */
    fun matches(a: Beat, b: Beat): Boolean {
        val overlap = minOf(a.endMs, b.endMs) - maxOf(a.startMs, b.startMs)
        val shorter = minOf(a.endMs - a.startMs, b.endMs - b.startMs)
        return shorter > 0 && overlap > 0 && overlap * 2 >= shorter
    }

    data class Share(val matched: Int, val of: Int) {
        override fun toString(): String = if (of == 0) "– (0 / 0)" else "${matched * 100 / of} % ($matched / $of)"
    }

    /** Of [reference]: the share [other] matches, the same for importance 4–5 ([important]), and the beats it does not match. */
    class Agreement(val all: Share, val important: Share, val unmatched: List<Beat>)

    fun agreement(reference: List<Beat>, other: List<Beat>): Agreement {
        val (hit, missed) = reference.partition { r -> other.any { matches(r, it) } }
        return Agreement(Share(hit.size, reference.size), Share(hit.count { it.importance >= 4 }, reference.count { it.importance >= 4 }), missed)
    }

    /** The report's section: F / F4 when [baseline] and Arm A are there, R / R4 and Arm A's unmatched beats when both arms are. */
    fun markdown(baseline: List<Beat>?, a: List<Beat>?, b: List<Beat>?): String = buildString {
        if (a == null || (baseline == null && b == null)) return@buildString
        appendLine("## Agreement").appendLine()
        appendLine("Two beats match when they overlap by ≥ 50 % of the shorter one.").appendLine()
        appendLine("| Measure | Value |")
        appendLine("|---|---|")
        val f = baseline?.let { agreement(it, a) }
        f?.let {
            appendLine("| F — baseline beats an Arm A beat matches (noise floor) | ${it.all} |")
            appendLine("| F4 — the same, importance 4–5 | ${it.important} |")
        }
        val r = b?.let { agreement(a, it) }
        r?.let {
            appendLine("| R — Arm A beats an Arm B beat matches | ${it.all} |")
            appendLine("| R4 — the same, importance 4–5 | ${it.important} |")
        }
        appendLine()
        if (f != null && f.all.of > 0 && f.all.matched * 100 < 70 * f.all.of) {
            appendLine("F is under 70 %: two 1 fps runs already disagree too much for R to judge the effect of fps; judge with coverage, VISUAL and the list below, and the owner's blind read.").appendLine()
        }
        r?.let {
            appendLine("### Arm A beats no Arm B beat matches (${it.unmatched.size})").appendLine()
            appendLine("| Time | Type | Imp. | Seen (Burmese) |")
            appendLine("|---|---|---|---|")
            it.unmatched.forEach { u -> appendLine("| ${WatchBench.clock(u.startMs)}–${WatchBench.clock(u.endMs)} | ${u.type} | ${u.importance} | ${cell(u.visualMy)} |") }
            appendLine()
        }
    }

    /**
     * The blind A/B reading: the two ledgers as X and Y in an order drawn by [random], nothing in them saying which arm or
     * fps; the key in a separate text. Returns (blind file, key file).
     */
    fun blind(a: Pair<String, List<Beat>>, b: Pair<String, List<Beat>>, random: Random): Pair<String, String> {
        val aFirst = random.nextBoolean()
        val (x, y) = if (aFirst) a.second to b.second else b.second to a.second
        val text = buildString {
            appendLine("# Blind reading — two beat ledgers of the same film").appendLine()
            appendLine("Read both and say which retells the story better, or that they are the same. The key is in a separate file; open it after.").appendLine()
            listOf("X" to x, "Y" to y).forEach { (name, ledger) ->
                appendLine("## Ledger $name").appendLine()
                appendLine("| Time | Type | Imp. | Seen (Burmese) | Said |")
                appendLine("|---|---|---|---|---|")
                ledger.forEach { u -> appendLine("| ${WatchBench.clock(u.startMs)}–${WatchBench.clock(u.endMs)} | ${u.type} | ${u.importance} | ${cell(u.visualMy)} | ${cell(u.dialogue)} |") }
                appendLine()
            }
        }
        val key = if (aFirst) "X = ${a.first}\nY = ${b.first}\n" else "X = ${b.first}\nY = ${a.first}\n"
        return text to key
    }

    private fun cell(s: String) = s.replace('|', '/').replace('\n', ' ').take(160)
}
