package io.github.alalkipgen.autoflow.ai.bench

import java.util.Locale

/** One bench take: [voice] speaking sentence [sentence] (1-based) sped up to [speed]; [cer] null = not read back. */
data class BenchTake(val voice: String, val sentence: Int, val speed: Double, val seconds: Double, val cer: Double?, val findings: List<String>)

/** What P11-4b writes into config (next-level §6.6); [maxSpeedByVoice] shows where each voice stopped. */
data class BenchDecision(
    val defaultVoice: String,
    val cerAt1: Map<String, Double>,
    val maxSpeedByVoice: Map<String, Double>,
    val maxVoiceSpeed: Double,
    val maxVideoSlow: Double = VoiceBenchReport.MAX_VIDEO_SLOW,
)

/** The §6.6 decision rule and the report (`voice-bench.md` table + CSV). Pure, so normal CI tests it with made-up takes. */
object VoiceBenchReport {
    val SPEEDS = listOf(1.00, 1.05, 1.10, 1.15, 1.20, 1.25)
    const val CER_MARGIN = 0.02
    const val MAX_VOICE_SPEED = 1.25
    const val MAX_VIDEO_SLOW = 0.8
    private const val EPS = 1e-9

    /** Mean CER of [voice] at [speed]; null when a take is missing its read-back or there is none. */
    private fun meanCer(takes: List<BenchTake>, voice: String, speed: Double): Double? {
        val at = takes.filter { it.voice == voice && same(it.speed, speed) }
        return if (at.isEmpty() || at.any { it.cer == null }) null else at.mapNotNull { it.cer }.average()
    }

    private fun same(a: Double, b: Double) = kotlin.math.abs(a - b) < 1e-6

    /**
     * Default voice = the lowest mean CER at 1.00× (a tie keeps [current]). A voice's max speed = the highest speed
     * reached step by step while its mean CER stays ≤ CER(1.00×) + 0.02 and no take gets a finding it did not have at
     * 1.00× (the first failing step stops it — the safe reading). [BenchDecision.maxVoiceSpeed] = the lowest of the
     * voices' max speeds (Smart Fit speeds up any voice), capped at 1.25×. Null when no voice was fully read back at 1.00×.
     */
    fun decide(takes: List<BenchTake>, current: String): BenchDecision? {
        val voices = takes.map { it.voice }.distinct()
        val at1 = voices.mapNotNull { v -> meanCer(takes, v, 1.0)?.let { v to it } }.toMap()
        if (at1.isEmpty()) return null
        val best = at1.values.min()
        val tied = at1.filterValues { it <= best + EPS }.keys
        val default = if (current in tied) current else tied.first()
        val maxBy = at1.mapValues { (v, base) -> maxSpeed(takes, v, base) }
        return BenchDecision(default, at1, maxBy, maxBy.values.min().coerceAtMost(MAX_VOICE_SPEED))
    }

    private fun maxSpeed(takes: List<BenchTake>, voice: String, base: Double): Double {
        val baseFindings = takes.filter { it.voice == voice && same(it.speed, 1.0) }.associate { it.sentence to it.findings.toSet() }
        var max = 1.0
        for (s in SPEEDS.drop(1)) {
            val at = takes.filter { it.voice == voice && same(it.speed, s) }
            val cer = meanCer(takes, voice, s) ?: break
            val newFinding = at.any { t -> (t.findings.toSet() - baseFindings[t.sentence].orEmpty()).isNotEmpty() }
            if (at.size < baseFindings.size || cer > base + CER_MARGIN + EPS || newFinding) break
            max = s
        }
        return max
    }

    fun csv(takes: List<BenchTake>): String = buildString {
        appendLine("voice,sentence,speed,seconds,cer,findings")
        takes.forEach { t -> appendLine("${t.voice},${t.sentence},${f2(t.speed)},${f2(t.seconds)},${t.cer?.let(::f3) ?: ""},${t.findings.joinToString(" ")}") }
    }

    /** `docs/perf/voice-bench.md`: voice × speed (mean CER, takes with findings), the decision, and [notes]. */
    fun markdown(takes: List<BenchTake>, decision: BenchDecision?, current: String, date: String, notes: List<String>): String = buildString {
        appendLine("# Voice Bench — $date")
        appendLine()
        appendLine("Next-level §6.6 (P11-4). Mean read-back CER per voice and speed (lower is better); ⚠ n = takes with AudioCheck findings. Waveforms: `voice-bench/<voice>.png` (rows = sentences, columns = speeds).")
        appendLine()
        appendLine("| Voice | " + SPEEDS.joinToString(" | ") { "${f2(it)}×" } + " |")
        appendLine("|---|" + SPEEDS.joinToString("") { "---|" })
        takes.map { it.voice }.distinct().forEach { v ->
            val cells = SPEEDS.map { s ->
                val at = takes.filter { it.voice == v && same(it.speed, s) }
                val cer = meanCer(takes, v, s)?.let { f3(it) } ?: "—"
                val warn = at.count { it.findings.isNotEmpty() }
                if (warn > 0) "$cer ⚠ $warn" else cer
            }
            appendLine("| $v | " + cells.joinToString(" | ") + " |")
        }
        appendLine()
        if (decision == null) {
            appendLine("**No decision:** no voice was read back at 1.00×; today's values stay (Smart Fit 1.0 / 1.0, Dubbing 1.0, voice $current).")
        } else {
            appendLine("**Decision rule (§6.6):** default Burmese voice = **${decision.defaultVoice}** (current: $current); " +
                "maxVoiceSpeed = **${f2(decision.maxVoiceSpeed)}×** (per voice: " +
                decision.maxSpeedByVoice.entries.joinToString(", ") { "${it.key} ${f2(it.value)}×" } + "); maxVideoSlow = **${decision.maxVideoSlow}**.")
        }
        if (notes.isNotEmpty()) { appendLine(); notes.forEach { appendLine("- $it") } }
    }

    private fun f2(d: Double) = String.format(Locale.ROOT, "%.2f", d)
    private fun f3(d: Double) = String.format(Locale.ROOT, "%.3f", d)
}
