package io.github.alalkipgen.autoflow.core.recap

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Smart Fit: how to handle a block where `take + 0.4 s > block length`.
 * The choices are shown in order; the owner picks one per block. Saved in `recap.fit`.
 * Default = EXTEND (the movie clip runs on under the voice).
 */
@Serializable
@SerialName("FitChoice")
enum class FitChoice {
    /** Movie clip runs on past the cut point. */
    @SerialName("EXTEND") EXTEND,

    /** No longer offered (it was the same as [EXTEND]); kept so older files open, and read as [EXTEND]. */
    @SerialName("NEXT_RANGE") NEXT_RANGE,

    /** Speed up the voice (atempo, ≤ maxVoiceSpeed). */
    @SerialName("SPEED") SPEED,

    /** Slow down the picture (setpts, ≥ maxVideoSlow). */
    @SerialName("SLOW_VIDEO") SLOW_VIDEO,

    /** Hold the block's last movie frame under the rest of the voice; the movie's own sound fades out. */
    @SerialName("FREEZE") FREEZE,
}

/**
 * Smart Fit limits — the `smartFit` section of `config/tools.json`, read via `ToolsConfig`. The
 * values are the Voice Bench's: no voice speed-up passed its rule (1.0 = "Speed up voice" is not
 * offered), the picture may slow to 0.8×. [silenceGapMs] is the pause Smart Fit leaves between voice parts.
 */
@Serializable
data class SmartFitConfig(
    val maxVoiceSpeed: Float = 1.0f,
    val maxVideoSlow: Float = 0.8f,
    val silenceGapMs: Int = 350,
) {
    /** "Speed up voice" can do something only above 1.0×. */
    val canSpeedUp: Boolean get() = maxVoiceSpeed > 1.0f
}
