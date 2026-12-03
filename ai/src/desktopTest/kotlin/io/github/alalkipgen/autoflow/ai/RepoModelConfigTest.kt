package io.github.alalkipgen.autoflow.ai

import io.github.alalkipgen.autoflow.ai.config.ImageMode
import io.github.alalkipgen.autoflow.ai.config.ModelCapability
import io.github.alalkipgen.autoflow.ai.config.ModelConfig
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Guards the checked-in `config/models.json` (Gradle runs tests from the module directory). */
class RepoModelConfigTest {
    @Test
    fun repositoryConfigParses() {
        val config = assertIs<AiResult.Ok<ModelConfig>>(ModelConfig.parse(File("../config/models.json").readText())).value
        assertTrue(config.text.candidates.isNotEmpty())
        assertEquals(ImageMode.MANUAL, ModelCapability.from(config).imageMode) // D-14
        assertEquals(config.image.ratios.size, config.image.supportedRatios.size)
        // Edge voices (D-86): set up, Burmese Thiha + Nilar, and their model id is never a Gemini candidate.
        assertTrue(config.tts.edge.available)
        assertEquals(listOf("Thiha", "Nilar"), config.tts.edge.voicesFor("my").map { it.name })
        assertEquals(20, config.tts.edge.rpm, "F-3: Edge keeps its own pace, not Gemini's 3 rpm")
        assertTrue(config.tts.candidates.none { it.id == config.tts.edge.model })
        // D-133: the shipped split for ✨ Write script is the safe default.
        assertEquals(config.text.recapScript, config.text.recapScript.safe())
        assertEquals(600, config.text.recapScript.singleMaxSeconds)
        assertEquals(50, config.text.recapScript.targetSeconds)
        // P11-3: the shipped cost rates are the built-in ones.
        assertEquals(io.github.alalkipgen.autoflow.ai.usage.CostRates(), config.cost)
        // Phase 15 F3a (M-4, D-205): the on-device pair is pinned (https mirror, size, SHA-256) and nothing was dropped as unsafe.
        val raw = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }.decodeFromString(ModelConfig.serializer(), File("../config/models.json").readText())
        assertEquals(raw.onDevice, config.onDevice)
        assertEquals(listOf("asr", "vad"), config.onDevice.asrPair.map { it.task })
        assertTrue(config.onDevice.models.flatMap { it.files }.all { it.url.startsWith("https://github.com/Alalkipgen/Auto-Flow/releases/download/models-") })
        // F4b: the OCR model too, F3d the separation model (F3d-3: Spleeter, then UVR); every file name is unique across
        // models (the CI script fetches them into one folder).
        assertEquals(listOf("asr", "vad", "ocr", "separation", "separation"), config.onDevice.models.map { it.task })
        assertEquals(9, config.onDevice.models.flatMap { it.files }.map { it.name }.toSet().size)
        assertTrue(config.onDevice.engine.startsWith("sherpa-onnx "))
    }
}
