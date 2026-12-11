package io.github.alalkipgen.autoflow.ai.bench

import java.util.Locale

/**
 * One take of the on-device Burmese voice gate (`docs/perf/nara-mini.md`): [voice] saying line [n] at 1.00× — 1–5 the
 * Voice Bench sentences, 6–19 numbers, dates and money, 20–25 Latin names; [cer] Read back's syllable error (null when
 * not read back), [findings] AudioCheck's warnings, [f0] the median pitch in Hz, [rate] syllables a second.
 */
data class TtsTake(val voice: String, val n: Int, val cer: Double?, val findings: Int, val f0: Double?, val rate: Double?)

/** The gate's bars, fixed before the run; [verdict] judges one voice against the Edge voices on the same lines. */
object TtsGate {
    const val CER_MARGIN = 0.02
    const val MIN_F0 = 70.0
    const val MAX_F0 = 350.0
    const val MAX_RTF = 0.5
    const val STABILITY_SEC = 600.0
    val VOICE_BENCH = 1..5
    val NUMBERS = 6..19
    val LATIN = 20..25
    val LINES = 1..25

    /** A part's mean syllable error over its lines (null unless every line was read back) and its bar. */
    data class Part(val cer: Double?, val bar: Double?) {
        val pass: Boolean get() = cer != null && bar != null && cer <= bar + 1e-9
    }

    data class Verdict(
        val voice: String, val voiceBench: Part, val numbers: Part, val latin: Part,
        val findings: Int, val findingsBar: Int, val f0: Boolean, val rate: Double?, val rateRange: ClosedFloatingPointRange<Double>?,
        val rtf: Double?, val stable: Boolean,
    ) {
        val rateOk: Boolean get() = rate != null && rateRange != null && rate in rateRange
        val pass: Boolean get() = voiceBench.pass && numbers.pass && findings <= findingsBar && f0 && rateOk && rtf != null && rtf <= MAX_RTF && stable
    }

    fun meanCer(takes: List<TtsTake>, voice: String, lines: IntRange): Double? {
        val mine = takes.filter { it.voice == voice && it.n in lines }
        if (mine.size != lines.count() || mine.any { it.cer == null }) return null
        return mine.map { it.cer!! }.average()
    }

    private fun meanRate(takes: List<TtsTake>, voice: String): Double? =
        takes.filter { it.voice == voice }.mapNotNull { it.rate }.takeIf { it.isNotEmpty() }?.average()

    /**
     * [voice] against [edge]: each part's bar is the worst Edge voice's mean + [CER_MARGIN]; no more AudioCheck warnings
     * than the Edge voice with more; every take's pitch measured within [MIN_F0]…[MAX_F0]; its mean pace between the
     * slowest Edge voice slowed to [VoiceBenchReport.MAX_VIDEO_SLOW] and the fastest sped up to
     * [VoiceBenchReport.MAX_VOICE_SPEED]; [rtf] at most [MAX_RTF]; [stable] the 10-minute script.
     */
    fun verdict(takes: List<TtsTake>, voice: String, edge: List<String>, rtf: Double?, stable: Boolean): Verdict {
        fun part(lines: IntRange): Part {
            val bars = edge.map { meanCer(takes, it, lines) }
            return Part(meanCer(takes, voice, lines), if (bars.isEmpty() || bars.any { it == null }) null else bars.maxOf { it!! } + CER_MARGIN)
        }
        val mine = takes.filter { it.voice == voice }
        val rates = edge.mapNotNull { meanRate(takes, it) }
        return Verdict(
            voice, part(VOICE_BENCH), part(NUMBERS), part(LATIN),
            findings = mine.sumOf { it.findings },
            findingsBar = edge.maxOfOrNull { e -> takes.filter { it.voice == e }.sumOf { it.findings } } ?: 0,
            f0 = mine.size == LINES.count() && mine.all { it.f0 != null && it.f0 in MIN_F0..MAX_F0 },
            rate = meanRate(takes, voice),
            rateRange = if (rates.size == edge.size && rates.isNotEmpty()) rates.min() * VoiceBenchReport.MAX_VIDEO_SLOW..rates.max() * VoiceBenchReport.MAX_VOICE_SPEED else null,
            rtf = rtf, stable = stable,
        )
    }

    fun pct(d: Double?) = d?.let { String.format(Locale.ROOT, "%.1f %%", it * 100) } ?: "—"

    /** One line for the run's notes. */
    fun line(v: Verdict): String = buildString {
        append("- Nara Mini ${v.voice}: ${if (v.pass) "PASS" else "FAIL"} (Voice Bench ${pct(v.voiceBench.cer)}, bar ${pct(v.voiceBench.bar)}; ")
        append("numbers ${pct(v.numbers.cer)}, bar ${pct(v.numbers.bar)}; Latin ${pct(v.latin.cer)}, bar ${pct(v.latin.bar)}, information; ")
        append("AudioCheck ${v.findings} vs ${v.findingsBar}; pitch ${if (v.f0) "ok" else "out"}; pace ${if (v.rateOk) "ok" else "out"}; ")
        append("RTF ${v.rtf ?: "—"}; 10 min ${if (v.stable) "ok" else "failed"})")
    }
}
