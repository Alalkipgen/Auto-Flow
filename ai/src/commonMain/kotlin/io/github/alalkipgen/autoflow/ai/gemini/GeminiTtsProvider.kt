package io.github.alalkipgen.autoflow.ai.gemini

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.Availability
import io.github.alalkipgen.autoflow.ai.TtsCapabilities
import io.github.alalkipgen.autoflow.ai.TtsProvider
import io.github.alalkipgen.autoflow.ai.VoiceRef
import io.github.alalkipgen.autoflow.ai.codec.Wav
import io.github.alalkipgen.autoflow.ai.retry.Attempt
import io.github.alalkipgen.autoflow.ai.retry.ModelChain
import io.github.alalkipgen.autoflow.ai.retry.RetiredModels
import io.ktor.client.HttpClient
import kotlin.io.encoding.Base64
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Gemini TTS: one prebuilt voice per request. [allCandidates] = every model entry from `config/models.json`
 * `tts.candidates`. On each [speak] call, only models that declare the requested language are tried (voice lock
 * language filter, voice lock). The answer is always returned as a WAV file: Gemini 3.8 sends a complete WAV, older
 * models sent headerless 16-bit PCM (24 kHz mono), which is wrapped here.
 */
class GeminiTtsProvider(
    private val http: HttpClient,
    private val apiKey: suspend () -> String?,
    /** All TTS candidates from config — language filtering happens per [speak] call. */
    private val allCandidates: List<io.github.alalkipgen.autoflow.ai.config.TtsCandidate>,
    override val capabilities: TtsCapabilities = TtsCapabilities(replication = Availability.UNAVAILABLE),
    private val chain: ModelChain = ModelChain(),
    private val baseUrl: String = GeminiTextProvider.DEFAULT_BASE_URL,
    /**
     * Voice lock: when non-null, [speak] uses ONLY this model — never falls back to
     * another candidate. On failure the call returns an error; the job pauses visibly rather than
     * silently switching to a different model or voice (docs/specs/movie-recap.md: "No automatic model or voice
     * change, ever").
     */
    val lockedModel: String? = null,
) : TtsProvider {
    override suspend fun speak(text: String, voice: VoiceRef, lang: String, style: String?, lockedModel: String?): AiResult<ByteArray> = chain.reading { speakOnce(text, voice, lang, style, lockedModel) }

    private suspend fun speakOnce(text: String, voice: VoiceRef, lang: String, style: String?, lockedModel: String?): AiResult<ByteArray> {
        val key = apiKey()?.trim().orEmpty()
        if (key.isEmpty()) return AiResult.Failed("no_api_key", "Add a Gemini API key in Settings")
        if (text.isBlank()) return AiResult.Failed("empty_text", "There is no text to speak")
        // Voice lock: exactly one model per call — the lock, or with no lock (blank = none) the
        // default lock = the first candidate that speaks [lang]. 429 / 5xx retry that model only (model fallback backoff),
        // 404 fails; never another model or voice ("No automatic model or voice change, ever").
        val model = resolveModel(allCandidates, lang, lockedModel ?: this.lockedModel) ?: return AiResult.Failed(
            "no_tts_model_for_lang",
            "No TTS model in config/models.json supports language \"$lang\"",
        )
        return chain.run(listOf(model), key) { model, k ->
            speakOnce(model, k, text, voice, style)
        }.let { r ->
            // A voice model that is gone is never swapped for another (the voice would change): the user picks.
            if (r is AiResult.Failed && r.code == RetiredModels.MODEL_UNAVAILABLE) AiResult.Failed(r.code, "$model is no longer available. $PICK_VOICE") else r
        }
    }

    private suspend fun speakOnce(model: String, key: String, text: String, voice: VoiceRef, style: String?): Attempt<ByteArray> {
        val body = GeminiWire.speechRequest(model, text.trim(), voice.id, style).toString()
        return when (val a: Attempt<JsonElement> = GeminiWire.post(http, baseUrl, model, key, body, audio = true)) {
            is Attempt.Success -> wav(a.value)?.let { a.carrying(it) }
                ?: Attempt.Transient("invalid_audio", "$model returned audio that cannot be read")
            is Attempt.Transient -> a
            is Attempt.Limited -> a
            is Attempt.Unavailable -> a
            is Attempt.Fatal -> a
        }
    }

    companion object {
        /** The one model a [speak] call may use: a non-blank [lock], else the first candidate that speaks [lang]. */
        fun resolveModel(candidates: List<io.github.alalkipgen.autoflow.ai.config.TtsCandidate>, lang: String, lock: String?): String? =
            lock?.takeIf { it.isNotBlank() } ?: candidates.firstOrNull { it.speaksLanguage(lang) }?.id

        /** What a voice model that is gone asks of the user (no automatic voice change). */
        const val PICK_VOICE = "Pick another voice in Change voice… — the new voice will sound different."

        /** Gemini TTS raw PCM rate. */
        const val PCM_RATE = 24_000
        /** PCM sample rates a voice answer may name (8–96 kHz). */
        val PCM_RATES = 8_000..96_000

        /** `{mimeType, data}` → WAV bytes; null when the data is not base64 or not audio. */
        internal fun wav(inline: JsonElement): ByteArray? {
            val o = inline as? JsonObject ?: return null
            val data = (o["data"] as? JsonPrimitive)?.contentOrNull ?: return null
            val bytes = try {
                Base64.decode(data)
            } catch (e: IllegalArgumentException) {
                return null
            }
            if (bytes.isEmpty()) return null
            if (Wav.parse(bytes) != null) return bytes
            val mime = (o["mimeType"] as? JsonPrimitive)?.contentOrNull.orEmpty().lowercase()
            if (!mime.startsWith("audio/l16") && !mime.startsWith("audio/pcm")) return null
            // A rate a voice never has (0, or one whose byte rate overflows the header) is read as Gemini's own 24 kHz.
            val rate = Regex("rate=(\\d+)").find(mime)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it in PCM_RATES } ?: PCM_RATE
            val samples = ShortArray(bytes.size / 2) { i -> ((bytes[2 * i].toInt() and 0xFF) or (bytes[2 * i + 1].toInt() shl 8)).toShort() }
            return Wav.pcm16Mono(samples, rate)
        }
    }
}
