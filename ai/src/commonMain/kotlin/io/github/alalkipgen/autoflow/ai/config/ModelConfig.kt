package io.github.alalkipgen.autoflow.ai.config

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.Availability
import io.github.alalkipgen.autoflow.ai.usage.CostRates
import io.github.alalkipgen.autoflow.core.model.Ratio
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * `config/models.json` (specs/ai-providers.md, D-10). Model ids, quotas and credit costs are data, never code.
 * Values are hints: the loader is lenient, and callers must behave correctly when they are wrong or missing.
 */
@Serializable
@SerialName("ModelConfig")
data class ModelConfig(
    val text: TextModels = TextModels(),
    val image: ImageModels = ImageModels(),
    val tts: TtsModels = TtsModels(),
    val flow: FlowHints = FlowHints(),
    /** F-4 (D-93): the second AI service for text and transcription, paid with a Chatbox AI license key. */
    val chatbox: ChatboxConfig = ChatboxConfig(),
    /** P11-3 / next-level §6.10: rates for the cost range shown before a run. */
    val cost: CostRates = CostRates(),
    /** P13-2 / next-level §9: Watch Mode's upload and how the AI looks at the video. */
    val watch: WatchModels = WatchModels(),
) {
    companion object {
        private val json = Json { ignoreUnknownKeys = true; isLenient = true }

        /** Parses the file text. Unknown ratios and placeholder ids such as `"..."` are dropped, not fatal. */
        fun parse(text: String): AiResult<ModelConfig> = try {
            val config = json.decodeFromString(serializer(), text)
            AiResult.Ok(
                config.copy(
                    text = config.text.copy(candidates = clean(config.text.candidates)),
                    image = config.image.copy(candidates = clean(config.image.candidates)),
                    tts = config.tts,  // TtsCandidate ids are validated by the JSON deserializer
                    chatbox = config.chatbox.copy(text = clean(config.chatbox.text), transcribe = clean(config.chatbox.transcribe)),
                    watch = config.watch.safe(),
                ),
            )
        } catch (e: IllegalArgumentException) { // includes SerializationException
            AiResult.Failed("invalid_config", "config/models.json: ${e.message}")
        }

        private fun clean(ids: List<String>) = ids.map { it.trim() }.filter { id -> id.any { it.isLetterOrDigit() } }.distinct()
    }
}

/**
 * Chatbox AI (F-4, D-93): an OpenAI-compatible API at [baseUrl] whose key is the Chatbox AI license key (a paid plan;
 * every call uses its points). [text] and [transcribe] are model chains like `text.candidates`; Transcribe sends audio,
 * so its models must take audio input (empty = [text]).
 */
@Serializable
@SerialName("ChatboxConfig")
data class ChatboxConfig(
    val baseUrl: String = "",
    val text: List<String> = emptyList(),
    val transcribe: List<String> = emptyList(),
    /** Where the owner finds the license key. */
    val keyUrl: String = "",
) {
    val available: Boolean get() = baseUrl.isNotBlank() && text.isNotEmpty()
    val transcribeModels: List<String> get() = transcribe.ifEmpty { text }
}

/**
 * Watch Mode (P13-2, D-172). [mediaResolution] goes to Gemini's `generationConfig.mediaResolution`; [tokensPerFrame] is
 * what one video frame costs at each resolution (the cost range, §6.10). The proxy is uploaded [chunkBytes] per request
 * (a multiple of 256 KiB, as the resumable protocol wants); the uploaded file must turn ACTIVE within
 * [activeTimeoutSeconds], checked every [pollSeconds]; a copy within [expiryMarginMinutes] of its expiry (Gemini keeps a
 * file 48 h) is uploaded again rather than used.
 */
