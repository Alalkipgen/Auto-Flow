package io.github.alalkipgen.autoflow.ai.gemini

import io.github.alalkipgen.autoflow.ai.AiCodes
import io.github.alalkipgen.autoflow.ai.JsonSchema
import io.github.alalkipgen.autoflow.ai.config.WatchThinking
import io.github.alalkipgen.autoflow.ai.retry.Attempt
import io.github.alalkipgen.autoflow.ai.retry.NetworkFailure
import io.github.alalkipgen.autoflow.ai.retry.WirePart
import io.github.alalkipgen.autoflow.core.recap.AiRunTiming
import io.github.alalkipgen.autoflow.core.recap.AiTimingSample
import io.github.alalkipgen.autoflow.core.recap.AiTimingStage
import io.github.alalkipgen.autoflow.core.recap.timedAiStage
import io.ktor.client.HttpClient
import io.ktor.client.network.sockets.SocketTimeoutException
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.plugins.onDownload
import io.ktor.client.plugins.onUpload
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import kotlin.coroutines.cancellation.CancellationException
import kotlin.coroutines.coroutineContext
import kotlin.time.TimeSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.io.encoding.Base64
import kotlin.math.roundToLong
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import kotlinx.serialization.json.Json

/** Gemini `generateContent` REST shapes: request building and response/error classification for [Attempt]. */
internal object GeminiWire {
    /** [media] (mime type to bytes) goes inline before the prompt text (base64 `inlineData`). */
    fun request(prompt: String, schema: JsonSchema, system: String?, temperature: Double?, media: Pair<String, ByteArray>? = null): JsonObject =
        request(listOfNotNull(media?.let { WirePart.Media(it.first, it.second) }, WirePart.Text(prompt)), schema, system, temperature)

    /**
     * [parts] in order: text as `text`, media as base64 `inlineData` (several clips between marker texts), an
     * uploaded file as `fileData` with its `videoMetadata`; [mediaResolution] as `generationConfig.mediaResolution`;
     * [thinking] (watch requests only) as `generationConfig.thinkingConfig` — nothing for null or
     * [WatchThinking.Default], so every other request is byte for byte as before.
     */
    fun request(parts: List<WirePart>, schema: JsonSchema, system: String?, temperature: Double?, mediaResolution: String? = null,
        thinking: WatchThinking? = null): JsonObject = buildJsonObject {
        if (!system.isNullOrBlank()) {
            putJsonObject("systemInstruction") { putJsonArray("parts") { addJsonObject { put("text", system) } } }
        }
        putJsonArray("contents") {
            addJsonObject {
                put("role", "user")
                putJsonArray("parts") {
                    for (part in parts) when (part) {
                        is WirePart.Media -> addJsonObject {
                            putJsonObject("inlineData") {
                                put("mimeType", part.mime)
                                put("data", Base64.encode(part.bytes))
                            }
                        }
                        is WirePart.Text -> addJsonObject { put("text", part.text) }
                        is WirePart.FileRef -> addJsonObject {
                            putJsonObject("fileData") {
                                put("mimeType", part.mime)
                                put("fileUri", part.uri)
                            }
                            if (part.startMs != null || part.endMs != null || part.fps != null) putJsonObject("videoMetadata") {
                                part.startMs?.let { put("startOffset", offset(it)) }
                                part.endMs?.let { put("endOffset", offset(it)) }
                                part.fps?.let { put("fps", it) }
                            }
                        }
                    }
                }
            }
        }
        putJsonObject("generationConfig") {
            put("responseMimeType", "application/json")
            put("responseJsonSchema", schema.json)
            if (temperature != null) put("temperature", temperature)
            if (!mediaResolution.isNullOrBlank()) put("mediaResolution", mediaResolution)
            when (thinking) {
                is WatchThinking.Level -> putJsonObject("thinkingConfig") { put("thinkingLevel", thinking.level) }
                is WatchThinking.Budget -> putJsonObject("thinkingConfig") { put("thinkingBudget", thinking.tokens) }
                WatchThinking.Default, null -> {}
            }
        }
    }

    /** A video offset as Gemini's duration text: 55 000 ms → "55s", 1 250 ms → "1.25s". */
    internal fun offset(ms: Long): String {
        val v = ms.coerceAtLeast(0)
        val frac = (v % 1000).toString().padStart(3, '0').trimEnd('0')
        return if (frac.isEmpty()) "${v / 1000}s" else "${v / 1000}.${frac}s"
    }

