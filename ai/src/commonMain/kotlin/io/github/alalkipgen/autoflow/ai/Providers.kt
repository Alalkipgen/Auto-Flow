package io.github.alalkipgen.autoflow.ai

import io.github.alalkipgen.autoflow.ai.registry.Engine
import io.github.alalkipgen.autoflow.ai.speakers.SpeakerRequest
import io.github.alalkipgen.autoflow.core.model.Ratio
import kotlin.jvm.JvmInline
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** A JSON Schema object sent as structured-output schema (Gemini `responseJsonSchema`). */
@JvmInline
value class JsonSchema(val json: JsonObject)

/** Structured text generation. The returned JSON is parsed but not yet validated against domain types. */
interface TextProvider {
    suspend fun json(prompt: String, schema: JsonSchema, system: String? = null): AiResult<JsonElement>

    /** Who answers the next call, as the job cards name it ("Gemini", "Chatbox AI", "Manual AI"). */
    val service: String get() = Engine.GEMINI.label
}

/** Image generation. The default implementation is manual and returns [AiResult.Deferred]. */
interface ImageProvider {
    suspend fun image(prompt: String, ratio: Ratio, refImages: List<ByteArray> = emptyList()): AiResult<ByteArray>
}

/** Speech synthesis. Audio is returned as a PCM WAV file. */
interface TtsProvider {
    /**
     * Speak [text] in [voice] and [lang].
     * [lockedModel] — when non-null, restricts the call to exactly that model; never falls back to another
     * candidate (voice lock). Pass null when no lock is active.
     */
    suspend fun speak(text: String, voice: VoiceRef, lang: String, style: String? = null, lockedModel: String? = null): AiResult<ByteArray>
    val capabilities: TtsCapabilities
}

/**
 * Speech-to-text with segment timings (used to align lyrics to the song). [mime] is the type of [audio]. With known
 * [lines] (lyric alignment) the answer has exactly one segment per line, in the same order, `text` = the line.
 */
interface TranscribeProvider {
    suspend fun transcribe(audio: ByteArray, lang: String, mime: String = "audio/wav", lines: List<String> = emptyList()): AiResult<Transcript>

    /** Who answers the next call, as the job cards name it ("Gemini", "Chatbox AI"). */
    val service: String get() = Engine.GEMINI.label

    /**
     * Scene transcription: [audio] is picked movie scenes joined one after another, [scenes] their times
     * in that audio, in order. Ok = for each scene, in the same order, its spoken lines in audio time inside the
     * scene (none when nobody speaks), in the language spoken — [lang] is only a hint. Providers without it fail.
     */
    suspend fun transcribeScenes(audio: ByteArray, mime: String, scenes: List<SceneSpan>, lang: String? = null): AiResult<List<List<TranscriptSegment>>> =
        AiResult.Failed("unsupported", "This provider cannot transcribe scenes")

    /**
     * Read-back: what is said in each clip, word for word, in [lang] (pinned, not detected).
     * Each clip goes between `--- START OF CLIP n ---` and `--- END OF CLIP n ---`; Ok = the raw answer
     * `{"clips":[{"n":1,"text":"…"}]}`, checked by the caller (`ai/readback`). [note]: what a repair round asks again.
     */
    suspend fun readClips(clips: List<ReadClip>, lang: String, note: String? = null): AiResult<JsonElement> =
        AiResult.Failed("unsupported", "This provider cannot read clips back")

    /**
     * Speaker pass: who speaks each line of [request] (each line's own sound, the known
     * speakers and their voice samples). Ok = the raw answer `{"lines":[{"n","heard","gender","speaker"}],"speakers":[{"id","gender","age","voice"}]}`,
     * checked by the caller (`ai/speakers/SpeakerPass`).
     */
    suspend fun speakerLines(request: SpeakerRequest): AiResult<JsonElement> =
        AiResult.Failed("unsupported", "This provider cannot tell speakers apart")
}

/** One clip of a [TranscribeProvider.readClips] request: its number [n] in that request, its audio and mime type. */
class ReadClip(val n: Int, val audio: ByteArray, val mime: String = "audio/wav")

/** One scene of a [TranscribeProvider.transcribeScenes] request, in the request audio's time. */
data class SceneSpan(val startMs: Long, val endMs: Long)

/** Provider-specific voice id (a designed voice name, or a replicated voice id when available). */
@JvmInline
value class VoiceRef(val id: String)

enum class Availability { AVAILABLE, UNAVAILABLE, UNKNOWN }

data class TtsCapabilities(
    val replication: Availability = Availability.UNKNOWN,
    val burmese: Boolean = false,
    val designedVoices: Boolean = false,
)

data class Transcript(val lang: String, val segments: List<TranscriptSegment>)

data class TranscriptSegment(val startMs: Long, val endMs: Long, val text: String)