@Serializable
@SerialName("WatchModels")
data class WatchModels(
    val mediaResolution: String = LOW,
    val tokensPerFrame: Map<String, Int> = mapOf(LOW to 66, "MEDIA_RESOLUTION_MEDIUM" to 258, "MEDIA_RESOLUTION_HIGH" to 258),
    val chunkBytes: Long = 8L * 1024 * 1024,
    val activeTimeoutSeconds: Int = 300,
    val pollSeconds: Int = 5,
    val expiryMarginMinutes: Int = 60,
    /** P13-0b (D-180): the levers under test, each off by default (= the requests as before); only the watch bench turns them on. */
    val levers: WatchLevers = WatchLevers(),
    /**
     * P13-0b T1: per model of the watch chain, what its watch requests ask to think while [WatchLevers.thinking] is on —
     * a `thinkingLevel` ("minimal", "low" …), `budget:<n>` (`thinkingBudget`, the Gemini 2.5 models) or `none` (nothing
     * is sent: the model's default). A model not listed counts as `none`. Data, like the model ids (D-10).
     */
    val thinking: Map<String, String> = emptyMap(),
) {
    /** Tokens one frame costs at [mediaResolution] (an unknown name counts as the default resolution's 258). */
    val frameTokens: Int get() = tokensPerFrame[mediaResolution] ?: 258

    /** The thinking a watch request to a model asks for, or null while [WatchLevers.thinking] is off (nothing sent, as before). */
    val thinkingByModel: ((String) -> WatchThinking)? get() = if (!levers.thinking) null else { model -> WatchThinking.parse(thinking[model]) }

    /** Wrong or extreme file values never make a request per byte, a chunk of a whole movie or an endless wait. */
    fun safe() = copy(
        chunkBytes = chunkBytes.coerceIn(CHUNK_UNIT, 64L * 1024 * 1024) / CHUNK_UNIT * CHUNK_UNIT,
        activeTimeoutSeconds = activeTimeoutSeconds.coerceIn(10, 3_600),
        pollSeconds = pollSeconds.coerceIn(1, 60),
        expiryMarginMinutes = expiryMarginMinutes.coerceIn(0, 24 * 60),
    )

    companion object {
        const val LOW = "MEDIA_RESOLUTION_LOW"
        const val CHUNK_UNIT = 256L * 1024
    }
}

/**
 * P13-0b (D-180): switches for the cheaper-watching levers, each off by default so the app asks exactly as before; the
 * watch bench turns them on to measure them (D-173: a lever is benched before it becomes the default). [thinking] = T1,
 * the per-model [WatchModels.thinking] in watch requests; [repairByKind] = T2, a beat repair is made in code, without the
 * video (`docs/prompts/watch-repair.md`) or with it, by what the problem needs; [edgeByFps] = T3, a beat may reach one
 * frame interval of the request fps past its window ([io.github.alalkipgen.autoflow.core.watch.BeatRules.edgeMs]).
 */
@Serializable
@SerialName("WatchLevers")
data class WatchLevers(val thinking: Boolean = false, val repairByKind: Boolean = false, val edgeByFps: Boolean = false)

/**
 * P13-0b T1: what one watch request asks Gemini to think (`generationConfig.thinkingConfig`), parsed from
 * [WatchModels.thinking]; [label] is how a request records it.
 */
sealed interface WatchThinking {
    val label: String

    /** `thinkingLevel` (Gemini 3 and later). */
    data class Level(val level: String) : WatchThinking {
        override val label: String get() = level
    }

    /** `thinkingBudget` in tokens (Gemini 2.5; 0 = off where the model allows it). */
    data class Budget(val tokens: Int) : WatchThinking {
        override val label: String get() = "$BUDGET$tokens"
    }

    /** Nothing is sent: the model thinks as it does by default (it cannot be changed, or the model is not listed). */
    data object Default : WatchThinking {
        override val label: String get() = NONE
    }

    companion object {
        const val NONE = "none"
        const val BUDGET = "budget:"

        /** `minimal` → a level, `budget:0` → a budget, `none` / empty / anything else → [Default] (never a guessed setting). */
        fun parse(text: String?): WatchThinking {
            val t = text?.trim().orEmpty()
            return when {
                t.startsWith(BUDGET, ignoreCase = true) -> t.drop(BUDGET.length).trim().toIntOrNull()?.takeIf { it >= -1 }?.let(::Budget) ?: Default
                t.isEmpty() || t.equals(NONE, ignoreCase = true) -> Default
                t.all { it.isLetter() } -> Level(t.lowercase())
                else -> Default
            }
        }
    }
}

/** Stage model chain: tried in order at every stage call (D-15). The first entry is the default. */
@Serializable
@SerialName("TextModels")
data class TextModels(
    val candidates: List<String> = emptyList(),
    /** D-133: how ✨ Write script splits a long recap into parts (hints; clamped by [RecapScriptChunking.safe]). */
    val recapScript: RecapScriptChunking = RecapScriptChunking(),
)

/**
 * D-133. A recap whose picked scenes last at most [singleMaxSeconds] is written in one request (as before);
 * a longer one in consecutive parts of at most [chunkSeconds] of scenes, each told the last [contextBlocks]
 * finished texts. A part cut off at the output limit or timed out is halved and asked again.
 *
 * D-135: [chunkSeconds] is only the first guess. Once real answers are timed (`ScriptPace`), parts are sized so one
 * request is predicted to take [targetSeconds] (well inside the 120 s attempt timeout), and a recap within
 * [singleMaxSeconds] stays one request only while it is predicted to take at most 1.5 × [targetSeconds].
 */
