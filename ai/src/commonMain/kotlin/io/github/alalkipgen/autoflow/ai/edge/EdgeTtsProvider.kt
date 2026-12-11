package io.github.alalkipgen.autoflow.ai.edge

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.Availability
import io.github.alalkipgen.autoflow.ai.TtsCapabilities
import io.github.alalkipgen.autoflow.ai.TtsProvider
import io.github.alalkipgen.autoflow.ai.Usage
import io.github.alalkipgen.autoflow.ai.VoiceRef
import io.github.alalkipgen.autoflow.ai.codec.ByteSink
import io.github.alalkipgen.autoflow.ai.codec.Wav
import io.github.alalkipgen.autoflow.ai.config.EdgeTtsConfig
import io.github.alalkipgen.autoflow.core.audio.WavWords
import io.github.alalkipgen.autoflow.core.text.TimedWord
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlin.random.Random
import kotlin.time.Clock

/** One frame the Edge service sent: text (`Path:turn.start`, `Path:turn.end`, …) or binary (`Path:audio` + mp3). */
sealed interface EdgeFrame {
    data class Text(val text: String) : EdgeFrame
    class Binary(val bytes: ByteArray) : EdgeFrame
}

/**
 * One synthesis turn: connect to [url] with [headers], send [frames] as text, return what arrived up to and including
 * `Path:turn.end`. Failures: `http_403` (refused), `http_5xx`, `timeout`, `network`. [KtorEdgeSocket] in the app;
 * tests use recorded frames.
 */
fun interface EdgeSocket {
    suspend fun turn(url: String, headers: Map<String, String>, frames: List<String>): AiResult<List<EdgeFrame>>
}

/**
 * Microsoft Edge "Read aloud" voices: free, no API key, only the text is sent. The service
 * answers mp3 only, so [mp3ToWav] (ffmpeg, from the host) turns it into the PCM WAV every [TtsProvider] returns.
 * Unofficial: any refusal is a normal provider error; the voice lock never switches to Gemini by itself. Word boundaries
 * are asked for and kept in the WAV ([words], `WavWords`).
 * [style] (the tone sentence) is not used: Edge voices have no style prompt. A turn that timed out, lost its connection
 * or met a server error (5xx) is asked once more, on a new connection after 0.5–1.5 s ([pause]), before the job pauses;
 * a refusal (403) is not. One connection a line, as Edge's own client: a socket is never kept for the next line.
 */
