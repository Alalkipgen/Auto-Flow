package io.github.alalkipgen.autoflow.ai.bench

import io.github.alalkipgen.autoflow.core.quality.ReadBackFinding
import io.github.alalkipgen.autoflow.core.quality.ReadBackPick
import java.util.Locale

/**
 * G-RB (spec `v1-final-plan.md` §7, C-2, D-196): smart read-back catches ≥ 95 % of the bad takes that reading every
 * line finds, on a seeded set (`docs/perf/read-back/lines.tsv`). A take is bad when reading every line finds it DIFF or
 * BAD; it is caught when the smart pick sends it and that reading finds it DIFF or BAD too.
 */
object ReadBackGate {
    const val PASS_PERCENT = 95

    /** One line of the set: what the take should say, and what its voice was given ([spoken] ≠ [text] = a seed). */
    data class Line(val n: Int, val voice: String, val text: String, val spoken: String) {
        val seeded: Boolean get() = spoken != text
    }

    /** A take of [line]: why the pick sends it (null = not sent), and what each reading found (null = no reading). */
    data class Take(val line: Line, val why: ReadBackPick.Why?, val all: ReadBackFinding?, val smart: ReadBackFinding?,
        val allCer: Double? = null, val smartCer: Double? = null) {
        val bad: Boolean get() = all != null && all != ReadBackFinding.SAME
        val caught: Boolean get() = bad && why != null && smart != null && smart != ReadBackFinding.SAME
    }

    data class Score(val takes: Int, val picked: Int, val bad: Int, val caught: Int, val seededBad: Int, val seededCaught: Int,
        val naturalBad: Int, val naturalCaught: Int) {
        val pass: Boolean get() = bad > 0 && caught * 100 >= PASS_PERCENT * bad
    }

    fun parse(tsv: String): List<Line> = tsv.lines().filter { it.isNotBlank() && !it.startsWith("#") }.map { l ->
        val c = l.split('\t')
        Line(c[0].trim().toInt(), c[1].trim(), c[2].trim(), c.getOrNull(3)?.trim()?.ifEmpty { null } ?: c[2].trim())
    }

    fun score(takes: List<Take>): Score = Score(takes.size, takes.count { it.why != null }, takes.count { it.bad }, takes.count { it.caught },
        takes.count { it.bad && it.line.seeded }, takes.count { it.caught && it.line.seeded },
        takes.count { it.bad && !it.line.seeded }, takes.count { it.caught && !it.line.seeded })

    fun markdown(takes: List<Take>, allTokens: Long, smartTokens: Long, allRequests: Int, smartRequests: Int, batch: Int, date: String,
        notes: List<String>): String = buildString {
        val s = score(takes)
        fun pct(a: Int, b: Int) = if (b == 0) "—" else "${a * 100 / b} %"
        fun cer(v: Double?) = v?.let { String.format(Locale.ROOT, "%.3f", it) } ?: "—"
        append("# Read-back gate (G-RB) — ").append(date).append("\n\n")
        append("C-2 (D-196). Every line read back (10 clips a request) against the smart pick (every Gemini voice take, lines with numbers, names or ")
        append("long text, and a sample; ").append(batch).append(" clips a request) on the seeded set `docs/perf/read-back/lines.tsv`.\n\n")
        append("| | Takes | Sent | Bad (every line) | Caught (smart) | Requests | Tokens |\n|---|---|---|---|---|---|---|\n")
        append("| Every line | ").append(s.takes).append(" | ").append(s.takes).append(" | ").append(s.bad).append(" | — | ").append(allRequests).append(" | ").append(allTokens).append(" |\n")
        append("| Smart | ").append(s.takes).append(" | ").append(s.picked).append(" | — | ").append(s.caught).append(" (").append(pct(s.caught, s.bad)).append(") | ")
            .append(smartRequests).append(" | ").append(smartTokens).append(" |\n\n")
        append("Seeded bad takes caught: ").append(s.seededCaught).append(" / ").append(s.seededBad).append("; natural bad takes caught: ")
            .append(s.naturalCaught).append(" / ").append(s.naturalBad).append(".\n\n")
        append("**G-RB: ").append(if (s.pass) "PASS" else "FAIL").append("** — smart catches ").append(pct(s.caught, s.bad))
            .append(" of the bad takes (≥ ").append(PASS_PERCENT).append(" % to pass); tokens ").append(pct(smartTokens.toInt(), allTokens.toInt())).append(" of reading every line.\n\n")
        append("| # | Voice | Seed | Pick | Every line | Smart | CER (every / smart) |\n|---|---|---|---|---|---|---|\n")
        takes.forEach { t ->
            append("| ").append(t.line.n).append(" | ").append(t.line.voice).append(" | ").append(if (t.line.seeded) "yes" else "").append(" | ")
                .append(t.why?.name?.lowercase() ?: "").append(" | ").append(t.all?.name ?: "—").append(" | ").append(t.smart?.name ?: "").append(" | ")
                .append(cer(t.allCer)).append(" / ").append(cer(t.smartCer)).append(" |\n")
        }
        if (notes.isNotEmpty()) append('\n').append(notes.joinToString("\n") { "- $it" }).append('\n')
    }
}