@Serializable
@SerialName("RecapScriptChunking")
data class RecapScriptChunking(
    val singleMaxSeconds: Int = 600,
    val chunkSeconds: Int = 300,
    val contextBlocks: Int = 2,
    val targetSeconds: Int = 50,
) {
    /** Wrong or extreme file values never make a request per scene or one request for a whole feature film. */
    fun safe() = RecapScriptChunking(
        singleMaxSeconds.coerceIn(60, 3_600),
        chunkSeconds.coerceIn(60, 1_800),
        contextBlocks.coerceIn(0, 6),
        targetSeconds.coerceIn(20, 100),
    )
}

/** [provider]: `"manual"` (D-14, default) or `"gemini"` (capability-gated by a quota probe). */
@Serializable
@SerialName("ImageModels")
data class ImageModels(
    val provider: String = MANUAL,
    val candidates: List<String> = emptyList(),
    val ratios: List<String> = listOf("16:9", "9:16", "1:1", "4:5"),
    /** Opened by the manual path after the prompt is copied. */
    val manualUrl: String = "https://aistudio.google.com/",
) {
    /** Ratios the image path accepts; unknown labels are ignored. */
    val supportedRatios: List<Ratio> get() = ratios.mapNotNull { label -> Ratio.entries.firstOrNull { it.label == label } }

    companion object {
        const val MANUAL = "manual"
        const val GEMINI = "gemini"
    }
}

/**
 * One TTS model candidate from `config/models.json` `tts.candidates`.
 * [langs] = BCP-47 language codes this model can speak (voice lock language filter).
 */
@Serializable
@SerialName("TtsCandidate")
data class TtsCandidate(
    val id: String,
    val langs: List<String> = emptyList(),
) {
    /** True when this candidate can speak [lang] (BCP-47, e.g. "my", "en"). Empty [langs] = no language declared. */
    fun speaksLanguage(lang: String): Boolean = langs.any { it.equals(lang, ignoreCase = true) }
}

@Serializable
@SerialName("TtsModels")
data class TtsModels(
    /** Candidates with per-language declarations; replaces the old bare-string list (voice lock, D-35). */
    val candidates: List<TtsCandidate> = emptyList(),
    val replication: String = "unknown",
    /** Edge "Read aloud" voices (V-1b, D-86); empty = not offered. */
    val edge: EdgeTtsConfig = EdgeTtsConfig(),
) {
    /** Model ids that can speak [lang]; preserves declaration order. */
    fun chainFor(lang: String): List<String> = candidates.filter { it.speaksLanguage(lang) }.map { it.id }

    /** All model ids, regardless of language (used when language is unknown). */
    val allIds: List<String> get() = candidates.map { it.id }

    val replicationAvailability: Availability
        get() = when (replication.lowercase()) {
            "yes", "true", "available" -> Availability.AVAILABLE
            "no", "false", "unavailable" -> Availability.UNAVAILABLE
            else -> Availability.UNKNOWN
        }
}

/**
 * `tts.edge` (D-86): the unofficial Microsoft Edge "Read aloud" service — no API key. Every endpoint value is data:
 * Microsoft changes them, and then only this file changes. [model] is the voice-lock model id for these voices.
 */
@Serializable
@SerialName("EdgeTtsConfig")
data class EdgeTtsConfig(
    val model: String = "",
    val endpoint: String = "",
    val trustedClientToken: String = "",
    val secMsGecVersion: String = "",
    val origin: String = "",
    val userAgent: String = "",
    val outputFormat: String = "",
    /** Longest text (UTF-8 bytes, after XML escaping) one request may carry. */
    val maxTextBytes: Int = 4000,
    val voices: List<EdgeVoice> = emptyList(),
    /**
     * Requests per minute a voice job sends to Edge (F-3). The free service has no key and no published limit, so the
     * app keeps a polite pace of its own instead of Gemini's 3 rpm; a refusal (429) pauses the job (Resume goes on).
     */
    val rpm: Int = 20,
) {
    val available: Boolean get() = model.isNotBlank() && endpoint.isNotBlank() && trustedClientToken.isNotBlank() && voices.isNotEmpty()

    fun voicesFor(lang: String): List<EdgeVoice> = voices.filter { it.lang.equals(lang, ignoreCase = true) }
}

/** One Edge voice: [id] is Microsoft's short name, [name] what the chip shows. */
@Serializable
@SerialName("EdgeVoice")
data class EdgeVoice(val id: String, val name: String, val gender: String = "", val lang: String = "")

/** Flow is manual (D-04); these are display hints only. */
@Serializable
@SerialName("FlowHints")
data class FlowHints(
    val creditsHint: Map<String, Int> = emptyMap(),
    val url: String = "https://labs.google/fx/tools/flow",
)