    /**
     * Single-speaker speech request. Gemini 3.8 TTS takes `voiceConfig.voice` and a per-part
     * `speech_metadata.style`; older TTS models take `prebuiltVoiceConfig.voiceName` and no style.
     */
    fun speechRequest(model: String, text: String, voice: String, style: String?): JsonObject = buildJsonObject {
        val v38 = !model.startsWith("gemini-2.")
        putJsonArray("contents") {
            addJsonObject {
                put("role", "user")
                putJsonArray("parts") {
                    addJsonObject {
                        put("text", text)
                        if (v38 && !style.isNullOrBlank()) putJsonObject("speech_metadata") { put("style", style) }
                    }
                }
            }
        }
        putJsonObject("generationConfig") {
            putJsonArray("responseModalities") { add(JsonPrimitive("AUDIO")) }
            putJsonObject("speechConfig") {
                putJsonObject("voiceConfig") {
                    if (v38) put("voice", voice) else putJsonObject("prebuiltVoiceConfig") { put("voiceName", voice) }
                }
            }
        }
    }

    /** One `generateContent` call; network failures are classified like HTTP errors (no exceptions escape). */
    suspend fun post(http: HttpClient, baseUrl: String, model: String, key: String, body: String, audio: Boolean = false): Attempt<JsonElement> {
        val trace = coroutineContext[AiRunTiming]
        val start = TimeSource.Monotonic.markNow()
        val first = MutableStateFlow(false)
        val uploaded = MutableStateFlow(false)
        var statusSeen: Int? = null
        var requestedBytes: Long? = null
        var retryDelay: Long? = null
        val (status, text) = try {
            if (trace != null) requestedBytes = body.encodeToByteArray().size.toLong()
            val response = http.post("${baseUrl.trimEnd('/')}/models/$model:generateContent") {
                header("x-goog-api-key", key)
                contentType(ContentType.Application.Json)
                setBody(body)
                if (trace != null) {
                    onUpload { sent, total ->
                        if (sent > 0 && sent == (total ?: requestedBytes) && uploaded.compareAndSet(false, true)) {
                            trace.add(AiTimingSample(AiTimingStage.UPLOAD, start.elapsedNow().inWholeMilliseconds, bytes = sent))
                        }
                    }
                    onDownload { received, _ ->
                        if (received > 0 && first.compareAndSet(false, true)) {
                            trace.add(AiTimingSample(AiTimingStage.FIRST_BYTE, start.elapsedNow().inWholeMilliseconds))
                        }
                    }
                }
            }
            statusSeen = response.status.value
            val text = response.bodyAsText()
            if (statusSeen == 429 && trace != null) retryDelay = retryDelayMs(parse(text)?.obj("error"))
            response.status.value to text
        } catch (e: CancellationException) {
            throw e
        } catch (e: HttpRequestTimeoutException) {
            return Attempt.Unavailable("timeout", "$model timed out")
        } catch (e: SocketTimeoutException) {
            return Attempt.Unavailable("timeout", "$model timed out")
        } catch (e: Exception) {
            return NetworkFailure.attempt("the Gemini API", e)
        } finally {
            trace?.add(AiTimingSample(AiTimingStage.RESPONSE, start.elapsedNow().inWholeMilliseconds,
                bytes = requestedBytes, httpStatus = statusSeen, retryDelayMs = retryDelay))
        }
        return timedAiStage(AiTimingStage.PARSE) { classify(status, text, audio) }
    }

    /** [audio]: the answer is the first `inlineData` part (`{mimeType, data}`), not JSON text. */
    fun classify(status: Int, body: String, audio: Boolean = false): Attempt<JsonElement> {
        if (status == 200) return if (audio) audioSuccess(body) else success(body)
        val error = parse(body)?.obj("error")
        val message = error?.str("message")?.takeIf { it.isNotBlank() } ?: "HTTP $status from Gemini"
        return when (status) {
            429 -> when {
                NO_FREE_QUOTA.containsMatchIn(message) -> Attempt.Unavailable("no_free_quota", message)
                else -> Attempt.Limited(retryDelayMs(error), message, daily = isDaily(error))
            }
            500, 502, 503, 504 -> Attempt.Transient("http_$status", message)
            404 -> Attempt.Unavailable("model_unavailable", message)
            400, 401, 403 -> when {
                isKeyError(error, message) -> Attempt.Fatal("invalid_api_key", message)
                // Refused before the model ran (nothing is billed): this model does not take a setting sent to it, the next may.
                status == 400 && UNSUPPORTED_SETTING.containsMatchIn(message) -> Attempt.Unavailable("model_unavailable", message)
                status == 400 -> Attempt.Fatal("bad_request", message)
                else -> Attempt.Fatal("permission_denied", message)
            }
            else -> Attempt.Fatal("http_$status", message)
        }
    }

