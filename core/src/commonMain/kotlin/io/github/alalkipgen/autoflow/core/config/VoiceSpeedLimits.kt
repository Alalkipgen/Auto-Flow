package io.github.alalkipgen.autoflow.core.config

/**
 * Voice speed limits: how far each voice the Voice Bench measured may be sped up to fit its time, by short voice
 * name (`Kore`; an Edge id such as `my-MM-ThihaNeural` reads as `Thiha`). Any other voice gets the tool's own
 * `maxVoiceSpeed`. Dubbing (`DubRules.speedLimit`) and Smart Fit (`SmartFitConfig.limitFor`) both ask [limitFor].
 */
object VoiceSpeedLimits {
    /** The shipped `voiceSpeedLimits` of `config/tools.json` (docs/perf/voice-bench.md). */
    val SHIPPED: Map<String, Double> = mapOf("Kore" to 1.05, "Puck" to 1.05, "Thiha" to 1.05, "Nilar" to 1.15, "Charon" to 1.0)

    /** `my-MM-ThihaNeural` → `Thiha`; a Gemini name stays as it is. */
    fun shortName(voice: String): String = voice.substringAfterLast('-').removeSuffix("Neural")

    /** [voice]'s limit in [limits], else [fallback] (an unmeasured voice, a recorded voice, none). */
    fun limitFor(limits: Map<String, Double>, voice: String?, fallback: Double): Double =
        voice?.let { limits[it] ?: limits[shortName(it)] } ?: fallback
}
