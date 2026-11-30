package io.github.alalkipgen.autoflow.ai.usage

import io.github.alalkipgen.autoflow.ai.readback.ReadBackReader
import kotlin.math.ceil
import kotlin.math.roundToLong
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * `cost` in `config/models.json` (next-level §6.10): hints for the range shown before a run, never a price. Audio
 * input is [audioTokensPerSecond] (Gemini counts 32 per second); [outputTokensPerSecond] and
 * [promptTokensPerRequest] are written hypotheses until `docs/perf/` holds measured runs. The range is
 * [low] … [high] × the estimate.
 */
@Serializable
@SerialName("CostRates")
data class CostRates(
    val audioTokensPerSecond: Int = 32,
    val outputTokensPerSecond: Int = 12,
    val promptTokensPerRequest: Int = 300,
    val secondsPerRequest: Int = 20,
    /** Tokens per character of Burmese text sent or returned (P11-6c; a written hypothesis like the others). */
    val textTokensPerChar: Double = 1.0,
    val low: Double = 0.8,
    val high: Double = 1.3,
)

/** A run's cost as a range (§6.10): tokens [lowTokens]–[highTokens], [requests] requests, [uploadBytes] sent, about [seconds]. */
data class CostEstimate(val lowTokens: Long, val highTokens: Long, val requests: Int, val uploadBytes: Long, val seconds: Long) {
    companion object {
        /**
         * Read-back of clips given as (duration ms, bytes): the audio tokens, the expected transcript and each request's
         * prompt, in batches as [ReadBackReader.batches] makes them (counted by [clipsPerRequest]; repairs not included).
         */
        fun readBack(clips: List<Pair<Long, Long>>, clipsPerRequest: Int, rates: CostRates = CostRates()): CostEstimate {
            if (clips.isEmpty()) return CostEstimate(0, 0, 0, 0, 0)
            val requests = ceil(clips.size / clipsPerRequest.coerceAtLeast(1).toDouble()).toInt()
            val audioSeconds = clips.sumOf { it.first.coerceAtLeast(0) } / 1000.0
            val tokens = audioSeconds * (rates.audioTokensPerSecond + rates.outputTokensPerSecond) + requests * rates.promptTokensPerRequest
            return CostEstimate(
                lowTokens = (tokens * rates.low).roundToLong(),
                highTokens = (tokens * rates.high).roundToLong(),
                requests = requests,
                uploadBytes = clips.sumOf { it.second.coerceAtLeast(0) },
                seconds = requests.toLong() * rates.secondsPerRequest,
            )
        }

        /**
         * A text request (P11-6c ✨ Fix flagged lines): [chars] characters sent and about as many back, plus the
         * prompt, in one request; repairs not included.
         */
        fun text(chars: Int, rates: CostRates = CostRates()): CostEstimate {
            if (chars <= 0) return CostEstimate(0, 0, 0, 0, 0)
            val tokens = 2 * chars * rates.textTokensPerChar + rates.promptTokensPerRequest
            return CostEstimate((tokens * rates.low).roundToLong(), (tokens * rates.high).roundToLong(), 1, 0, rates.secondsPerRequest.toLong())
        }
    }
}
