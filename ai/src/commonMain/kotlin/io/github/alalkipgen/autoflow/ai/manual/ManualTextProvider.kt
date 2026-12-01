package io.github.alalkipgen.autoflow.ai.manual

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.JsonSchema
import io.github.alalkipgen.autoflow.ai.TextProvider
import io.github.alalkipgen.autoflow.ai.Usage
import io.github.alalkipgen.autoflow.ai.chatbox.ChatCompletionsWire
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.JsonElement

/**
 * N-14 Manual AI path (spec §10; D-14's manual pattern, for text): nothing is sent. [json] looks the exact request up
 * on the [ManualDesk]; with no pasted answer yet it puts the request on the desk — the text to copy into any chatbot —
 * and returns [AiResult.Deferred]. The stage that asked checks a pasted answer with its own rules (§6.7), exactly like
 * an API answer, so an unusable answer leads to the stage's own repair request: a new request on the desk that names
 * the problems, never a guess.
 */
class ManualTextProvider(private val desk: ManualDesk) : TextProvider {
    override suspend fun json(prompt: String, schema: JsonSchema, system: String?): AiResult<JsonElement> {
        val request = ManualDesk.request(prompt, schema, system)
        desk.answer(request)?.let { return AiResult.Ok(it, Usage(MODEL)) }
        desk.ask(request)
        return AiResult.Deferred(INSTRUCTION)
    }

    companion object {
        /** The model name a manual answer is recorded with (not a Gemini model; nothing is counted). */
        const val MODEL = "manual"
        const val INSTRUCTION = "Copy the request into any chatbot, paste its JSON answer, then run this step again"
    }
}

/**
 * The requests waiting for an answer and the answers pasted so far, for this app session. Answers are kept, not used
 * up: running a step again replays it from its first request, so every earlier answer must still be there. A stage
 * whose last round still failed fails again on the same answers — [forget] clears them so the step can start over.
 */
class ManualDesk {
    private val answers = MutableStateFlow<Map<String, JsonElement>>(emptyMap())
    private val _pending = MutableStateFlow<String?>(null)

    /** The request to copy now (system text, prompt, the JSON Schema note), or null when nothing waits. */
    val pending: StateFlow<String?> = _pending.asStateFlow()

    fun answer(request: String): JsonElement? = answers.value[request]

    fun ask(request: String) {
        _pending.value = request
    }

    /** A pasted answer for [pending]: kept when it is one JSON value — as is, in a ```json fence, or with talk around it. */
    fun paste(text: String): Paste {
        val request = _pending.value ?: return Paste.NothingAsked
        val value = ChatCompletionsWire.jsonIn(text) ?: return Paste.NotJson
        answers.update { it + (request to value) }
        _pending.compareAndSet(request, null)
        return Paste.Saved(value)
    }

    /** The dialog was closed: nothing waits now; the answers stay, and the step asks again when it runs again. */
    fun dismiss() {
        _pending.value = null
    }

    fun forget() {
        answers.value = emptyMap()
        _pending.value = null
    }

    sealed interface Paste {
        data class Saved(val value: JsonElement) : Paste
        data object NotJson : Paste
        data object NothingAsked : Paste
    }

    companion object {
        /** What the user copies: the system text (if any), the prompt and the schema note, as the Chatbox wire sends them. */
        fun request(prompt: String, schema: JsonSchema, system: String?): String =
            (if (system.isNullOrBlank()) "" else system + "\n\n") + prompt + ChatCompletionsWire.SCHEMA_NOTE + schema.json
    }
}