class EdgeTtsProvider(
    private val config: EdgeTtsConfig,
    private val socket: EdgeSocket,
    private val mp3ToWav: suspend (ByteArray) -> ByteArray?,
    private val nowMs: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    private val random: Random = Random.Default,
    private val pause: suspend (Long) -> Unit = { delay(it) },
) : TtsProvider {
    override val capabilities = TtsCapabilities(replication = Availability.UNAVAILABLE, burmese = true)

    override suspend fun speak(text: String, voice: VoiceRef, lang: String, style: String?, lockedModel: String?): AiResult<ByteArray> {
        if (!config.available) return AiResult.Failed("edge_not_configured", "Edge voices are not set up in config/models.json")
        if (text.isBlank()) return AiResult.Failed("empty_text", "There is no text to speak")
        if (config.voices.none { it.id == voice.id }) return AiResult.Failed("unknown_voice", "\"${voice.id}\" is not an Edge voice")
        val escaped = escape(text.trim())
        if (escaped.encodeToByteArray().size > config.maxTextBytes) return AiResult.Failed("text_too_long", "This text is too long for one Edge request")
        val started = nowMs()
        val frames = when (val r = turn(voice.id, escaped)) {
            is AiResult.Ok -> r.value
            is AiResult.Failed -> return r
            is AiResult.RateLimited -> return r
            is AiResult.Deferred -> return r
        }
        val mp3 = audio(frames)
        if (mp3.isEmpty()) return AiResult.Failed("empty_response", "Edge sent no audio")
        val wav = mp3ToWav(mp3) ?: return AiResult.Failed("no_mp3_decoder", "Edge voices need ffmpeg to read their audio")
        if (Wav.parse(wav) == null) return AiResult.Failed("invalid_audio", "Edge audio cannot be read")
        // Word timing: the voice's own word boundaries travel inside the take (WavWords).
        return AiResult.Ok(WavWords.embed(wav, words(frames)), Usage(config.model, latencyMs = nowMs() - started))
    }

    /** One turn on a new connection; a blip ([blip]) is asked once more after a short random wait. */
    private suspend fun turn(voice: String, escaped: String): AiResult<List<EdgeFrame>> {
        suspend fun once(): AiResult<List<EdgeFrame>> {
            val now = nowMs()
            return socket.turn(url(now), headers(), listOf(configFrame(now), ssmlFrame(now, voice, escaped)))
        }
        val first = once()
        if (first !is AiResult.Failed || !blip(first.code)) return first
        pause(RETRY_MIN_MS + random.nextLong(RETRY_SPREAD_MS))
        return once()
    }

    internal fun url(nowMs: Long): String =
        "${config.endpoint}?TrustedClientToken=${config.trustedClientToken}&ConnectionId=${hex()}" +
            "&Sec-MS-GEC=${EdgeToken.secMsGec(nowMs / 1000, config.trustedClientToken)}&Sec-MS-GEC-Version=${config.secMsGecVersion}"

    internal fun headers(): Map<String, String> = linkedMapOf(
        "Pragma" to "no-cache",
        "Cache-Control" to "no-cache",
        "Origin" to config.origin,
        "User-Agent" to config.userAgent,
        "Accept-Language" to "en-US,en;q=0.9",
        "Cookie" to "muid=${hex().uppercase()};",
    )

    private fun configFrame(nowMs: Long): String =
        "X-Timestamp:${timestamp(nowMs)}\r\nContent-Type:application/json; charset=utf-8\r\nPath:speech.config\r\n\r\n" +
            "{\"context\":{\"synthesis\":{\"audio\":{\"metadataoptions\":{\"sentenceBoundaryEnabled\":\"true\",\"wordBoundaryEnabled\":\"true\"}," +
            "\"outputFormat\":\"${config.outputFormat}\"}}}}\r\n"

    private fun ssmlFrame(nowMs: Long, voice: String, escaped: String): String =
        // The trailing "Z" after the timestamp is what Edge itself sends.
        "X-RequestId:${hex()}\r\nContent-Type:application/ssml+xml\r\nX-Timestamp:${timestamp(nowMs)}Z\r\nPath:ssml\r\n\r\n" +
            "<speak version='1.0' xmlns='http://www.w3.org/2001/10/synthesis' xml:lang='en-US'><voice name='$voice'>" +
            "<prosody pitch='+0Hz' rate='+0%' volume='+0%'>$escaped</prosody></voice></speak>"

    private fun hex(): String = (0 until 16).joinToString("") { random.nextInt(256).toString(16).padStart(2, '0') }

    companion object {
        /** The wait before the one more ask: 0.5 s plus up to 1 s at random, so many voices do not ask again at once. */
        const val RETRY_MIN_MS = 500L
        const val RETRY_SPREAD_MS = 1_000L

        /** A failure that may be gone a second later: a timeout, a lost connection, a server error. */
        fun blip(code: String): Boolean = code == "timeout" || code == "network" || code.startsWith("http_5")

        /** The mp3 bytes of every `Path:audio` binary frame, in order (2-byte big-endian header length, header, data). */
        fun audio(frames: List<EdgeFrame>): ByteArray {
            val out = ByteSink(frames.sumOf { (it as? EdgeFrame.Binary)?.bytes?.size ?: 0 })
            frames.filterIsInstance<EdgeFrame.Binary>().forEach { f ->
                val b = f.bytes
                if (b.size < 2) return@forEach
                val headerLength = ((b[0].toInt() and 0xFF) shl 8) or (b[1].toInt() and 0xFF)
                if (2 + headerLength > b.size) return@forEach
                if (!b.copyOfRange(2, 2 + headerLength).decodeToString().contains("Path:audio\r\n")) return@forEach
                out.bytes(b, 2 + headerLength, b.size)
            }
            return out.toByteArray()
        }

        /**
         * The `WordBoundary` entries of every `Path:audio.metadata` frame, in order: Offset and Duration are in 100 ns
         * ticks from the start of the audio. Anything else (sentence boundaries, unreadable JSON) is left out.
         */
        fun words(frames: List<EdgeFrame>): List<TimedWord> = frames.filterIsInstance<EdgeFrame.Text>()
            .filter { it.text.contains("Path:audio.metadata") }
            .flatMap { f ->
                val json = f.text.substringAfter("\r\n\r\n", "")
                val root = runCatching { Json.parseToJsonElement(json).jsonObject }.getOrNull() ?: return@flatMap emptyList()
                (root["Metadata"] as? JsonArray).orEmpty().mapNotNull { m ->
                    val o = m as? JsonObject ?: return@mapNotNull null
                    if ((o["Type"] as? JsonPrimitive)?.content != "WordBoundary") return@mapNotNull null
                    val data = o["Data"] as? JsonObject ?: return@mapNotNull null
                    val offset = (data["Offset"] as? JsonPrimitive)?.longOrNull ?: return@mapNotNull null
                    val duration = (data["Duration"] as? JsonPrimitive)?.longOrNull ?: 0
                    val text = ((data["text"] as? JsonObject)?.get("Text") as? JsonPrimitive)?.content ?: return@mapNotNull null
                    TimedWord(offset / 10_000, duration / 10_000, text)
                }
            }

        /** XML-escaped, with the control characters Edge rejects turned into spaces. */
        fun escape(text: String): String = buildString {
            text.forEach { c ->
                when {
                    c == '&' -> append("&amp;")
                    c == '<' -> append("&lt;")
                    c == '>' -> append("&gt;")
                    c == '"' -> append("&quot;")
                    c == '\'' -> append("&apos;")
                    c.code < 32 && c != '\n' -> append(' ')
                    else -> append(c)
                }
            }
        }

        private val DAYS = listOf("Thu", "Fri", "Sat", "Sun", "Mon", "Tue", "Wed")
        private val MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

        /** `Thu Nov 20 2026 16:16:00 GMT+0000 (Coordinated Universal Time)`, as Edge's JavaScript `Date.toString()`. */
        fun timestamp(nowMs: Long): String {
            val secs = nowMs.floorDiv(1000)
            val days = secs.floorDiv(86_400)
            val sod = secs - days * 86_400
            // Civil date from days since 1970-01-01 (H. Hinnant).
            val z = days + 719_468
            val era = z.floorDiv(146_097)
            val doe = z - era * 146_097
            val yoe = (doe - doe / 1460 + doe / 36_524 - doe / 146_096) / 365
            val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
            val mp = (5 * doy + 2) / 153
            val d = doy - (153 * mp + 2) / 5 + 1
            val m = if (mp < 10) mp + 3 else mp - 9
            val y = yoe + era * 400 + if (m <= 2) 1 else 0
            fun two(v: Long) = v.toString().padStart(2, '0')
            return "${DAYS[days.mod(7)]} ${MONTHS[(m - 1).toInt()]} ${two(d)} $y ${two(sod / 3600)}:${two(sod / 60 % 60)}:${two(sod % 60)} " +
                "GMT+0000 (Coordinated Universal Time)"
        }
    }
}
