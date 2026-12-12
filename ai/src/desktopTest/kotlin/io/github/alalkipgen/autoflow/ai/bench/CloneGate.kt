package io.github.alalkipgen.autoflow.ai.bench

/**
 * The voice clone gate (`docs/perf/voice-clone.md`), its bars fixed before the run. Says the words right: the clone's
 * mean read-back syllable error on the Voice Bench lines at most the worst Edge voice's + [CER_MARGIN]. Sounds like
 * the reference: the speaker-embedding cosine of its takes to the reference at least the midpoint between the same
 * speaker's real clips and an Edge voice ([Match.bar]). AudioCheck: no more warnings than the Edge voice with more.
 * The 10-minute script on every CPU build. Peak memory decides Android ([ANDROID_RAM_MB]); speed is recorded.
 * Below a bar but within [FLOOR_MARGIN], closer to the reference than Edge and within [FLOOR_FINDINGS] more
 * warnings → the floor (a ⚠ choice); lower → fail.
 */
object CloneGate {
    const val CER_MARGIN = 0.03
    const val FLOOR_MARGIN = 0.06
    const val FLOOR_FINDINGS = 3
    const val ANDROID_RAM_MB = 3072

    /** Cosines to the reference: the takes' mean, the same speaker's real clips', an Edge voice's. */
    data class Match(val take: Double?, val same: Double?, val different: Double?) {
        val bar: Double? get() = if (same != null && different != null) (same + different) / 2 else null
        val pass: Boolean get() = bar.let { b -> take != null && b != null && take >= b - 1e-9 }
        val floor: Boolean get() = take != null && different != null && take > different
    }

    enum class Result { PASS, FLOOR, FAIL }

    data class Verdict(
        val voice: String, val words: TtsGate.Part, val numbers: Double?, val latin: Double?, val findings: Int, val findingsBar: Int,
        val match: Match, val peakRamMb: Int?, val rtf: Double?, val stable: Boolean,
    ) {
        val result: Result get() = when {
            words.pass && findings <= findingsBar && match.pass && stable -> Result.PASS
            words.cer != null && words.bar != null && words.cer <= words.bar - CER_MARGIN + FLOOR_MARGIN + 1e-9 &&
                findings <= findingsBar + FLOOR_FINDINGS && match.floor && stable -> Result.FLOOR
            else -> Result.FAIL
        }
        val android: Boolean get() = peakRamMb != null && peakRamMb <= ANDROID_RAM_MB
    }

    fun verdict(takes: List<TtsTake>, voice: String, edge: List<String>, match: Match, peakRamMb: Int?, rtf: Double?, stable: Boolean): Verdict {
        val bars = edge.map { TtsGate.meanCer(takes, it, TtsGate.VOICE_BENCH) }
        val bar = if (bars.isEmpty() || bars.any { it == null }) null else bars.maxOf { it!! } + CER_MARGIN
        return Verdict(
            voice, TtsGate.Part(TtsGate.meanCer(takes, voice, TtsGate.VOICE_BENCH), bar),
            TtsGate.meanCer(takes, voice, TtsGate.NUMBERS), TtsGate.meanCer(takes, voice, TtsGate.LATIN),
            findings = takes.filter { it.voice == voice }.sumOf { it.findings },
            findingsBar = edge.maxOfOrNull { e -> takes.filter { it.voice == e }.sumOf { it.findings } } ?: 0,
            match = match, peakRamMb = peakRamMb, rtf = rtf, stable = stable,
        )
    }

    /** The gate's verdict: the worst of its reference voices (every one must pass for a choice without ⚠). */
    fun overall(verdicts: List<Verdict>): Result = verdicts.maxOfOrNull { it.result } ?: Result.FAIL

    private fun f3(d: Double?) = d?.let { String.format(java.util.Locale.ROOT, "%.3f", it) } ?: "—"

    /** One line for the run's notes. */
    fun line(v: Verdict): String = "- Clone ${v.voice}: ${v.result} (Voice Bench ${TtsGate.pct(v.words.cer)}, bar ${TtsGate.pct(v.words.bar)}; " +
        "numbers ${TtsGate.pct(v.numbers)}, Latin ${TtsGate.pct(v.latin)}, information; AudioCheck ${v.findings} vs ${v.findingsBar}; " +
        "voice match ${f3(v.match.take)}, bar ${f3(v.match.bar)} (same speaker ${f3(v.match.same)}, Edge ${f3(v.match.different)}); " +
        "peak ${v.peakRamMb ?: "—"} MB (${if (v.android) "fits" else "over"} the Android ${ANDROID_RAM_MB} MB); RTF ${v.rtf ?: "—"}; " +
        "10 min ${if (v.stable) "ok" else "failed"})"
}
