package io.github.alalkipgen.autoflow.ai.chatbox

import io.github.alalkipgen.autoflow.ai.AiCodes
import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.JsonSchema
import io.github.alalkipgen.autoflow.ai.retry.Attempt
import io.github.alalkipgen.autoflow.ai.retry.NetworkFailure
import io.github.alalkipgen.autoflow.ai.retry.RetiredModels
import io.github.alalkipgen.autoflow.ai.retry.JsonWire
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
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import kotlin.coroutines.cancellation.CancellationException
import kotlin.coroutines.coroutineContext
import kotlin.io.encoding.Base64
import kotlin.time.TimeSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * OpenAI-compatible `POST {baseUrl}/chat/completions`, used for Chatbox AI (`https://ai.chatboxai.app/v1`,
 * the license key as a Bearer token). The JSON Schema goes into the prompt and `response_format` asks for a JSON
 * object; a service that refuses `response_format` gets the same request once more without it. Audio goes in as
 * `input_audio` (base64 + format from the mime type); checked against the live service on 2026-12-07: Transcribe's
 * 16 kHz mono 32 kbit/s AAC `.m4a`, sent as format `m4a` to `gemini-3.8-flash`, came back word for word in English and
 * in Burmese, its audio tokens counted. No temperature is sent: some models (GPT-5) take only their own.
 * [effort] (Settings: low / medium / high, read per call) goes in as `reasoning_effort`; a model that refuses it
 * gets the same request once more without it. [models] lists what the service offers now (`GET {baseUrl}/models`).
 */
