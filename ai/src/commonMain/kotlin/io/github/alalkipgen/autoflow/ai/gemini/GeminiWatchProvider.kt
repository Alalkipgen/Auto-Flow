package io.github.alalkipgen.autoflow.ai.gemini

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.JsonSchema
import io.github.alalkipgen.autoflow.ai.config.WatchModels
import io.github.alalkipgen.autoflow.ai.config.WatchThinking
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
 * [thinking] (P13-0b T1, config `watch.thinking` while `watch.levers.thinking` is on): what each model is asked to think,
 * built into that model's request and recorded in the answer's [io.github.alalkipgen.autoflow.ai.Usage.thinking]; null =
 * the lever is off and one body goes to every model, exactly as before.
 */
class GeminiWatchProvider(
    private val http: HttpClient,
    private val apiKey: suspend () -> String?,
    private val candidates: List<String>,
    private val chain: ModelChain = ModelChain(),
    private val mediaResolution: String? = WatchModels.LOW,
    private val temperature: Double? = null,
    private val wire: JsonWire = GeminiJsonWire(http),
    private val thinking: ((String) -> WatchThinking)? = null,
) : WatchProvider {
    override suspend fun watch(video: WirePart.FileRef, prompt: String, schema: JsonSchema, system: String?): AiResult<JsonElement> {
        val key = apiKey()?.trim().orEmpty()
        if (key.isEmpty()) return AiResult.Failed("no_api_key", wire.noKey)
        if (!wire.readsFiles) return AiResult.Failed("unsupported", "This AI service cannot watch an uploaded video")
        return send(key, listOf(video, WirePart.Text(prompt)), schema, system, mediaResolution)
    }

    /** P13-0b T2: a beat repair without the video — the same models and thinking, no file and no media resolution. */
    override suspend fun ask(prompt: String, schema: JsonSchema, system: String?): AiResult<JsonElement> {
        val key = apiKey()?.trim().orEmpty()
        if (key.isEmpty()) return AiResult.Failed("no_api_key", wire.noKey)
        return send(key, listOf(WirePart.Text(prompt)), schema, system, null)
    }

    private suspend fun send(key: String, parts: List<WirePart>, schema: JsonSchema, system: String?, resolution: String?): AiResult<JsonElement> {
        val pick = thinking ?: run {
            val body = wire.partsBody(parts, schema, system, temperature, resolution)
            return chain.run(candidates) { model -> wire.post(model, key, body) }
        }
        val r = chain.run(candidates) { model -> wire.post(model, key, wire.partsBody(parts, schema, system, temperature, resolution, pick(model))) }
        return if (r is AiResult.Ok) r.copy(usage = r.usage?.let { it.copy(thinking = pick(it.model).label) }) else r
    }
}