    private fun audioSuccess(body: String): Attempt<JsonElement> {
        val root = parse(body) ?: return Attempt.Transient("invalid_response", "Gemini answer is not JSON")
        val candidate = (root["candidates"] as? JsonArray)?.firstOrNull() as? JsonObject
        val blocked = root.obj("promptFeedback")?.str("blockReason")
        if (candidate == null) {
            return if (blocked != null) Attempt.Fatal(AiCodes.BLOCKED, "Prompt blocked: $blocked")
            else Attempt.Transient("empty_response", "Gemini returned no candidates")
        }
        val data = (candidate.obj("content")?.get("parts") as? JsonArray).orEmpty()
            .mapNotNull { (it as? JsonObject)?.obj("inlineData") }
            .firstOrNull { !it.str("data").isNullOrEmpty() }
        val finish = candidate.str("finishReason")
        if (data == null) {
            return if (finish in BLOCKING_FINISH) Attempt.Fatal(AiCodes.BLOCKED, "Answer blocked: $finish")
            else Attempt.Transient("empty_response", "Gemini returned no audio (finishReason=$finish)")
        }
        return answer(data, root)
    }

    private fun success(body: String): Attempt<JsonElement> {
        val root = parse(body) ?: return Attempt.Transient("invalid_response", "Gemini answer is not JSON")
        val candidate = (root["candidates"] as? JsonArray)?.firstOrNull() as? JsonObject
        val blocked = root.obj("promptFeedback")?.str("blockReason")
        if (candidate == null) {
            return if (blocked != null) Attempt.Fatal(AiCodes.BLOCKED, "Prompt blocked: $blocked")
            else Attempt.Transient("empty_response", "Gemini returned no candidates")
        }
        val text = (candidate.obj("content")?.get("parts") as? JsonArray).orEmpty()
            .mapNotNull { it as? JsonObject }
            .filter { (it["thought"] as? JsonPrimitive)?.booleanOrNull != true }
            .mapNotNull { it.str("text") }
            .joinToString("")
        val finish = candidate.str("finishReason")
        // Cut off at the output limit (thinking counts too). Retrying the same request only repeats the cost.
        val truncated = finish == "MAX_TOKENS"
        if (text.isBlank()) {
            return if (finish in BLOCKING_FINISH) Attempt.Fatal(AiCodes.BLOCKED, "Answer blocked: $finish")
            else if (truncated) Attempt.Fatal(AiCodes.OUTPUT_TRUNCATED, "Gemini used its whole output limit before answering (finishReason=MAX_TOKENS)")
            else Attempt.Transient("empty_response", "Gemini returned no text (finishReason=$finish)")
        }
        val value = parseElement(text) ?: return if (truncated) {
            Attempt.Fatal(AiCodes.OUTPUT_TRUNCATED, "Gemini's answer was cut off at its output limit (finishReason=MAX_TOKENS)")
        } else Attempt.Transient("invalid_json", "Model output is not valid JSON (finishReason=$finish)")
        return answer(value, root)
    }

