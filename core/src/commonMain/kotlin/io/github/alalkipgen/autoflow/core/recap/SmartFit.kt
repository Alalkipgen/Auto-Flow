package io.github.alalkipgen.autoflow.core.recap

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Smart Fit: how to handle a block whose take is longer than its budget (`RecapFit.budgetMs`: the scene less the
 * lead and the tail). The choices are shown in order; the owner picks one per block. Saved in `recap.fit`.
 * With none saved: EXTEND (the movie clip runs on under the voice), or the recommendation (`recap.fitDefaults`).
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
 * What a block with no saved Smart Fit choice uses: [EXTEND] (projects made before Recommended fit, so they never
 * change by themselves) or [RECOMMENDED] (new projects: `RecapFit.recommend`). Saved in `recap.fitDefaults`.
 */
@Serializable
@SerialName("FitDefaults")
enum class FitDefaults {
    @SerialName("EXTEND") EXTEND,
    @SerialName("RECOMMENDED") RECOMMENDED,
}

/**
 * Smart Fit limits — the `smartFit` section of `config/tools.json`, read via `ToolsConfig`. The
 * values are the Voice Bench's: [maxVoiceSpeed] is the speed-up of a voice it did not measure (1.0 = none), the
 * measured voices have their own limits ([voiceSpeedLimits], the file's top-level `voiceSpeedLimits`), the picture
 * may slow to 0.8×. [silenceGapMs] is the pause Smart Fit leaves between voice parts; [recommend] the thresholds of
 * Recommended fit.
 */
@Serializable
data class SmartFitConfig(
    val maxVoiceSpeed: Float = 1.0f,
    val maxVideoSlow: Float = 0.8f,
    val silenceGapMs: Int = 350,
    val recommend: Recommend = Recommend(),
    @kotlinx.serialization.Transient
    val voiceSpeedLimits: Map<String, Double> = io.github.alalkipgen.autoflow.core.config.VoiceSpeedLimits.SHIPPED,
) {
    /** How far a take spoken by [voice] may be sped up: its voice speed limit, else [maxVoiceSpeed]. */
    fun limitFor(voice: String?): Float =
        io.github.alalkipgen.autoflow.core.config.VoiceSpeedLimits.limitFor(voiceSpeedLimits, voice, maxVoiceSpeed.toDouble()).toFloat()

    /** "Speed up voice" can do something for [voice] only above 1.0×. */
    fun canSpeedUp(voice: String?): Boolean = limitFor(voice) > 1.0f

    /**
     * Recommended fit thresholds: Slow video while the picture needs to slow no further than [minVideoSlow],
     * Freeze frame while the voice runs past its budget by at most [maxFreezeMs].
     */
    @Serializable
    data class Recommend(val minVideoSlow: Float = 0.8f, val maxFreezeMs: Long = 1_500)
}
