package io.github.alalkipgen.autoflow.ai.gemini

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.JsonSchema
import io.github.alalkipgen.autoflow.ai.TextProvider
import io.github.alalkipgen.autoflow.ai.config.WatchThinking
import io.github.alalkipgen.autoflow.ai.retry.Attempt
import io.github.alalkipgen.autoflow.ai.retry.JsonWire
import io.github.alalkipgen.autoflow.ai.retry.ModelChain
import io.github.alalkipgen.autoflow.ai.retry.WirePart
import io.ktor.client.HttpClient
import kotlinx.serialization.json.JsonElement

/**
 * Gemini structured-output text generation (`responseMimeType: application/json` + `responseJsonSchema`) over the
 * stage's ordered [candidates], with retries, fallbacks and usage counting delegated to [chain].
 * The API key is fetched per call from secure storage and sent only as the `x-goog-api-key` header.
 * [thinking] = what each model is asked to think (`generationConfig.thinkingConfig`, built into that model's
 * request and recorded in the answer's usage); null = nothing asked, every request byte for byte as before.
 */
class GeminiTextProvider(
    private val http: HttpClient,
    private val apiKey: suspend () -> String?,
    private val candidates: List<String>,
    private val chain: ModelChain = ModelChain(),
    private val baseUrl: String = DEFAULT_BASE_URL,
    private val temperature: Double? = 0.7,
    /** Chatbox AI sends the same calls as OpenAI-compatible chat completions. */
    private val wire: JsonWire = GeminiJsonWire(http, baseUrl),
    /** The model picked in Settings (Chatbox AI), tried before [candidates]; null = only [candidates]. */
    private val picked: () -> String? = { null },
    private val thinking: ((String) -> WatchThinking)? = null,
) : TextProvider {
    override suspend fun json(prompt: String, schema: JsonSchema, system: String?): AiResult<JsonElement> = chain.reading { jsonOnce(prompt, schema, system) }

    private suspend fun jsonOnce(prompt: String, schema: JsonSchema, system: String?): AiResult<JsonElement> {
        val key = apiKey()?.trim().orEmpty()
        if (key.isEmpty()) return AiResult.Failed("no_api_key", wire.noKey)
        val models = (listOfNotNull(picked()?.trim()?.takeIf { it.isNotEmpty() }) + candidates).distinct()
        val pick = thinking ?: run {
            val body = wire.body(prompt, schema, system, temperature)
            return chain.run(models, key) { model, k -> attempt(model, k, body) }
        }
        val parts = listOf(WirePart.Text(prompt))
        val r = chain.run(models, key) { model, k -> attempt(model, k, wire.partsBody(parts, schema, system, temperature, null, pick(model))) }
        return if (r is AiResult.Ok) r.copy(usage = r.usage?.let { it.copy(thinking = pick(it.model).label) }) else r
    }

    private suspend fun attempt(model: String, key: String, body: String): Attempt<JsonElement> =
        wire.post(model, key, body)

    companion object {
        const val DEFAULT_BASE_URL = "https://generativelanguage.googleapis.com/v1beta"
    }
}
