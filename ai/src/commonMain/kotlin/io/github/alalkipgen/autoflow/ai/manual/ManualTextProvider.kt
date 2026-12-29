package io.github.alalkipgen.autoflow.ai.manual

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.JsonSchema
import io.github.alalkipgen.autoflow.ai.TextProvider
import io.github.alalkipgen.autoflow.ai.Usage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

/**
 * Manual AI path (the manual handoff pattern, for text): nothing is sent. [json] looks the exact request up
 * on the [ManualDesk]; with no pasted answer yet it puts the request on the desk — the text to copy into any chatbot —
 * and returns [AiResult.Deferred]. The stage that asked checks a pasted answer with its own rules, exactly like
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
        val value = jsonIn(text) ?: return Paste.NotJson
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
        /** What the user copies: the system text (if any), the prompt and the schema note. */
        fun request(prompt: String, schema: JsonSchema, system: String?): String =
            (if (system.isNullOrBlank()) "" else system + "\n\n") + prompt + SCHEMA_NOTE + schema.json

        private const val SCHEMA_NOTE = "\n\nAnswer with only one JSON value (no markdown, no other text) that matches this JSON Schema:\n"

        /** The JSON in a pasted answer: as is, inside the first fence that holds JSON, or from the first `{`/`[` to the last `}`/`]`. */
        private fun jsonIn(text: String): JsonElement? {
            val t = text.trim()
            parse(t)?.let { return it }
            // A chatbot may show an example or a command in an earlier fence; the answer is the first fence that parses.
            FENCE.findAll(t).firstNotNullOfOrNull { parse(it.groupValues[1].trim()) }?.let { return it }
            val open = t.indexOfFirst { it == '{' || it == '[' }
            val close = t.indexOfLast { it == '}' || it == ']' }
            return if (open in 0 until close) parse(t.substring(open, close + 1)) else null
        }

        private fun parse(text: String): JsonElement? = try {
            Json.parseToJsonElement(text)
        } catch (e: IllegalArgumentException) { // includes SerializationException
            null
        }

        private val FENCE = Regex("```(?:json)?\\s*([\\s\\S]*?)```", RegexOption.IGNORE_CASE)
    }
}