    /**
     * [value] with every token count of the answer's `usageMetadata`: prompt, output, thinking, the part of the prompt
     * Gemini read from its implicit cache (same prefix as an earlier request) and the prompt by modality when reported
     * (the watch bench splits frames, sound and text with it). Text and audio answers alike, so a voice or a
     * transcription that thinks is counted in full.
     */
    private fun <T> answer(value: T, root: JsonObject): Attempt.Success<T> {
        val usage = root.obj("usageMetadata")
        val modalities = (usage?.get("promptTokensDetails") as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
            .mapNotNull { d -> d.str("modality")?.let { m -> d.int("tokenCount")?.let { m to it } } }
            .groupBy({ it.first }, { it.second }).mapValues { it.value.sum() }.ifEmpty { null }
        return Attempt.Success(value, usage?.int("promptTokenCount"), usage?.int("candidatesTokenCount"), usage?.int("thoughtsTokenCount"), modalities,
            usage?.int("cachedContentTokenCount"))
    }

    /** `RetryInfo.retryDelay` ("37s", "1.5s") in ms; null when absent. */
    internal fun retryDelayMs(error: JsonObject?): Long? =
        (error?.get("details") as? JsonArray).orEmpty()
            .mapNotNull { it as? JsonObject }
            .firstOrNull { it.str("@type")?.endsWith("google.rpc.RetryInfo") == true }
            ?.str("retryDelay")
            ?.removeSuffix("s")
            ?.toDoubleOrNull()
            ?.let { (it * 1000).roundToLong().coerceAtLeast(0) }

    /**
     * The quota a 429 names (`QuotaFailure.violations[].quotaId`, e.g. `GenerateRequestsPerDayPerProjectPerModel-FreeTier`):
     * true for a daily one. A 429 that names no quota is read as per-minute.
     */
    internal fun isDaily(error: JsonObject?): Boolean =
        (error?.get("details") as? JsonArray).orEmpty()
            .mapNotNull { it as? JsonObject }
            .filter { it.str("@type")?.endsWith("google.rpc.QuotaFailure") == true }
            .flatMap { (it["violations"] as? JsonArray).orEmpty() }
            .any { (it as? JsonObject)?.str("quotaId")?.contains("PerDay") == true }

    private fun isKeyError(error: JsonObject?, message: String): Boolean {
        val reasons = (error?.get("details") as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.str("reason") }
        return reasons.any { it.startsWith("API_KEY") } || message.contains("API key", ignoreCase = true)
    }

    private val NO_FREE_QUOTA = Regex("""\blimit: 0\b""")

    /**
     * A 400 that names a thinking or media resolution setting as not supported by the model (for example
     * "Thinking level is not supported for this model"). Any other 400 is a wrong request and stops the job.
     */
    private val UNSUPPORTED_SETTING = Regex(
        """(thinking|media[_ ]?resolution)[^.]{0,80}?(not supported|unsupported|only supported|not enabled|not available)|""" +
            """(not supported|unsupported|does not support|doesn't support)[^.]{0,80}?(thinking|media[_ ]?resolution)""",
        RegexOption.IGNORE_CASE,
    )
    private val BLOCKING_FINISH = setOf("SAFETY", "RECITATION", "BLOCKLIST", "PROHIBITED_CONTENT", "SPII")
    private val LENIENT = Json { ignoreUnknownKeys = true }

    private fun parse(text: String): JsonObject? = parseElement(text) as? JsonObject

    private fun parseElement(text: String): JsonElement? = try {
        LENIENT.parseToJsonElement(text)
    } catch (e: Exception) {
        null
    }

    private fun JsonObject.obj(key: String) = this[key] as? JsonObject
    private fun JsonObject.str(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.int(key: String) = (this[key] as? JsonPrimitive)?.intOrNull
    private fun JsonArray?.orEmpty(): List<JsonElement> = this ?: emptyList()
}

/** [GeminiWire] as a [io.github.alalkipgen.autoflow.ai.retry.JsonWire] for the text and transcribe providers. */
class GeminiJsonWire(private val http: HttpClient, private val baseUrl: String = GeminiTextProvider.DEFAULT_BASE_URL) :
    io.github.alalkipgen.autoflow.ai.retry.JsonWire {
    override val noKey: String = "Add a Gemini API key in Settings"

    override fun body(prompt: String, schema: JsonSchema, system: String?, temperature: Double?, media: Pair<String, ByteArray>?): String =
        GeminiWire.request(prompt, schema, system, temperature, media).toString()

    override fun partsBody(parts: List<WirePart>, schema: JsonSchema, system: String?, temperature: Double?, mediaResolution: String?): String =
        GeminiWire.request(parts, schema, system, temperature, mediaResolution).toString()

    override fun partsBody(parts: List<WirePart>, schema: JsonSchema, system: String?, temperature: Double?, mediaResolution: String?,
        thinking: WatchThinking?): String = GeminiWire.request(parts, schema, system, temperature, mediaResolution, thinking).toString()

    override val readsFiles: Boolean get() = true

    override suspend fun post(model: String, key: String, body: String): Attempt<JsonElement> = GeminiWire.post(http, baseUrl, model, key, body)
}
