package io.github.alalkipgen.autoflow.core.config

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * `config/audio-check.json` (P11-2a, next-level §6.4): AudioCheck thresholds. Starting values are hypotheses the
 * Voice Bench calibrates (P11-4b); the app falls back to these defaults when the file is missing or cannot be read.
 */
@Serializable
data class AudioCheckConfig(
    val schemaVersion: Int = SCHEMA_VERSION,
    /** QUIETER / LOUDER: a take differs more than this from the project's median take (LU). */
    val takeLu: Double = 3.0,
    /** QUIETER / LOUDER: an export or mix outside its loudness target ± this (LU). */
    val exportLu: Double = 1.0,
    /** PEAK: true peak above this (dBTP). */
    val maxTruePeakDb: Double = -1.0,
    /** CLIPPING: at least this many clipped runs (≥ 3 samples at |x| ≥ 0.999). */
    val minClippedRuns: Int = 1,
    /** LONG_PAUSE: an inner pause longer than this (s). */
    val maxPauseSec: Double = 1.2,
    /** LEAD / TAIL: leading or trailing silence longer than this (s). */
    val maxLeadSec: Double = 0.6,
    val maxTailSec: Double = 1.0,
    /** CUT_OFF: trailing silence shorter than this with signal in the last frame (s) … */
    val minTailSec: Double = 0.06,
    /** … or a speech rate above this (syllables / s): words are probably missing. */
    val cutOffRate: Double = 9.0,
    /** FAST / SLOW: speech rate outside this range (syllables / s). */
    val minRate: Double = 2.0,
    val maxRate: Double = 7.0,
    /** The silence threshold (dBFS) and the shortest pause measured (ms). */
    val silenceDb: Int = -40,
    val minPauseMs: Long = 50,
) {
    companion object {
        const val SCHEMA_VERSION = 1
        private val json = Json { ignoreUnknownKeys = true; isLenient = true }

        /** The shipped text, or the defaults when it is missing or cannot be read. */
        fun parse(text: String?): AudioCheckConfig =
            if (text.isNullOrBlank()) AudioCheckConfig()
            else try {
                json.decodeFromString(serializer(), text)
            } catch (e: IllegalArgumentException) { // includes SerializationException
                AudioCheckConfig()
            }
    }
}