class ChatCompletionsWire(
    private val http: HttpClient,
    private val baseUrl: String,
    private val service: String = CHATBOX,
    private val effort: () -> String? = { null },
) : JsonWire {
    override val noKey: String = "Add a $service license key in Settings"

    override fun body(prompt: String, schema: JsonSchema, system: String?, temperature: Double?, media: Pair<String, ByteArray>?): String =
        request(prompt, schema, system, media).toString()

    override fun partsBody(parts: List<WirePart>, schema: JsonSchema, system: String?, temperature: Double?, mediaResolution: String?): String =
        request(parts, schema, system).toString()

    /**
     * The extras ([EXTRA_EFFORT], [EXTRA_JSON]) each model refused in this app session: they are left out from its
     * next request on, so a refusal costs one extra request per session, not one per call.
     */
    private val refusedExtras = MutableStateFlow(emptyMap<String, Set<String>>())

    /** The extras [model] refused this session. */
    fun refusedExtras(model: String): Set<String> = refusedExtras.value[model].orEmpty()

    override suspend fun post(model: String, key: String, body: String): Attempt<JsonElement> {
        if (baseUrl.isBlank()) return Attempt.Fatal("not_set_up", "$service is not set up in config/models.json (chatbox.baseUrl)")
        val refused = refusedExtras(model)
        var reasoning = effort()?.trim()?.lowercase()?.takeIf { it in EFFORTS && EXTRA_EFFORT !in refused }
        var sent = if (EXTRA_JSON in refused) withoutJsonMode(body) else body
        var reply = send(model, key, sent, reasoning)
        // At most one retry per refused extra: first the effort, then JSON mode. 422 (unprocessable) is read like 400.
        while (reply is Reply.Answer && (reply.status == 400 || reply.status == 422)) {
            val why = reply.text
            reply = when {
                reasoning != null && EFFORT_REFUSED.containsMatchIn(why) -> {
                    reasoning = null
                    refuse(model, EXTRA_EFFORT)
                    send(model, key, sent, null)
                }
                FORMAT_REFUSED.containsMatchIn(why) && sent.endsWith("$JSON_MODE}") -> {
                    sent = withoutJsonMode(sent)
                    refuse(model, EXTRA_JSON)
                    send(model, key, sent, reasoning)
                }
                else -> break
            }
        }
        return finish(reply, model)
    }

    private fun refuse(model: String, extra: String) = refusedExtras.update { it + (model to (it[model].orEmpty() + extra)) }

    private fun withoutJsonMode(body: String) = if (body.endsWith("$JSON_MODE}")) body.removeSuffix("$JSON_MODE}") + "}" else body

    /**
     * The chat models the service offers now (`GET {baseUrl}/models`, the key sent when there is one), without
     * embedding, image and speech models; in the service's order.
     */
    suspend fun models(key: String?): AiResult<List<String>> {
        if (baseUrl.isBlank()) return AiResult.Failed("not_set_up", "$service is not set up in config/models.json (chatbox.baseUrl)")
        return try {
            val response = http.get("${baseUrl.trimEnd('/')}/models") {
                key?.trim()?.takeIf { it.isNotEmpty() }?.let { header(HttpHeaders.Authorization, "Bearer $it") }
            }
            val text = response.bodyAsText()
            if (response.status.value != 200) {
                return AiResult.Failed("http_${response.status.value}", errorText(response.status.value, parse(text)))
            }
            val ids = ((parse(text)?.get("data")) as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.str("id")?.trim() }
            val chat = chatModels(ids)
            if (chat.isEmpty()) AiResult.Failed("empty_response", "$service listed no chat models") else AiResult.Ok(chat)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AiResult.Failed("network", "Cannot reach $service: ${e.message ?: e::class.simpleName}")
        }
    }

    private suspend fun finish(reply: Reply, model: String): Attempt<JsonElement> = when (reply) {
        is Reply.Failed -> reply.attempt
        is Reply.Answer -> classify(reply.status, reply.text, reply.retryAfterMs, model)
    }

    private sealed interface Reply {
        data class Answer(val status: Int, val text: String, val retryAfterMs: Long?) : Reply
        data class Failed(val attempt: Attempt<Nothing>) : Reply
    }

    private suspend fun send(model: String, key: String, body: String, effort: String?): Reply {
        val extra = effort?.let { ",\"reasoning_effort\":${JsonPrimitive(it)}" }.orEmpty()
        val full = "{\"model\":${JsonPrimitive(model)}$extra," + body.removePrefix("{")
        val trace = coroutineContext[AiRunTiming]
        val start = TimeSource.Monotonic.markNow()
        val first = MutableStateFlow(false)
        val uploaded = MutableStateFlow(false)
        var statusSeen: Int? = null
        val requestedBytes = if (trace != null) full.encodeToByteArray().size.toLong() else null
        return try {
            val response = http.post("${baseUrl.trimEnd('/')}/chat/completions") {
                header(HttpHeaders.Authorization, "Bearer $key")
                contentType(ContentType.Application.Json)
                setBody(full)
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
            val retryAfter = response.headers[HttpHeaders.RetryAfter]?.trim()?.toDoubleOrNull()?.let { (it * 1000).toLong().coerceAtLeast(0) }
            Reply.Answer(response.status.value, response.bodyAsText(), retryAfter)
        } catch (e: CancellationException) {
            throw e
        } catch (e: HttpRequestTimeoutException) {
            Reply.Failed(Attempt.Unavailable("timeout", "$service: $model timed out"))
        } catch (e: SocketTimeoutException) {
            Reply.Failed(Attempt.Unavailable("timeout", "$service: $model timed out"))
        } catch (e: Exception) {
            Reply.Failed(NetworkFailure.attempt(service, e))
        } finally {
            trace?.add(AiTimingSample(AiTimingStage.RESPONSE, start.elapsedNow().inWholeMilliseconds, bytes = requestedBytes, httpStatus = statusSeen))
        }
    }

    internal suspend fun classify(status: Int, body: String, retryAfterMs: Long?, model: String): Attempt<JsonElement> =
        timedAiStage(AiTimingStage.PARSE) { classifyNow(status, body, retryAfterMs, model) }

    internal fun classifyNow(status: Int, body: String, retryAfterMs: Long?, model: String): Attempt<JsonElement> {
        if (status == 200) return success(body, model)
        val root = parse(body)
        val text = errorText(status, root)
        val code = ((root?.get("error") as? JsonObject)?.str("code")).orEmpty()
        val message = "$code $text"
        return when {
            status == 401 -> Attempt.Fatal("invalid_api_key", text)
            // Too long for the model's context window: every model gets the same request, the caller asks for less.
            (status == 400 || status == 413 || status == 422) && TOO_LONG.containsMatchIn(message) -> Attempt.Fatal("too_big", text)
            status == 402 -> Attempt.Fatal("no_points", text)
            // A per-minute limit is waited for, even when it says "quota"; a used-up plan is not.
            status == 429 && RATE_LIMITED.containsMatchIn(message) -> Attempt.Limited(retryAfterMs, text)
            (status == 403 || status == 429) && NO_POINTS.containsMatchIn(message) -> Attempt.Fatal("no_points", text)
            status == 404 -> Attempt.Unavailable(RetiredModels.MODEL_UNAVAILABLE, text)
            // Cannot hear audio: the next model is asked, and only the Transcribe chain puts this one last.
            (status == 400 || status == 403 || status == 422) && NO_AUDIO.containsMatchIn(message) -> Attempt.Unavailable(RetiredModels.NO_AUDIO, text)
            (status == 400 || status == 403 || status == 422) && MODEL_REFUSED.containsMatchIn(message) -> Attempt.Unavailable(RetiredModels.MODEL_UNAVAILABLE, text)
            status == 403 -> Attempt.Fatal("permission_denied", text)
            status == 413 -> Attempt.Fatal("too_big", "$service: the request is too big")
            status == 429 -> Attempt.Limited(retryAfterMs, text)
            status == 408 || status in 500..599 -> Attempt.Transient("http_$status", text)
            status == 400 || status == 422 -> Attempt.Fatal("bad_request", text)
            else -> Attempt.Fatal("http_$status", text)
        }
    }

    /**
     * "Chatbox AI: <why>" from an error answer: OpenAI's `error.message`, or Chatbox AI's own `error.detail` / `title`
     * (e.g. `{"error":{"code":"license_not_found","detail":"The license key you entered does not exist…"}}`).
     */
    private fun errorText(status: Int, root: JsonObject?): String {
        val error = root?.get("error")
        val e = error as? JsonObject
        val why = listOf(e?.str("message"), e?.str("detail"), e?.str("title"), (error as? JsonPrimitive)?.contentOrNull,
            root?.str("message"), root?.str("detail")).firstOrNull { !it.isNullOrBlank() } ?: "HTTP $status from $service"
        return "$service: $why"
    }

    private fun success(body: String, model: String): Attempt<JsonElement> {
        val root = parse(body) ?: return Attempt.Transient("invalid_response", "$service answer is not JSON")
        val choice = (root["choices"] as? JsonArray)?.firstOrNull() as? JsonObject
            ?: return Attempt.Transient("empty_response", "$service returned no answer ($model)")
        val finish = choice.str("finish_reason")
        val content = (choice["message"] as? JsonObject)?.get("content")
        val text = when (content) {
            is JsonPrimitive -> content.contentOrNull.orEmpty()
            is JsonArray -> content.mapNotNull { (it as? JsonObject)?.takeIf { p -> p.str("type") in setOf(null, "text", "output_text") }?.str("text") }.joinToString("")
            else -> ""
        }
        // Cut off at the output limit (reasoning counts too). Retrying the same request only repeats the cost.
        val truncated = finish == "length"
        if (text.isBlank()) {
            return if (finish == "content_filter") Attempt.Fatal(AiCodes.BLOCKED, "Answer blocked: content_filter")
            else if (truncated) Attempt.Fatal(AiCodes.OUTPUT_TRUNCATED, "$service used its whole output limit before answering (finish_reason=length)")
            else Attempt.Transient("empty_response", "$service returned no text (finish_reason=$finish)")
        }
        val value = jsonIn(text) ?: return if (truncated) {
            Attempt.Fatal(AiCodes.OUTPUT_TRUNCATED, "$service's answer was cut off at its output limit (finish_reason=length)")
        } else Attempt.Transient("invalid_json", "Model output is not valid JSON (finish_reason=$finish)")
        val usage = root["usage"] as? JsonObject
        val reasoning = (usage?.get("completion_tokens_details") as? JsonObject)?.int("reasoning_tokens")
        val cached = (usage?.get("prompt_tokens_details") as? JsonObject)?.int("cached_tokens")
        return Attempt.Success(value, usage?.int("prompt_tokens"), usage?.int("completion_tokens"), reasoning, cachedTokens = cached)
    }

    companion object {
        const val CHATBOX = "Chatbox AI"

        /** The `reasoning_effort` values Settings offers; anything else (or none) sends no effort. */
        val EFFORTS = listOf("low", "medium", "high")

        /** A refused `reasoning_effort` ([refusedExtras]). */
        const val EXTRA_EFFORT = "effort"

        /** A refused JSON mode, `response_format` ([refusedExtras]). */
        const val EXTRA_JSON = "json"

        /** The chat models in [ids]: no embedding, image, speech or moderation models; blank and repeated ids dropped. */
        fun chatModels(ids: List<String>): List<String> =
            ids.map { it.trim() }.filter { it.isNotEmpty() && !NOT_CHAT.containsMatchIn(it) }.distinct()

        private val NOT_CHAT = Regex("embedding|image|seedream|nano-banana|dall-e|tts|whisper|transcribe|moderation|rerank", RegexOption.IGNORE_CASE)

        /** Follows the prompt of a text request, then the JSON Schema; also used by the Manual AI path. */
        internal const val SCHEMA_NOTE = "\n\nAnswer with only one JSON value (no markdown, no other text) that matches this JSON Schema:\n"

        /** Always the last key of [request], so a refused `response_format` can be cut off the built body. */
        private const val JSON_MODE = ",\"response_format\":{\"type\":\"json_object\"}"

        internal fun request(prompt: String, schema: JsonSchema, system: String?, media: Pair<String, ByteArray>?): JsonObject = buildJsonObject {
            val text = "$prompt$SCHEMA_NOTE${schema.json}"
            putJsonArray("messages") {
                if (!system.isNullOrBlank()) addJsonObject { put("role", "system"); put("content", system) }
                addJsonObject {
                    put("role", "user")
                    if (media == null) {
                        put("content", text)
                    } else {
                        putJsonArray("content") {
                            addJsonObject {
                                put("type", "input_audio")
                                putJsonObject("input_audio") {
                                    put("data", Base64.encode(media.second))
                                    put("format", audioFormat(media.first))
                                }
                            }
                            addJsonObject { put("type", "text"); put("text", text) }
                        }
                    }
                }
            }
            putJsonObject("response_format") { put("type", "json_object") }
        }

        /** [parts] in order as `text` / `input_audio` content; the JSON Schema note follows the last text. */
        internal fun request(parts: List<WirePart>, schema: JsonSchema, system: String?): JsonObject = buildJsonObject {
            val last = parts.indexOfLast { it is WirePart.Text }
            putJsonArray("messages") {
                if (!system.isNullOrBlank()) addJsonObject { put("role", "system"); put("content", system) }
                addJsonObject {
                    put("role", "user")
                    putJsonArray("content") {
                        parts.forEachIndexed { i, part ->
                            when (part) {
                                is WirePart.Media -> addJsonObject {
                                    put("type", "input_audio")
                                    putJsonObject("input_audio") {
                                        put("data", Base64.encode(part.bytes))
                                        put("format", audioFormat(part.mime))
                                    }
                                }
                                is WirePart.FileRef -> throw IllegalArgumentException("A file uploaded to Gemini cannot be sent to an OpenAI-compatible service")
                                is WirePart.Text -> addJsonObject {
                                    put("type", "text")
                                    put("text", if (i == last) "${part.text}$SCHEMA_NOTE${schema.json}" else part.text)
                                }
                            }
                        }
                    }
                }
            }
            putJsonObject("response_format") { put("type", "json_object") }
        }

        /** `input_audio.format` for a mime type: wav, mp3, m4a (`audio/mp4`), aac, ogg, flac, else the subtype. */
        internal fun audioFormat(mime: String): String = when (val m = mime.lowercase().substringBefore(';').trim()) {
            "audio/wav", "audio/x-wav", "audio/wave", "audio/vnd.wave" -> "wav"
            "audio/mp3", "audio/mpeg" -> "mp3"
            "audio/mp4", "audio/m4a", "audio/x-m4a" -> "m4a"
            else -> m.substringAfter('/')
        }

        /** The JSON in a model's text: as is, inside a ```json fence, or from the first `{`/`[` to the last `}`/`]`. */
        internal fun jsonIn(text: String): JsonElement? {
            val t = text.trim()
            parseElement(t)?.let { return it }
            FENCE.find(t)?.groupValues?.get(1)?.let { inner -> parseElement(inner.trim())?.let { return it } }
            val open = t.indexOfFirst { it == '{' || it == '[' }
            val close = t.indexOfLast { it == '}' || it == ']' }
            return if (open in 0 until close) parseElement(t.substring(open, close + 1)) else null
        }

        private val FENCE = Regex("```(?:json)?\\s*([\\s\\S]*?)```", RegexOption.IGNORE_CASE)
        private val FORMAT_REFUSED = Regex("response_format|json_object|json mode", RegexOption.IGNORE_CASE)
        private val EFFORT_REFUSED = Regex("reasoning|effort", RegexOption.IGNORE_CASE)
        /**
         * The model itself is missing or not in the plan (not every error that names "model"): the next model asks.
         * Not a bare "does not support": a text model that cannot hear audio ([NO_AUDIO]) or take an extra is not missing.
         */
        private val MODEL_REFUSED = Regex(
            "model_not_found|no such model|(unknown|invalid|unsupported) model|" +
                "model\\b.{0,80}?\\b(not found|not available|unavailable|not supported|does not exist|doesn't exist|not accessible|" +
                "not in your plan|not included|not allowed|not permitted|no access|deprecated|retired|disabled)",
            RegexOption.IGNORE_CASE,
        )
        /** "This model does not support audio input" (or `input_audio`, or the audio modality) in any wording seen. */
        private val NO_AUDIO = Regex(
            "(does not|doesn't|do not|don't|cannot|can't) (support|accept|handle|process)[^.]{0,60}?(audio|input_audio|modalit)|" +
                "(audio|input_audio)[^.]{0,60}?(not supported|unsupported|not allowed)",
            RegexOption.IGNORE_CASE,
        )
        private val NO_POINTS = Regex(
            "insufficient[_ ](quota|balance|credits?|points|funds)|exceeded your (current )?quota|quota exceeded|points|credit|balance|" +
                "expired|subscription",
            RegexOption.IGNORE_CASE,
        )
        private val RATE_LIMITED = Regex(
            "rate[_ ]?limit|too many requests|requests? per (second|minute)|per[_ ]minute|\\b[rt]pm\\b|slow down|concurren",
            RegexOption.IGNORE_CASE,
        )
        private val TOO_LONG = Regex(
            "context_length_exceeded|context (length|window)|maximum context|prompt is too long|input is too long|too many (input )?tokens|" +
                "token limit|tokens? exceed|exceeds? the (maximum|max) (number of )?tokens|reduce the length",
            RegexOption.IGNORE_CASE,
        )
        private val LENIENT = Json { ignoreUnknownKeys = true }

        private fun parse(text: String): JsonObject? = parseElement(text) as? JsonObject

        private fun parseElement(text: String): JsonElement? = try {
            LENIENT.parseToJsonElement(text)
        } catch (e: Exception) {
            null
        }

        private fun JsonObject.str(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull
        private fun JsonObject.int(key: String) = (this[key] as? JsonPrimitive)?.intOrNull
    }
}
