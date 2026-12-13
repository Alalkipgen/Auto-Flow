package io.github.alalkipgen.autoflow.ai.bench

import io.github.alalkipgen.autoflow.core.recap.VoicePace
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * The Voice pace gate's score for one voice. Its lines are cut in two halves at [SPLIT]; each half in turn is one project
 * the pace is learned from ([VoicePace.sample], then the first-sample rule of [VoicePace.update], at the budget rate), and
 * every line of the other half is predicted at that rate and at [VoicePace.DEFAULT]. The voice passes when the median
 * absolute error at its learned rate is smaller than at the default.
 */
object VoicePaceGate {
    /** Lines 1–12 are one half, 13 on the other. */
    const val SPLIT = 12

    /** Line [n]'s syllables (as the app counts what it speaks) and its take's speech without the lead. */
    data class Line(val n: Int, val syllables: Int, val speechMs: Long)

    /** One voice: its learned [rates] (one per half that taught one), the median errors in ms and the lines predicted. */
    data class Verdict(val voice: String, val pace: Double?, val rates: List<Double>, val errorMs: Long?, val defaultErrorMs: Long?, val predicted: Int) {
        val measured: Boolean get() = errorMs != null && defaultErrorMs != null
        val passes: Boolean get() = measured && errorMs!! < defaultErrorMs!!
    }

    /** The take a line of [syllables] is predicted to be at [rate] syllables per second. */
    fun predictMs(syllables: Int, rate: Double): Long = (syllables / rate * 1000).roundToLong()

    fun score(voice: String, lines: List<Line>): Verdict {
        val (first, second) = lines.partition { it.n <= SPLIT }
        val errors = mutableListOf<Long>()
        val defaults = mutableListOf<Long>()
        val rates = mutableListOf<Double>()
        for ((learn, test) in listOf(first to second, second to first)) {
            val sample = VoicePace.sample(learn.map { it.syllables to it.speechMs }) ?: continue
            val rate = VoicePace.budgetRate(VoicePace.update(null, sample))
            rates += rate
            for (l in test.filter { it.syllables > 0 && it.speechMs > 0 }) {
                errors += abs(predictMs(l.syllables, rate) - l.speechMs)
                defaults += abs(predictMs(l.syllables, VoicePace.DEFAULT) - l.speechMs)
            }
        }
        val pace = VoicePace.sample(lines.map { it.syllables to it.speechMs })?.pace
        return Verdict(voice, pace, rates, median(errors), median(defaults), errors.size)
    }

    private fun median(xs: List<Long>): Long? {
        if (xs.isEmpty()) return null
        val s = xs.sorted()
        return if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2 - 1] + s[s.size / 2]) / 2
    }

    /** The report: the verdict line, one row per voice, then each take. */
    fun markdown(verdicts: List<Verdict>, lines: Map<String, List<Line>>, notes: List<String>): String = buildString {
        val measured = verdicts.filter { it.measured }
        val ok = measured.isNotEmpty() && measured.all { it.passes }
        appendLine("# Voice pace — gate run")
        appendLine()
        appendLine("- Gate: ${measured.count { it.passes }}/${measured.size} measured voices predict better at their learned rate than at 4.0; " +
            (if (ok) "PASS" else "FAIL"))
        appendLine()
        appendLine("| Voice | Pace (all lines) | Learned rates | Median error at learned rate | Median error at 4.0 | Lines predicted | Passes |")
        appendLine("|---|---|---|---|---|---|---|")
        for (v in verdicts) {
            appendLine("| ${v.voice} | ${v.pace?.let { "%.2f".format(it) } ?: "—"} | ${v.rates.joinToString(" / ") { "%.1f".format(it) }.ifEmpty { "—" }} | " +
                "${v.errorMs?.let { "${it} ms" } ?: "—"} | ${v.defaultErrorMs?.let { "${it} ms" } ?: "—"} | ${v.predicted} | ${if (!v.measured) "not measured" else if (v.passes) "yes" else "no"} |")
        }
        appendLine()
        for ((voice, ls) in lines) appendLine("- $voice: " + ls.joinToString(" · ") { "${it.n} ${it.syllables}/${"%.1f".format(it.speechMs / 1000.0)}s" })
        if (notes.isNotEmpty()) { appendLine(); notes.forEach { appendLine("- $it") } }
    }
}
