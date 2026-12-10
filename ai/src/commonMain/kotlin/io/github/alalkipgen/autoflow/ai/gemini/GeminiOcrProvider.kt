package io.github.alalkipgen.autoflow.ai.gemini

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.config.WatchThinking
import io.github.alalkipgen.autoflow.ai.ocr.OcrProvider
import io.github.alalkipgen.autoflow.ai.ocr.SheetOcr
import io.github.alalkipgen.autoflow.ai.retry.JsonWire
import io.github.alalkipgen.autoflow.ai.retry.ModelChain
import io.github.alalkipgen.autoflow.ai.retry.WirePart
import io.ktor.client.HttpClient
import kotlinx.serialization.json.JsonElement

/**
 * One sheet picture inline, then [SheetOcr.prompt], over the stage's [candidates] with [chain]'s retries;
 * [mediaResolution] null = the service's own for pictures; [thinking] = what each model is asked to think (as Watch
 * Mode's lever, built into that model's request and recorded in the answer's usage), null = nothing asked.
 */
class GeminiOcrProvider(
    private val http: HttpClient,
    private val apiKey: suspend () -> String?,
    private val candidates: List<String>,
    private val chain: ModelChain = ModelChain(),
    private val mediaResolution: String? = null,
    private val wire: JsonWire = GeminiJsonWire(http),
    private val thinking: ((String) -> WatchThinking)? = null,
) : OcrProvider {
    override suspend fun readStrips(sheet: ByteArray, mime: String, rows: Int, ask: List<Int>, note: String?): AiResult<JsonElement> = chain.reading { readStripsOnce(sheet, mime, rows, ask, note) }

    private suspend fun readStripsOnce(sheet: ByteArray, mime: String, rows: Int, ask: List<Int>, note: String?): AiResult<JsonElement> {
        val key = apiKey()?.trim().orEmpty()
        if (key.isEmpty()) return AiResult.Failed("no_api_key", wire.noKey)
        if (sheet.isEmpty()) return AiResult.Failed("empty_image", "The picture is empty")
        val parts = listOf(WirePart.Media(mime, sheet), WirePart.Text(SheetOcr.prompt(rows, ask, note)))
        val pick = thinking ?: run {
            val body = wire.partsBody(parts, SheetOcr.SCHEMA, null, TEMPERATURE, mediaResolution)
            return chain.run(candidates, key) { model, k -> wire.post(model, k, body) }
        }
        // The sheet is base64-encoded once for each distinct thinking level, not again on every attempt.
        val bodies = mutableMapOf<WatchThinking, String>()
        val r = chain.run(candidates, key) { model, k ->
            val t = pick(model)
            wire.post(model, k, bodies.getOrPut(t) { wire.partsBody(parts, SheetOcr.SCHEMA, null, TEMPERATURE, mediaResolution, t) })
        }
        return if (r is AiResult.Ok) r.copy(usage = r.usage?.let { it.copy(thinking = pick(it.model).label) }) else r
    }

    companion object {
        /** Reading, not writing: no variety wanted. */
        const val TEMPERATURE = 0.0
    }
}
