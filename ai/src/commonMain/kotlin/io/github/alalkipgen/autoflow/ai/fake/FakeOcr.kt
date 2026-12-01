package io.github.alalkipgen.autoflow.ai.fake

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.Usage
import io.github.alalkipgen.autoflow.ai.ocr.OcrProvider
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * Offline [OcrProvider] (N-9b): every asked strip of a sheet reads [text] (one subtitle line on every frame, so a whole
 * Read burned-in subtitles run makes cues without a key); "" = no subtitle anywhere. Deterministic; [calls] counts sheets.
 */
class FakeOcrProvider(private val text: String = "Fake subtitle") : OcrProvider {
    var calls = 0
        private set

    override suspend fun readStrips(sheet: ByteArray, mime: String, rows: Int, ask: List<Int>, note: String?): AiResult<JsonElement> {
        calls++
        return AiResult.Ok(buildJsonObject {
            putJsonArray("strips") { ask.forEach { n -> addJsonObject { put("n", n); put("text", text) } } }
        }, Usage("fake-ocr", promptTokens = 1_200, outputTokens = 200))
    }
}
