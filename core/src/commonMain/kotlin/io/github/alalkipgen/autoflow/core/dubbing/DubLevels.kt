package io.github.alalkipgen.autoflow.core.dubbing

import io.github.alalkipgen.autoflow.core.recap.VoiceLock
import kotlin.math.log10
import kotlin.math.round

/** One mixed line's take (P12-6): who says it ([voice]), its integrated loudness [lufs] and sample [peak] (0–1); null = not measured. */
data class DubLevel(val id: String, val voice: VoiceLock, val lufs: Double?, val peak: Double? = null)

/**
 * Even levels when a dub has several voices (P12-6, D-170): each voice's lines are moved by one gain so its median
 * loudness meets the reference voice's median (the project voice when it speaks, else the voice with the most lines),
 * at most ±[MAX_GAIN_DB] and never so far up that the voice's loudest take would clip ([HEADROOM_DB] kept). Gains under
 * [MIN_GAIN_DB] are left out. One voice (or fewer than two measured) = no gains: the mix is exactly as before.
 */
object DubLevels {
    const val MAX_GAIN_DB = 12.0
    const val MIN_GAIN_DB = 0.5
    const val HEADROOM_DB = 1.0

    /** Line id → gain in dB, only for the lines that move. */
    fun gains(lines: List<DubLevel>, reference: VoiceLock?): Map<String, Double> {
        val byVoice = lines.groupBy { it.voice }
        val medians = byVoice.mapValues { (_, l) -> median(l.mapNotNull { it.lufs }) }.filterValues { it != null }.mapValues { it.value!! }
        if (byVoice.size < 2 || medians.size < 2) return emptyMap()
        val ref = reference?.takeIf { it in medians } ?: medians.keys.maxBy { v -> byVoice.getValue(v).size }
        val target = medians.getValue(ref)
        val gain = medians.mapValues { (v, m) ->
            val peak = byVoice.getValue(v).mapNotNull { it.peak }.maxOrNull()?.takeIf { it > 0 }
            val up = peak?.let { -20 * log10(it) - HEADROOM_DB }?.coerceAtLeast(0.0) ?: MAX_GAIN_DB
            round((target - m).coerceIn(-MAX_GAIN_DB, minOf(MAX_GAIN_DB, up)) * 10) / 10
        }.filterValues { kotlin.math.abs(it) >= MIN_GAIN_DB }
        return lines.mapNotNull { l -> gain[l.voice]?.let { l.id to it } }.toMap()
    }

    fun median(values: List<Double>): Double? {
        if (values.isEmpty()) return null
        val s = values.sorted()
        return if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2 - 1] + s[s.size / 2]) / 2
    }
}
