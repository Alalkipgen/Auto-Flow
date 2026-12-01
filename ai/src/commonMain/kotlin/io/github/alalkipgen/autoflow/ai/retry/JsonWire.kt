package io.github.alalkipgen.autoflow.ai.retry

import io.github.alalkipgen.autoflow.ai.JsonSchema
import io.github.alalkipgen.autoflow.ai.config.WatchThinking
import kotlinx.serialization.json.JsonElement

/**
 * One structured-JSON request shape of a model service (F-4): Gemini `generateContent` or an OpenAI-compatible chat
 * completion (Chatbox AI). The text and transcribe providers keep their prompts and answer checks and only swap the wire.
 */
interface JsonWire {
    /** What a call without a key fails with, e.g. "Add a Gemini API key in Settings". */
    val noKey: String

    /** The request body, built once per call (audio is base64-encoded once) and sent to each candidate model. */
    fun body(prompt: String, schema: JsonSchema, system: String?, temperature: Double?, media: Pair<String, ByteArray>? = null): String

    /**
     * A request of several [parts] in this order (P11-3 read-back: each clip's audio between its marker texts, the
     * prompt last), built once per call like [body]. [mediaResolution] (P13-2) asks the service to look at pictures at
     * that resolution (Gemini `MEDIA_RESOLUTION_LOW`…); null = its default. A [WirePart.FileRef] needs [readsFiles]:
     * other wires throw [IllegalArgumentException].
     */
    fun partsBody(parts: List<WirePart>, schema: JsonSchema, system: String?, temperature: Double?, mediaResolution: String? = null): String

    /**
     * P13-0b T1: [partsBody] that also asks for [thinking] (Gemini `generationConfig.thinkingConfig`; watch requests with
     * the lever on). Null or [WatchThinking.Default] = [partsBody] as it is; a wire without the setting refuses any other.
     */
    fun partsBody(parts: List<WirePart>, schema: JsonSchema, system: String?, temperature: Double?, mediaResolution: String?, thinking: WatchThinking?): String =
        if (thinking == null || thinking == WatchThinking.Default) partsBody(parts, schema, system, temperature, mediaResolution)
        else throw IllegalArgumentException("This AI service cannot be asked how much to think")

    /** True when [partsBody] can send a [WirePart.FileRef] (a file uploaded to this service). */
    val readsFiles: Boolean get() = false

    /** One request to [model]; network and HTTP failures are classified, no exception escapes. */
    suspend fun post(model: String, key: String, body: String): Attempt<JsonElement>
}

/** One part of a [JsonWire.partsBody] request: text, or media sent inline (mime type and bytes). */
sealed interface WirePart {
    data class Text(val text: String) : WirePart

    class Media(val mime: String, val bytes: ByteArray) : WirePart

    /**
     * A file already uploaded to the service (P13-2: Watch Mode's proxy, `ai/files`), named by its [uri]; with
     * [startMs] / [endMs] only that part of the video is looked at, sampled at [fps] (Gemini `videoMetadata`).
     */
    data class FileRef(val mime: String, val uri: String, val startMs: Long? = null, val endMs: Long? = null, val fps: Double? = null) : WirePart
}
