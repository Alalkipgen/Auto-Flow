package io.github.alalkipgen.autoflow.ai.registry

/** The kinds of AI work Auto Flow sends out; [CapabilityRouter] picks who does each one. */
enum class AiTask {
    /** JSON from a prompt: Storyboard, Script, Translate, Shorten, lint fixes, story memory. */
    TEXT,

    /** Speech in the request: Transcribe, read-back, speaker lines. */
    TRANSCRIBE,

    /** Burned-in subtitles read from frame strips. */
    OCR,

    /** Watch Mode: an uploaded proxy video and its follow-up questions. */
    WATCH,

    /** Voices. */
    TTS,

    /** Shot and reference pictures. */
    IMAGE,
}

/** Who answers an [AiTask]; [label] = how the job cards name it. */
enum class Engine(val label: String) {
    /** Gemini with the Gemini API key. */
    GEMINI("Gemini"),

    /** Chatbox AI with its license key: text and Transcribe only. */
    CHATBOX("Chatbox AI"),

    /** Edge voices: no key and no published quota. */
    EDGE("Edge TTS"),

    /** A voice on the device (Nara Mini): nothing is sent. */
    ON_DEVICE("On-device voice"),

    /** Nothing is sent: copy and paste with any chatbot, pictures by hand in Flow. */
    MANUAL("Manual AI"),
}

/**
 * The one place that decides which [Engine] answers each [AiTask] (one code path), read on every call so a
 * Settings change applies to the next one. Text goes where Settings sends it (Gemini,
 * Chatbox AI or Manual), Transcribe to Gemini or Chatbox AI (never Manual: the audio cannot be pasted), voices to Edge
 * when the voice lock names [edgeModel], to the device when it names an on-device voice ([isVoice]) and to Gemini
 * otherwise, pictures by hand, and OCR / Watch always to Gemini — a
 * picture or uploaded-file request on the bench-tuned Gemini models, whatever the text service.
 */
class CapabilityRouter(private val host: AiHost, private val edgeModel: String, private val isVoice: (String) -> Boolean = { false }) {
    fun engine(task: AiTask, lockedModel: String? = null): Engine = when (task) {
        AiTask.TEXT -> textEngine(host.textService())
        AiTask.TRANSCRIBE -> transcribeEngine(host.transcribeService())
        AiTask.TTS -> when {
            isEdge(lockedModel) -> Engine.EDGE
            isOnDevice(lockedModel) -> Engine.ON_DEVICE
            else -> Engine.GEMINI
        }
        AiTask.IMAGE -> Engine.MANUAL
        AiTask.OCR, AiTask.WATCH -> Engine.GEMINI
    }

    companion object {
        /** Who answers text for a Settings text service (`AiService`); labels such as "Write script (Chatbox AI)" read it too. */
        fun textEngine(service: String): Engine = when (service) {
            AiService.CHATBOX -> Engine.CHATBOX
            AiService.MANUAL -> Engine.MANUAL
            else -> Engine.GEMINI
        }

        /** Who answers Transcribe for a Settings Transcribe service (never Manual). */
        fun transcribeEngine(service: String): Engine = if (service == AiService.CHATBOX) Engine.CHATBOX else Engine.GEMINI
    }

    /** True when [lockedModel] is the Edge voices' model id (`tts.edge.model`): no API key, no Gemini fallback. */
    fun isEdge(lockedModel: String?): Boolean = edgeModel.isNotBlank() && lockedModel == edgeModel

    /** True when [lockedModel] is an on-device voice's id in the model list: nothing is sent, no Gemini fallback. */
    fun isOnDevice(lockedModel: String?): Boolean = lockedModel != null && isVoice(lockedModel)
}
