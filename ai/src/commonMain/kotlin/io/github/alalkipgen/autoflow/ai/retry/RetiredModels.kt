package io.github.alalkipgen.autoflow.ai.retry

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * M-3 (D-194 §5): text models that answered "model not found / not allowed" ([MODEL_UNAVAILABLE]) in this app session.
 * [ModelChain] tries them after the other `models.json` candidates, so a retired model costs one request per session,
 * not one per call; a model that answers again is taken back. Timeouts and busy answers never count.
 */
class RetiredModels {
    private val _ids = MutableStateFlow(emptySet<String>())
    val ids: StateFlow<Set<String>> = _ids.asStateFlow()

    fun retire(model: String) = _ids.update { it + model }
    fun answered(model: String) { if (model in _ids.value) _ids.update { it - model } }

    /** [candidates] with the retired ones last, in their own order; none is dropped (all retired = all tried). */
    fun order(candidates: List<String>): List<String> {
        val gone = _ids.value
        return if (gone.isEmpty()) candidates else candidates.filter { it !in gone } + candidates.filter { it in gone }
    }

    companion object {
        /** The [Attempt.Unavailable] code of a 404 / "model not in your plan" answer (Gemini and Chatbox AI wires). */
        const val MODEL_UNAVAILABLE = "model_unavailable"
    }
}
