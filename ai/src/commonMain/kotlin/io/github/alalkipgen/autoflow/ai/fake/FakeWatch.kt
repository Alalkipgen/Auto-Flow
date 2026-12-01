package io.github.alalkipgen.autoflow.ai.fake

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.JsonSchema
import io.github.alalkipgen.autoflow.ai.Usage
import io.github.alalkipgen.autoflow.ai.retry.WirePart
import io.github.alalkipgen.autoflow.ai.watch.WatchProvider
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * Offline [WatchProvider] (P13-0): for a window it answers one 8-second beat every 10 seconds from 1 s after the window's
 * start, in film time, types in turn VISUAL, DIALOGUE, MIXED, with Burmese visuals — deterministic, so a whole Watch
 * Mode run can be tested without a key. [answers] overrides the answer per call (raw JSON text, video and text-only
 * calls in the order sent), for repair tests; a text-only call without one answers no beats.
 */
class FakeWatchProvider(private val answers: List<String> = emptyList()) : WatchProvider {
    /** Each call's window and prompt, for tests. */
    val calls = mutableListOf<Pair<WirePart.FileRef, String>>()

    /** P13-0b T2: each text-only call's prompt, for tests. */
    val texts = mutableListOf<String>()

    private var sent = 0

    override suspend fun ask(prompt: String, schema: JsonSchema, system: String?): AiResult<JsonElement> {
        texts += prompt
        return AiResult.Ok(kotlinx.serialization.json.Json.parseToJsonElement(answers.getOrNull(sent++) ?: """{"beats":[]}"""),
            Usage("fake-watch", promptTokens = 800, outputTokens = 200))
    }

    override suspend fun watch(video: WirePart.FileRef, prompt: String, schema: JsonSchema, system: String?): AiResult<JsonElement> {
        calls += video to prompt
        val usage = Usage("fake-watch", promptTokens = 5_000, outputTokens = 600)
        answers.getOrNull(sent++)?.let { return AiResult.Ok(kotlinx.serialization.json.Json.parseToJsonElement(it), usage) }
        val start = video.startMs ?: 0L
        val end = video.endMs ?: (start + 55_000)
        return AiResult.Ok(buildJsonObject {
            putJsonArray("beats") {
                var at = start + 1_000
                var n = 1
                while (at + 8_000 <= end) {
                    val type = listOf("VISUAL", "DIALOGUE", "MIXED")[(n - 1) % 3]
                    addJsonObject {
                        put("n", n)
                        put("start", at / 1000.0)
                        put("end", (at + 8_000) / 1000.0)
                        put("type", type)
                        put("visualMy", "ဇာတ်ကွက် ${at / 1000} စက္ကန့်")
                        put("dialogue", if (type == "VISUAL") "" else "Line at ${at / 1000} s")
                        putJsonArray("castIds") { if (n % 2 == 0) add("C1") }
                        put("importance", (n % 5) + 1)
                    }
                    at += 10_000
                    n++
                }
            }
        }, usage)
    }
}
