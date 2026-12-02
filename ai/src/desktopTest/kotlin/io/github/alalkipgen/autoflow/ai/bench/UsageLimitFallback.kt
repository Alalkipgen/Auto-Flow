package io.github.alalkipgen.autoflow.ai.bench

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.JsonSchema
import io.github.alalkipgen.autoflow.ai.TextProvider
import io.github.alalkipgen.autoflow.ai.chatbox.ChatCompletionsWire
import io.github.alalkipgen.autoflow.ai.config.ModelConfig
import io.github.alalkipgen.autoflow.ai.gemini.GeminiTextProvider
import io.ktor.client.HttpClient
import kotlinx.serialization.json.JsonElement

/**
 * Live runs only (owner, 2026-12-02): Gemini with the repository key until it answers that its usage limit is reached
 * (a 429 the retries did not get past, or no quota at all); from then on every request of this provider goes through
 * Chatbox AI (secret CHATBOX_API_KEY) with the same model when Chatbox offers it, else Chatbox's Gemini model. Answers
 * that came through Chatbox carry `chatbox:<model>` as their model, so a report can tell them apart.
 */
class UsageLimitFallback(private val gemini: TextProvider, private val chatbox: TextProvider?) : TextProvider {
    /** True once the Gemini key hit its usage limit and the rest went to Chatbox. */
    var switched = false; private set

    override suspend fun json(prompt: String, schema: JsonSchema, system: String?): AiResult<JsonElement> {
        if (!switched) {
            val r = gemini.json(prompt, schema, system)
            if (chatbox == null || !r.isUsageLimit()) return r
            switched = true
        }
        val r = chatbox!!.json(prompt, schema, system)
        return if (r is AiResult.Ok) r.copy(usage = r.usage?.let { it.copy(model = CHATBOX_PREFIX + it.model) }) else r
    }

    companion object {
        const val CHATBOX_PREFIX = "chatbox:"

        fun AiResult<*>.isUsageLimit(): Boolean = this is AiResult.RateLimited || (this is AiResult.Failed && code == "no_free_quota")

        /**
         * [model] on Gemini (asked [thinking], e.g. "minimal") with its Chatbox fallback when [chatboxKey] is set: the same
         * model if Chatbox lists it, else the first Gemini model of `chatbox.text`; low reasoning effort for a minimal or
         * low [thinking] (the nearest Chatbox setting).
         */
        suspend fun of(http: HttpClient, config: ModelConfig, geminiKey: String, chatboxKey: String?, model: String, thinking: String?): UsageLimitFallback {
            val level = io.github.alalkipgen.autoflow.ai.config.WatchThinking.parse(thinking)
            val gemini = GeminiTextProvider(http, { geminiKey }, listOf(model), thinking = { level })
            return UsageLimitFallback(gemini, chatbox(http, config, chatboxKey, model, thinking))
        }

        /** Chatbox AI's provider for [model] (or its first Gemini model) at the nearest effort to [thinking]; null without a key. */
        suspend fun chatbox(http: HttpClient, config: ModelConfig, chatboxKey: String?, model: String, thinking: String?): TextProvider? {
            val key = chatboxKey?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            val effort = if (thinking == "minimal" || thinking == "low") "low" else null
            val wire = ChatCompletionsWire(http, config.chatbox.baseUrl, effort = { effort })
            val offered = (wire.models(key) as? AiResult.Ok)?.value.orEmpty()
            val pick = model.takeIf { it in offered } ?: config.chatbox.text.firstOrNull { it.startsWith("gemini") } ?: config.chatbox.text.first()
            return GeminiTextProvider(http, { key }, listOf(pick), wire = wire)
        }
    }
}
