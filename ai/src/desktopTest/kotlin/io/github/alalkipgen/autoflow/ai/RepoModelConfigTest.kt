package io.github.alalkipgen.autoflow.ai

import io.github.alalkipgen.autoflow.ai.config.ImageMode
import io.github.alalkipgen.autoflow.ai.config.ModelCapability
import io.github.alalkipgen.autoflow.ai.config.ModelConfig
import io.github.alalkipgen.autoflow.core.ondevice.AsrScore
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Guards the checked-in `config/models.json` (Gradle runs tests from the module directory). */
class RepoModelConfigTest {
    @Test
    fun repositoryConfigParses() {
        val config = assertIs<AiResult.Ok<ModelConfig>>(ModelConfig.parse(File("../config/models.json").readText())).value
        assertTrue(config.text.candidates.isNotEmpty())
        assertEquals(ImageMode.MANUAL, ModelCapability.from(config).imageMode) // manual handoff
        assertEquals(config.image.ratios.size, config.image.supportedRatios.size)
        // Edge voices: set up, Burmese Thiha + Nilar, and their model id is never a Gemini candidate.
        assertTrue(config.tts.edge.available)
        assertEquals(listOf("Thiha", "Nilar"), config.tts.edge.voicesFor("my").map { it.name })
        assertEquals(20, config.tts.edge.rpm, "Edge keeps its own pace, not Gemini's 3 rpm")
        assertTrue(config.tts.candidates.none { it.id == config.tts.edge.model })
        // The shipped split for ✨ Write script is the safe default.
        assertEquals(config.text.recapScript, config.text.recapScript.safe())
        assertEquals(600, config.text.recapScript.singleMaxSeconds)
        assertEquals(50, config.text.recapScript.targetSeconds)
        // The shipped cost rates are the built-in ones.
        assertEquals(io.github.alalkipgen.autoflow.ai.usage.CostRates(), config.cost)
        // The on-device pair is pinned (https mirror, size, SHA-256) and nothing was dropped as unsafe.
        val raw = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }.decodeFromString(ModelConfig.serializer(), File("../config/models.json").readText())
        assertEquals(raw.onDevice, config.onDevice)
        assertEquals(listOf("asr", "vad"), config.onDevice.asrPair.map { it.task })
        assertTrue(config.onDevice.models.flatMap { it.files }.all { it.url.startsWith("https://github.com/Alalkipgen/Auto-Flow/releases/download/models-") })
        // Model mirror: every file and sample is also on Alalkipgen/autoflow-models, same release and name.
        val mirrored = config.onDevice.models.flatMap { it.files + listOfNotNull(it.sample) }
        assertTrue(mirrored.size > 40)
        mirrored.forEach { f ->
            assertEquals(f.url.replace(io.github.alalkipgen.autoflow.ai.config.RemoteModelConfig.RELEASES, io.github.alalkipgen.autoflow.ai.config.RemoteModelConfig.MIRROR), f.mirror, f.name)
        }
        // The OCR model too, the separation models (Spleeter, then UVR), the four Nara Mini voices and their English
        // lexicon, the clone model and its program for Linux and Windows; every file name is unique across models (the
        // CI script fetches them into one folder).
        assertEquals(listOf("asr", "asr", "asr", "asr", "asr", "vad", "ocr", "separation", "separation", "tts", "tts", "tts", "tts", "lexicon", "clone", "program", "program"), config.onDevice.models.map { it.task })
        assertEquals(41, config.onDevice.models.flatMap { it.files }.map { it.name }.toSet().size)
        assertTrue(config.onDevice.engine.startsWith("sherpa-onnx "))
        // Each gate verdict is a known one, for a language its model reads; Chinese speech and subtitles are the
        // default, English, Japanese and Korean speech and English subtitles are labeled choices.
        config.onDevice.models.forEach { m -> m.gate.forEach { (lang, v) ->
            assertTrue(v in setOf("default", "pass", "below") && lang in m.languages, "${m.id}: $lang → $v")
        } }
        // The floor: a verdict below the bar has a bench score within the floor — speech max(2 × bar, 15 %), a draft
        // the user reads and fixes; anything else twice the allowed error — a passed one is within the bar; a score is
        // only pinned for a language with a verdict.
        config.onDevice.models.forEach { m -> m.bench.forEach { (lang, s) ->
            val v = m.gate[lang]
            assertTrue(v != null && s.error >= 0 && s.bar > 0, "${m.id}: $lang has a score but no verdict")
            val floor = if (m.task == "asr") AsrScore.floor(s.bar) else 2 * s.bar
            assertTrue(if (v == "below") s.error <= floor else s.error <= s.bar, "${m.id}: $lang $v at ${s.error} % (bar ${s.bar} %)")
        } }
        // The speed guard: an offered speech model reads 10 min of sound in at most 10 min on the runner.
        config.onDevice.models.filter { it.task == "asr" && it.gate.isNotEmpty() }.forEach { m ->
            assertTrue(m.minutesPer10Min != null && m.minutesPer10Min!! <= 10.0, "${m.id}: ${m.minutesPer10Min} min per 10 min")
        }
        config.onDevice.models.forEach { m -> m.gate.filterValues { it == "below" }.keys.forEach { assertTrue(it in m.bench, "${m.id}: $it below with no score") } }
        // Timing, where the score has it: a passed verdict has at least 90 % of the lines within 0.3 s, one below the
        // bar at least 75 % (the floor).
        config.onDevice.models.forEach { m -> m.bench.forEach { (lang, s) ->
            val timed = s.timed ?: return@forEach
            val lines = s.lines ?: return@forEach
            assertTrue(timed * 100 >= lines * (if (m.gate[lang] == "below") 75 else 90), "${m.id}: $lang timing $timed / $lines")
        } }
        assertEquals(mapOf("zh" to "default", "en" to "below", "ja" to "below", "ko" to "below"), config.onDevice.forTask("asr")?.gate)
        assertEquals(mapOf("zh" to "default", "en" to "below"), config.onDevice.forTask("ocr")?.gate)
        // English speech: Parakeet passed its gate (a choice: its download is over 500 MB), so it hears English.
        assertEquals("parakeet-tdt-0.6b-v2", config.onDevice.asrFor("en")?.id)
        assertEquals("sense-voice-small-2024-07-17", config.onDevice.asrFor("zh")?.id)
        // Burmese speech: Nara SAR passed its gate under 500 MB, so it is the default for Burmese only.
        assertEquals(mapOf("my" to "default"), config.onDevice.models.first { it.id == "nara-sar" }.gate)
        assertEquals("nara-sar", config.onDevice.asrFor("my")?.id)
        // Qwen3-ASR 0.6B: a choice beside SenseVoice for Chinese (passed) and Korean (below the bar), the only model
        // for Cantonese (passed; over 500 MB, so not a default) and Thai (below the bar); English and Japanese are not
        // offered (Parakeet and SenseVoice beat it there on accuracy, size and speed). A choice is never the language's
        // own model: the user picks it on the card.
        assertEquals(mapOf("zh" to "pass", "yue" to "pass", "ko" to "below", "th" to "below"), config.onDevice.models.first { it.id == "qwen3-asr-0.6b" }.gate)
        assertTrue(listOf("zh", "en", "ja", "ko", "my").none { config.onDevice.asrFor(it)?.id == "qwen3-asr-0.6b" })
        assertEquals(listOf("qwen3-asr-0.6b"), config.onDevice.asrOptions("yue").map { it.id })
        // Qwen3-ASR 1.7B: passed for Chinese, Japanese and Korean; English is below the bar on timing (20 of 25 lines
        // within 0.3 s). Its peak memory is over 3 GB, so it is Desktop only: Android's list leaves it out.
        val best = config.onDevice.models.first { it.id == "qwen3-asr-1.7b" }
        // Thai and Hindi: below the bar (Thai on accuracy and timing, Hindi on accuracy).
        assertEquals(mapOf("zh" to "pass", "ja" to "pass", "ko" to "pass", "en" to "below", "th" to "below", "hi" to "below"), best.gate)
        assertTrue((best.peakRamMb ?: 0) > io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModel.ANDROID_MAX_PEAK_MB)
        assertEquals(listOf("sense-voice-small-2024-07-17", "qwen3-asr-0.6b", "qwen3-asr-1.7b"), config.onDevice.asrOptions("zh").map { it.id })
        assertEquals(listOf("sense-voice-small-2024-07-17", "qwen3-asr-0.6b", "qwen3-asr-1.7b"), config.onDevice.asrOptions("ko").map { it.id })
        assertEquals(listOf("sense-voice-small-2024-07-17", "parakeet-tdt-0.6b-v2", "qwen3-asr-1.7b"), config.onDevice.asrOptions("en").map { it.id })
        assertEquals(listOf("sense-voice-small-2024-07-17", "qwen3-asr-1.7b"), config.onDevice.asrOptions("ja").map { it.id })
        assertEquals(listOf("qwen3-asr-0.6b", "qwen3-asr-1.7b"), config.onDevice.asrOptions("th").map { it.id })
        assertEquals(listOf("qwen3-asr-1.7b"), config.onDevice.asrOptions("hi").map { it.id })
        val android = config.onDevice.forPlatform(io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModel.ANDROID_MAX_PEAK_MB, "android-arm64")
        assertEquals(listOf("qwen3-asr-1.7b", "voxcpm2", "llama-tts-linux-x64", "llama-tts-windows-x64"), config.onDevice.models.map { it.id } - android.models.map { it.id }.toSet())
        assertEquals(listOf("sense-voice-small-2024-07-17", "qwen3-asr-0.6b"), android.asrOptions("ko").map { it.id })
        assertEquals(listOf("sense-voice-small-2024-07-17"), android.asrOptions("ja").map { it.id })
        assertEquals("sense-voice-small-2024-07-17", android.asrFor("ja")?.id)
        // Android: Thai and Cantonese keep Qwen3-ASR 0.6B; Hindi has no on-device model there yet.
        assertEquals(listOf("qwen3-asr-0.6b"), android.asrOptions("th").map { it.id })
        assertEquals(listOf("qwen3-asr-0.6b"), android.asrOptions("yue").map { it.id })
        assertEquals(emptyList(), android.asrOptions("hi").map { it.id })
        assertTrue(config.onDevice.models.filter { m -> "default" in m.gate.values }.all { it.bytes <= 500_000_000 }, "a default downloads at most 500 MB")
        // At most three speech options per language on each platform: a fourth needs its gate to mark one "not offered"
        // (one that another option beats on accuracy, size and speed), so the list never trims a model without a word.
        for (platform in listOf(config.onDevice, android)) {
            platform.models.flatMap { it.gate.keys }.toSet().forEach { lang ->
                val offered = platform.offeredAsr(lang).map { it.id }
                assertTrue(offered.size <= io.github.alalkipgen.autoflow.core.ondevice.OnDeviceCatalog.MAX_OPTIONS, "$lang offers ${offered.size} speech models: $offered")
            }
        }
        // The Detail sheet's figures: every offered model names the page its gate is written on (it exists) and how
        // long 10 minutes took on the runner; every score names its test set.
        config.onDevice.models.filter { it.gate.isNotEmpty() }.forEach { m ->
            assertTrue(m.report.startsWith("docs/perf/") && File("../${m.report}").isFile, "${m.id}: report '${m.report}'")
            assertTrue((m.minutesPer10Min ?: 0.0) > 0, "${m.id}: not timed")
            m.bench.forEach { (lang, s) -> assertTrue(s.test.isNotBlank(), "${m.id}: $lang names no test set") }
        }
        // At most three on-device choices per use and language besides the default.
        config.onDevice.models.flatMap { m -> m.gate.filterValues { it != "default" }.keys.map { m.task to it } }.groupingBy { it }.eachCount()
            .forEach { (use, n) -> assertTrue(n <= 3, "$use: $n on-device options") }
        // Burmese voices: all four Nara Mini voices passed their gate; Shoon is the default, the others choices, two
        // at the pace their fix round set; each comes with the misaki lexicon for English words.
        assertEquals(listOf("nara-mini-shoon", "nara-mini-thazin", "nara-mini-ko-banyar", "nara-mini-htet-myat"), config.onDevice.voices.map { it.id })
        assertTrue(config.onDevice.voices.all { it.kind == "nara-mini" && it.languages == listOf("my") && it.files.size == 3 })
        // Each voice has a short sample on the mirror, played before its download (made from its gate's takes); so has
        // the cloned voice, as an example cloned from a bench speaker.
        (config.onDevice.voices + config.onDevice.models.filter { it.task == "clone" }).forEach { v ->
            val sample = assertNotNull(v.sample, "${v.id}: no sample")
            assertEquals("${v.id}.sample.wav", sample.name)
            assertTrue(sample.url == "https://github.com/Alalkipgen/Auto-Flow/releases/download/models-1/${sample.name}" && sample.bytes < 1_000_000, v.id)
            assertTrue(File("../.github/models-mirror.txt").readLines().any { it.startsWith("${sample.name} ${sample.bytes} ${sample.sha256} ") }, "${v.id}: sample not mirrored")
        }
        assertEquals("nara-mini-shoon", config.onDevice.voiceFor("my")?.id)
        assertEquals(mapOf("nara-mini-shoon" to "default", "nara-mini-thazin" to "pass", "nara-mini-ko-banyar" to "pass", "nara-mini-htet-myat" to "pass"), config.onDevice.voices.associate { it.id to it.gate.getValue("my") })
        assertEquals(mapOf("nara-mini-shoon" to 1.0, "nara-mini-thazin" to 1.0, "nara-mini-ko-banyar" to 0.85, "nara-mini-htet-myat" to 0.95), config.onDevice.voices.associate { it.id to it.speed })
        assertEquals(listOf("nara-mini-shoon", "misaki-us-gold"), config.onDevice.voicePair("nara-mini-shoon").map { it.id })
        assertEquals(null, config.onDevice.voiceFor("en"))
        // Voice cloning: VoxCPM2 is below the bar for Burmese (5.7 % against 4.6 %, within the floor), so a ⚠ choice and
        // never a voice of its own — the voices above stay as they are. It peaks over 3 GB: Desktop only, with the
        // program of this system (Linux or Windows on x64), and nothing on Android or another system.
        val clone = config.onDevice.models.first { it.id == "voxcpm2" }
        assertEquals(mapOf("my" to "below"), clone.gate)
        val match = clone.bench.getValue("my")
        assertTrue(match.match != null && match.matchBar != null && match.match!! > match.matchBar!!, "the voice match is over its bar")
        assertTrue((clone.peakRamMb ?: 0) > io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModel.ANDROID_MAX_PEAK_MB)
        assertTrue(config.onDevice.voices.none { it.id == "voxcpm2" })
        assertEquals(listOf("voxcpm2", "llama-tts-linux-x64"), config.onDevice.forPlatform(null, "linux-x64").clonePair.map { it.id })
        assertEquals(listOf("voxcpm2", "llama-tts-windows-x64"), config.onDevice.forPlatform(null, "windows-x64").clonePair.map { it.id })
        assertEquals(emptyList(), config.onDevice.forPlatform(null, "macos-arm64").clonePair)
        assertEquals(emptyList(), android.clonePair)
        // A phone that fits lists it only once a phone run gave its figures (the owner's guarded opt-in).
        val phone = config.onDevice.forPlatform(io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModel.ANDROID_MAX_PEAK_MB, "android", phoneClone = true)
        assertEquals(if (clone.onPhone() == null) emptyList() else listOf("voxcpm2"), phone.clonePair.map { it.id })
        assertEquals("nara-mini-shoon", android.voiceFor("my")?.id)
    }
}
