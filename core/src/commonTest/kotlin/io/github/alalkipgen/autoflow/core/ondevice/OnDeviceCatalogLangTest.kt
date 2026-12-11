package io.github.alalkipgen.autoflow.core.ondevice

import kotlin.test.Test
import kotlin.test.assertEquals

/** Each language hears with the speech model whose gate lists it; any other language, the first speech model. */
class OnDeviceCatalogLangTest {
    private val sha = "a".repeat(64)
    private fun asr(id: String, gate: Map<String, String>, kind: String = "") =
        OnDeviceModel(id, OnDeviceModel.ASR, files = listOf(ModelFile("$id.onnx", "https://x/$id", 1, sha)), gate = gate, kind = kind)
    private val sense = asr("sense", mapOf("zh" to "default", "en" to "below"))
    private val parakeet = asr("parakeet", mapOf("en" to "default"), OnDeviceModel.NEMO_TRANSDUCER)
    private val vad = OnDeviceModel("vad", OnDeviceModel.VAD, files = listOf(ModelFile("silero_vad.onnx", "https://x/v", 1, sha)))

    @Test
    fun theModelWhoseGateListsTheLanguage() {
        val c = OnDeviceCatalog(models = listOf(sense, vad, parakeet))
        assertEquals("sense", c.asrFor("zh")?.id)
        assertEquals("sense", c.asrFor("en")?.id, "the first model that lists it")
        assertEquals("parakeet", OnDeviceCatalog(models = listOf(parakeet, sense, vad)).asrFor("en")?.id)
        assertEquals("sense", c.asrFor("my")?.id)
        assertEquals("sense", c.asrFor(null)?.id)
        assertEquals(listOf("parakeet", "vad"), OnDeviceCatalog(models = listOf(parakeet, sense, vad)).asrPairFor("en").map { it.id })
        assertEquals(c.asrPair, c.asrPairFor(null))
    }
}
