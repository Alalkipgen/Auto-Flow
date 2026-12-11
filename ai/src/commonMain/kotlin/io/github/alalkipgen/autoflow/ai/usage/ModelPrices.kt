package io.github.alalkipgen.autoflow.ai.usage

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Paid-tier US dollars per 1 M tokens of one model: [input] for the prompt, [output] for the answer (thinking included;
 * a voice model's audio).
 */
@Serializable
@SerialName("PriceRate")
data class PriceRate(val input: Double = 0.0, val output: Double = 0.0) {
    fun usd(inputTokens: Double, outputTokens: Double): Double = (inputTokens * input + outputTokens * output) / 1_000_000
}

/**
 * `config/models.json` `prices`: the published rates by model, [asOf] a date, from [source]. Hints for the cost range
 * shown before a run, never a bill.
 */
@Serializable
@SerialName("ModelPrices")
data class ModelPrices(val asOf: String = "", val source: String = "", val usdPerMillion: Map<String, PriceRate> = emptyMap()) {
    /** [model]'s rate; null when it has none or a downloaded file gives one below zero or too large to be a number. */
    fun rate(model: String): PriceRate? = usdPerMillion[model]?.takeIf { r ->
        listOf(r.input, r.output).all { it.isFinite() && it >= 0 }
    }
}
