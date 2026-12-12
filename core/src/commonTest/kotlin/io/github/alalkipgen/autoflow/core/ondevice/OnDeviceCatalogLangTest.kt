package io.github.alalkipgen.autoflow.core.ondevice

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Each language hears with the best-rated speech model whose gate lists it, or the one picked among its options; any other
 * language, the first speech model.
 */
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
        assertEquals("parakeet", c.asrFor("en")?.id, "default beats below, wherever it is listed")
        assertEquals("parakeet", OnDeviceCatalog(models = listOf(parakeet, sense, vad)).asrFor("en")?.id)
        val other = asr("other", mapOf("en" to "below"))
        assertEquals("sense", OnDeviceCatalog(models = listOf(sense, other, vad)).asrFor("en")?.id, "a tie keeps the first")
        assertEquals("sense", c.asrFor("my")?.id)
        assertEquals("sense", c.asrFor(null)?.id)
        assertEquals(listOf("parakeet", "vad"), OnDeviceCatalog(models = listOf(parakeet, sense, vad)).asrPairFor("en").map { it.id })
        assertEquals(c.asrPair, c.asrPairFor(null))
    }

    @Test
    fun upToThreeSpeechModelsPerLanguageSmallestFirstAndThePickedOne() {
        fun sized(id: String, bytes: Long, gate: Map<String, String>) =
            OnDeviceModel(id, OnDeviceModel.ASR, files = listOf(ModelFile("$id.onnx", "https://x/$id", bytes, sha)), gate = gate)
        val light = sized("light", 230, mapOf("zh" to "default", "ko" to "below"))
        val best = sized("best", 2_400, mapOf("zh" to "pass", "ko" to "pass"))
        val balanced = sized("balanced", 980, mapOf("zh" to "pass"))
        val gateOnly = sized("gate-only", 500, emptyMap())
        val c = OnDeviceCatalog(models = listOf(best, light, vad, gateOnly, balanced))
        assertEquals(listOf("light", "balanced", "best"), c.asrOptions("zh").map { it.id })
        assertEquals(listOf("light", "best"), c.asrOptions("ko").map { it.id })
        assertEquals(emptyList(), c.asrOptions("my"), "no gate lists it")
        assertEquals(emptyList(), c.asrOptions(null))
        val four = OnDeviceCatalog(models = c.models + sized("fourth", 3_000, mapOf("zh" to "below")))
        assertEquals(listOf("light", "balanced", "best"), four.asrOptions("zh").map { it.id }, "at most three: the below one goes")
        assertEquals(4, four.offeredAsr("zh").size)
        val tiny = OnDeviceCatalog(models = c.models + sized("tiny", 100, mapOf("zh" to "below")))
        assertEquals(listOf("light", "balanced", "best"), tiny.asrOptions("zh").map { it.id }, "a smaller below model never pushes out the largest pass")
        assertEquals("light", c.asrFor("zh")?.id, "the default, as before")
        assertEquals("best", c.asrFor("zh", "best")?.id, "the picked one")
        assertEquals("light", c.asrFor("zh", "")?.id, "empty = the language's own")
        assertEquals("light", c.asrFor("zh", "gate-only")?.id, "a model not offered for the language is never picked")
        assertEquals("best", c.asrFor("ko")?.id, "pass beats below")
        assertEquals("best", c.asrFor("ko", "balanced")?.id, "balanced is not offered for ko")
        assertEquals(listOf("balanced", "vad"), c.asrPairFor("zh", "balanced").map { it.id })
        assertEquals(listOf("light", "vad"), c.asrPairFor("zh").map { it.id })
    }

    @Test
    fun aFourthSpeechModelOfTheSameVerdictKeepsTheLowerErrors() {
        fun scored(id: String, bytes: Long, error: Double) = OnDeviceModel(
            id, OnDeviceModel.ASR, files = listOf(ModelFile("$id.onnx", "https://x/$id", bytes, sha)),
            gate = mapOf("en" to "below"), bench = mapOf("en" to GateScore("WER", error, 5.3)),
        )
        val c = OnDeviceCatalog(models = listOf(scored("small", 300, 9.0), scored("mid", 700, 7.0), scored("large", 2_400, 3.2), scored("smallest", 200, 12.0)))
        assertEquals(listOf("small", "mid", "large"), c.asrOptions("en").map { it.id }, "the highest error goes, Light → Best by size")
    }

    @Test
    fun voicesByVerdictAndTheLexiconWithEach() {
        fun voice(id: String, verdict: String) = OnDeviceModel(id, OnDeviceModel.TTS, kind = OnDeviceModel.NARA_MINI, gate = mapOf("my" to verdict),
            files = listOf("encoder.onnx", "decoder.onnx", "voice.json").map { ModelFile(it, "https://x/$id-$it", 1, sha) })
        val lexicon = OnDeviceModel("lexicon", OnDeviceModel.LEXICON, files = listOf(ModelFile("us_gold.json", "https://x/l", 1, sha)))
        val c = OnDeviceCatalog(models = listOf(sense, voice("thazin", "pass"), voice("shoon", "default"), voice("old", "deleted"), lexicon))
        assertEquals(listOf("thazin", "shoon", "old"), c.voices.map { it.id })
        assertEquals("shoon", c.voiceFor("my")?.id)
        assertEquals(null, c.voiceFor("en"))
        assertEquals(listOf("thazin", "lexicon"), c.voicePair("thazin").map { it.id })
        assertEquals(emptyList(), c.voicePair("sense").map { it.id }, "not a voice")
        assertEquals(listOf("thazin"), OnDeviceCatalog(models = listOf(voice("thazin", "pass"))).voicePair("thazin").map { it.id }, "no lexicon: letters")
        val paced = OnDeviceCatalog(models = listOf(voice("slow", "pass").copy(speed = 0.85), voice("odd", "pass").copy(speed = 0.1))).safe()
        assertEquals(listOf("slow"), paced.voices.map { it.id }, "a speed outside 0.5 … 2.0 drops the voice")
    }

    @Test
    fun androidLeavesOutTheModelsHeavierThanThreeGbAtTheirPeak() {
        val light = asr("light", mapOf("ko" to "below")).copy(peakRamMb = 700)
        val edge = asr("edge", mapOf("ko" to "below")).copy(peakRamMb = OnDeviceModel.ANDROID_MAX_PEAK_MB)
        val heavy = asr("heavy", mapOf("ko" to "pass")).copy(peakRamMb = 4750)
        val c = OnDeviceCatalog(models = listOf(light, edge, heavy, vad))
        val android = c.forPlatform(OnDeviceModel.ANDROID_MAX_PEAK_MB)
        assertEquals(listOf("light", "edge", "vad"), android.models.map { it.id }, "a model not measured (the VAD) counts as light")
        assertEquals(listOf("light", "edge"), android.asrOptions("ko").map { it.id })
        assertEquals("light", android.asrFor("ko")?.id)
        assertEquals("heavy", c.asrFor("ko")?.id)
        assertEquals(c, c.forPlatform(null), "Desktop gets every model")
    }

    @Test
    fun theCloneComesWithThisSystemsProgramOrNotAtAll() {
        fun program(os: String) = OnDeviceModel("llama-tts-$os", OnDeviceModel.PROGRAM, os = os,
            files = listOf(ModelFile("llama-tts-$os.zip", "https://x/$os", 1, sha)))
        val clone = OnDeviceModel("voxcpm2", OnDeviceModel.CLONE, kind = OnDeviceModel.VOXCPM2, gate = mapOf("my" to "below"), peakRamMb = 5139,
            files = listOf(ModelFile("v.gguf", "https://x/v", 1, sha)))
        val c = OnDeviceCatalog(models = listOf(sense, vad, clone, program(OnDeviceModel.OS_LINUX_X64), program(OnDeviceModel.OS_WINDOWS_X64)))
        assertEquals(listOf("voxcpm2", "llama-tts-windows-x64"), c.forPlatform(null, OnDeviceModel.OS_WINDOWS_X64).clonePair.map { it.id })
        assertEquals(listOf("voxcpm2", "llama-tts-linux-x64"), c.forPlatform(null, OnDeviceModel.OS_LINUX_X64).clonePair.map { it.id })
        assertEquals(emptyList(), c.forPlatform(null, "mac-arm64").clonePair, "no program for this system")
        assertEquals(emptyList(), c.forPlatform(OnDeviceModel.ANDROID_MAX_PEAK_MB, "android-arm64").clonePair, "over the memory split")
        assertEquals(listOf("sense", "vad"), c.forPlatform(OnDeviceModel.ANDROID_MAX_PEAK_MB, "android-arm64").models.map { it.id })
        assertEquals(emptyList(), OnDeviceCatalog(models = listOf(clone.copy(gate = emptyMap()), program("linux-x64"))).clonePair, "no verdict, not offered")
        assertEquals(emptyList(), c.voices, "a clone is not one of the voices")
        assertEquals(listOf("sense", "vad"), c.copy(models = c.models + clone.copy(id = OnDeviceModelStore.MY_VOICE)).safe().models.map { it.id }.take(2))
        assertTrue(c.copy(models = listOf(clone.copy(id = OnDeviceModelStore.MY_VOICE))).safe().models.isEmpty(), "the voice's folder is never a model")
    }
}
