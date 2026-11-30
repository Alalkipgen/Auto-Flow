package io.github.alalkipgen.autoflow.core.audio

import io.github.alalkipgen.autoflow.core.config.AudioCheckConfig
import io.github.alalkipgen.autoflow.core.recap.RecapFit
import io.github.alalkipgen.autoflow.core.text.BurmeseSyllables
import kotlinx.serialization.Serializable

/**
 * What AudioCheck measured in one audio file (P11-2a, next-level §6.4), in seconds, LUFS, dBTP and LU. Silences come
 * from `silencedetect`, loudness from `loudnorm` pass 1, clipping and the last frame from a PCM scan ([PcmScanner]).
 * [syllables] = the intended speech text's syllables ([AudioCheck.syllables]); [slotSec] = its clip or line length.
 */
@Serializable
data class AudioMetrics(
    val durationSec: Double,
    val leadSec: Double = 0.0,
    val tailSec: Double = 0.0,
    val longestPauseSec: Double = 0.0,
    /** Every silence together, the lead and the tail included. */
    val silenceSec: Double = 0.0,
    val lufs: Double? = null,
    val truePeakDb: Double? = null,
    val lra: Double? = null,
    val clippedRuns: Int = 0,
    /** The last frame still has signal (with a short tail: the end may be cut off). */
    val endsInSignal: Boolean = false,
    val syllables: Int? = null,
    val slotSec: Double? = null,
) {
    val speechSec: Double get() = (durationSec - silenceSec).coerceAtLeast(0.0)

    /** Syllables per second of speech, or null without a text or speech. */
    val rate: Double? get() = syllables?.takeIf { it > 0 && speechSec > 0.05 }?.let { it / speechSec }
}

enum class AudioFindingKind { QUIETER, LOUDER, PEAK, CLIPPING, LONG_PAUSE, LEAD, TAIL, CUT_OFF, FAST, SLOW, NO_FIT }

/** One finding; [value] = the number it is about (LU difference, dBTP, runs, seconds, syllables / s, seconds over). */
@Serializable
data class AudioFinding(val kind: AudioFindingKind, val value: Double? = null)

/** A take or dub line (speech rules), or an export / voice mix (loudness against the target, peaks, clipping). */
enum class AudioSubject { SPEECH, MIX }

/** One file's check, cached by its artifact hash under the project's `.cache/audio-check/` (derived, recomputable). */
@Serializable
data class AudioCheckResult(val hash: String, val metrics: AudioMetrics, val findings: List<AudioFinding>, val schemaVersion: Int = 1)

/** The §6.4 rules: pure, the same on every platform; thresholds from `config/audio-check.json`. */
object AudioCheck {
    /**
     * Findings for [m]. [medianLufs] = the project's median take (QUIETER / LOUDER for speech; none without it);
     * a [AudioSubject.MIX] is compared with [targetLufs] instead and gets no speech rules.
     */
    fun findings(m: AudioMetrics, c: AudioCheckConfig = AudioCheckConfig(), subject: AudioSubject = AudioSubject.SPEECH,
        medianLufs: Double? = null, targetLufs: Double = DEFAULT_TARGET_LUFS): List<AudioFinding> = buildList {
        val (reference, margin) = if (subject == AudioSubject.MIX) targetLufs to c.exportLu else medianLufs to c.takeLu
        if (m.lufs != null && reference != null) {
            val diff = m.lufs - reference
            if (diff < -margin) add(AudioFinding(AudioFindingKind.QUIETER, round1(-diff)))
            if (diff > margin) add(AudioFinding(AudioFindingKind.LOUDER, round1(diff)))
        }
        m.truePeakDb?.takeIf { it > c.maxTruePeakDb }?.let { add(AudioFinding(AudioFindingKind.PEAK, round1(it))) }
        if (m.clippedRuns >= c.minClippedRuns) add(AudioFinding(AudioFindingKind.CLIPPING, m.clippedRuns.toDouble()))
        if (subject == AudioSubject.MIX) return@buildList
        if (m.longestPauseSec > c.maxPauseSec) add(AudioFinding(AudioFindingKind.LONG_PAUSE, round1(m.longestPauseSec)))
        if (m.leadSec > c.maxLeadSec) add(AudioFinding(AudioFindingKind.LEAD, round1(m.leadSec)))
        if (m.tailSec > c.maxTailSec) add(AudioFinding(AudioFindingKind.TAIL, round1(m.tailSec)))
        val rate = m.rate
        if ((m.endsInSignal && m.tailSec < c.minTailSec) || (rate != null && rate > c.cutOffRate)) add(AudioFinding(AudioFindingKind.CUT_OFF, rate?.let(::round1)))
        if (rate != null && rate > c.maxRate) add(AudioFinding(AudioFindingKind.FAST, round1(rate)))
        if (rate != null && rate < c.minRate) add(AudioFinding(AudioFindingKind.SLOW, round1(rate)))
        m.slotSec?.let { slot -> (m.durationSec + RecapFit.TAIL_MS / 1000.0 - slot).takeIf { it > 0.0005 }?.let { add(AudioFinding(AudioFindingKind.NO_FIT, round1(it))) } }
    }

    /** The middle value (mean of the two middle ones), or null for none. */
    fun median(values: List<Double>): Double? {
        if (values.isEmpty()) return null
        val s = values.sorted()
        return if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2 - 1] + s[s.size / 2]) / 2
    }

    /** Burmese syllables ([BurmeseSyllables.startsAt]) plus Latin words and digit runs — what a voice says. */
    fun syllables(text: String): Int {
        var n = 0
        var inWord = false
        for (i in text.indices) {
            val c = text[i]
            val latin = c in 'A'..'Z' || c in 'a'..'z' || c in '0'..'9' || c in '\u1040'..'\u1049'
            if (BurmeseSyllables.startsAt(text, i)) n++
            if (latin && !inWord) n++
            inWord = latin
        }
        return n
    }

    const val DEFAULT_TARGET_LUFS = -14.0

    private fun round1(v: Double): Double = kotlin.math.round(v * 10) / 10
}
