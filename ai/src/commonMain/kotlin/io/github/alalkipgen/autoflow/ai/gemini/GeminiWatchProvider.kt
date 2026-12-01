package io.github.alalkipgen.autoflow.ai.gemini

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.JsonSchema
import io.github.alalkipgen.autoflow.ai.config.WatchModels
import io.github.alalkipgen.autoflow.ai.retry.JsonWire
import io.github.alalkipgen.autoflow.ai.retry.ModelChain
import io.github.alalkipgen.autoflow.ai.retry.WirePart
import io.github.alalkipgen.autoflow.ai.watch.WatchProvider
import io.ktor.client.HttpClient
import kotlinx.serialization.json.JsonElement

/**
 * Watch Mode's requests (P13-0, D-173): the window of the uploaded video first (`fileData` + `videoMetadata`), then the
 * prompt, at [mediaResolution] (config `watch.mediaResolution`, LOW), over the stage's [candidates] with [chain]'s
 * retries. Only a wire that [JsonWire.readsFiles] can send it (a Gemini file is tied to the key that uploaded it).
 */
class GeminiWatchProvider(
    private val http: HttpClient,
    private val apiKey: suspend () -> String?,
    private val candidates: List<String>,
    private val chain: ModelChain = ModelChain(),
    private val mediaResolution: String? = WatchModels.LOW,
    private val temperature: Double? = null,
    private val wire: JsonWire = GeminiJsonWire(http),
) : WatchProvider {
    override suspend fun watch(video: WirePart.FileRef, prompt: String, schema: JsonSchema, system: String?): AiResult<JsonElement> {
        val key = apiKey()?.trim().orEmpty()
        if (key.isEmpty()) return AiResult.Failed("no_api_key", wire.noKey)
        if (!wire.readsFiles) return AiResult.Failed("unsupported", "This AI service cannot watch an uploaded video")
        val body = wire.partsBody(listOf(video, WirePart.Text(prompt)), schema, system, temperature, mediaResolution)
        return chain.run(candidates) { model -> wire.post(model, key, body) }
    }
}
