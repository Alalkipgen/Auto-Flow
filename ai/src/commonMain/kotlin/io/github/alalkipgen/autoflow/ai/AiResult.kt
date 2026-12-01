package io.github.alalkipgen.autoflow.ai

/** Result of every AI call (specs/ai-providers.md). No exceptions cross the :ai boundary. */
sealed interface AiResult<out T> {
    data class Ok<out T>(val value: T, val usage: Usage? = null) : AiResult<T>

    /** Quota or rate limit hit and not worth waiting for in-call; [retryAfterMs] when the API said so. */
    data class RateLimited(val retryAfterMs: Long?, val message: String = "") : AiResult<Nothing>

    /** [code] is a short machine code (e.g. `http_503`, `timeout`, `invalid_json`, `no_api_key`); [msg] is for humans. */
    data class Failed(val code: String, val msg: String) : AiResult<Nothing>

    /** Manual handoff started; the result arrives later as an imported artifact (D-14). */
    data class Deferred(val instruction: String) : AiResult<Nothing>
}

/** Machine codes shared by providers and callers (specs/ai-providers.md). */
object AiCodes {
    /**
     * D-133: the answer stopped at the model's output limit (Gemini `finishReason=MAX_TOKENS`, OpenAI-compatible
     * `finish_reason=length`). Not retried: the same request would be cut off again; the caller asks for less.
     */
    const val OUTPUT_TRUNCATED = "output_truncated"

    /** No answer within the attempt time limit (ModelChain / HTTP timeout). */
    const val TIMEOUT = "timeout"

    /**
     * P11-10: the provider declined the request or its answer (Gemini `blockReason` or a safety `finishReason`,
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
    /** D-133: thinking tokens reported separately by the API (they count against the output limit). */
    val thoughtTokens: Int? = null,
    /** P13-0b T1: the thinking setting this request asked for (a watch request with the lever on); null = none was sent. */
    val thinking: String? = null,
    /** P13-0b T4a: [promptTokens] by modality (TEXT, VIDEO, AUDIO …) when Gemini reported `promptTokensDetails`. */
    val promptByModality: Map<String, Int>? = null,
)
