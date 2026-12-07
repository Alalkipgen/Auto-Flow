package io.github.alalkipgen.autoflow.ai

/** Result of every AI call. No exceptions cross the :ai boundary. */
sealed interface AiResult<out T> {
    data class Ok<out T>(val value: T, val usage: Usage? = null) : AiResult<T>

    /** Quota or rate limit hit and not worth waiting for in-call; [retryAfterMs] when the API said so. */
    data class RateLimited(val retryAfterMs: Long?, val message: String = "") : AiResult<Nothing>

    /** [code] is a short machine code (e.g. `http_503`, `timeout`, `invalid_json`, `no_api_key`); [msg] is for humans. */
    data class Failed(val code: String, val msg: String) : AiResult<Nothing>

    /** Manual handoff started; the result arrives later as an imported artifact. */
    data class Deferred(val instruction: String) : AiResult<Nothing>
}

/** Machine codes shared by providers and callers. */
object AiCodes {
    /**
     * The answer stopped at the model's output limit (Gemini `finishReason=MAX_TOKENS`, OpenAI-compatible
     * `finish_reason=length`). Not retried: the same request would be cut off again; the caller asks for less.
     */
    const val OUTPUT_TRUNCATED = "output_truncated"

    /** No answer within the attempt time limit (ModelChain / HTTP timeout). */
    const val TIMEOUT = "timeout"

    /**
     * The provider declined the request or its answer (Gemini `blockReason` or a safety `finishReason`,
     * OpenAI-compatible `content_filter`). Not retried; the caller keeps finished parts and shows one plain notice.
     */
    const val BLOCKED = "blocked"
}

/** What a successful call cost. [model] is the model id that answered (after fallbacks). */
data class Usage(
    val model: String,
    val attempts: Int = 1,
    val latencyMs: Long = 0,
    val promptTokens: Int? = null,
    val outputTokens: Int? = null,
    /** Thinking tokens reported separately by the API (they count against the output limit). */
    val thoughtTokens: Int? = null,
    /** The thinking setting this request asked for (a watch request with the lever on); null = none was sent. */
    val thinking: String? = null,
    /** [promptTokens] by modality (TEXT, VIDEO, AUDIO …) when Gemini reported `promptTokensDetails`. */
    val promptByModality: Map<String, Int>? = null,
    /** The part of [promptTokens] read from the provider's implicit cache (Gemini `cachedContentTokenCount`). */
    val cachedTokens: Int? = null,
)

/**
 * Two calls' usage together ([Usage.model] and [Usage.thinking] = the later one's, when it has one); null when neither
 * reported any. Token counts and [Usage.promptByModality] add up.
 */
fun Usage?.plus(other: Usage?): Usage? = when {
    other == null -> this
    this == null -> other
    else -> Usage(other.model, attempts + other.attempts, latencyMs + other.latencyMs, sumOrNull(promptTokens, other.promptTokens),
        sumOrNull(outputTokens, other.outputTokens), sumOrNull(thoughtTokens, other.thoughtTokens),
        thinking = other.thinking ?: thinking,
        promptByModality = sumOrNull(promptByModality, other.promptByModality),
        cachedTokens = sumOrNull(cachedTokens, other.cachedTokens))
}

private fun sumOrNull(a: Map<String, Int>?, b: Map<String, Int>?): Map<String, Int>? = when {
    a == null -> b
    b == null -> a
    else -> (a.keys + b.keys).associateWith { (a[it] ?: 0) + (b[it] ?: 0) }
}

private fun sumOrNull(a: Int?, b: Int?) = if (a == null && b == null) null else (a ?: 0) + (b ?: 0)
