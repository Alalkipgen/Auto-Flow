package io.github.alalkipgen.autoflow.ai.registry

/** The kinds of AI work Auto Flow sends out (D-194 §F1); [CapabilityRouter] picks who does each one. */
enum class AiTask {
    /** JSON from a prompt: Storyboard, Script, Translate, Shorten, lint fixes, story memory. */
    TEXT,

    /** Speech in the request: Transcribe, read-back, speaker lines. */
    TRANSCRIBE,

    /** Burned-in subtitles read from frame strips (N-9b, D-190). */
    OCR,

    /** Watch Mode: an uploaded proxy video and its follow-up questions (P13-3a, D-172). */
    WATCH,

    /** Voices (D-34, D-86). */
    TTS,

    /** Shot and reference pictures (D-14). */
    IMAGE,
}

/** Who answers an [AiTask]. */
enum class Engine {
    /** Offline fakes (Settings → fake providers): CI, demos, a first run without a key. */
    FAKE,

    /** Gemini with the Gemini API key. */
    GEMINI,

    /** Chatbox AI with its license key (F-4, D-93): text and Transcribe only. */
    CHATBOX,

    /** Edge voices (D-86): no key and no published quota. */
    EDGE,

    /** Nothing is sent: copy and paste with any chatbot (N-14b, D-182), pictures by hand in Flow (D-14). */
    MANUAL,
}

/**
 * The one place that decides which [Engine] answers each [AiTask] (D-194 §F1, R-7 one code path), read on every call so a
 * Settings change applies to the next one. Fakes when Settings says so; else text goes where Settings sends it (Gemini,
 * Chatbox AI or Manual), Transcribe to Gemini or Chatbox AI (never Manual: the audio cannot be pasted), voices to Edge
 * when the voice lock names [edgeModel] and to Gemini otherwise, pictures by hand, and OCR / Watch always to Gemini — a
 * picture or uploaded-file request on the bench-tuned Gemini models (D-172, D-189), whatever the text service.
 * On-device engines (F3 / F4) join here once one passes its gate.
 */
class CapabilityRouter(private val host: AiHost, private val edgeModel: String) {
    fun engine(task: AiTask, lockedModel: String? = null): Engine = when {
        host.useFakeProviders() -> Engine.FAKE
        else -> when (task) {
            AiTask.TEXT -> when (host.textService()) {
                AiService.CHATBOX -> Engine.CHATBOX
                AiService.MANUAL -> Engine.MANUAL
                else -> Engine.GEMINI
            }
            AiTask.TRANSCRIBE -> if (host.transcribeService() == AiService.CHATBOX) Engine.CHATBOX else Engine.GEMINI
            AiTask.TTS -> if (isEdge(lockedModel)) Engine.EDGE else Engine.GEMINI
            AiTask.IMAGE -> Engine.MANUAL
            AiTask.OCR, AiTask.WATCH -> Engine.GEMINI
        }
    }

    /** True when [lockedModel] is the Edge voices' model id (`tts.edge.model`): no API key, no Gemini fallback. */
    fun isEdge(lockedModel: String?): Boolean = edgeModel.isNotBlank() && lockedModel == edgeModel
}
