package io.github.alalkipgen.autoflow.core.config

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * `config/tools.json`: tunables of the tool projects. The defaults here equal the
 * shipped file, so a missing or broken file changes nothing; unknown keys are ignored (a newer file must not break start-up).
 */
@Serializable
@SerialName("ToolsConfig")
data class ToolsConfig(
    val schemaVersion: Int = SCHEMA_VERSION,
    val transcribe: Transcribe = Transcribe(),
    val translate: Translate = Translate(),
    val subtitles: Subtitles = Subtitles(),
    val tts: Tts = Tts(),
    val burn: Burn = Burn(),
    val clean: Clean = Clean(),
    val dubbing: Dubbing = Dubbing(),
    val readBack: ReadBack = ReadBack(),
    /** Recap Smart Fit limits (from the Voice Bench). */
    val smartFit: io.github.alalkipgen.autoflow.core.recap.SmartFitConfig = io.github.alalkipgen.autoflow.core.recap.SmartFitConfig(),
    /** Pause finding. */
    val silence: Silence = Silence(),
    /** Watch Mode: the low-resolution copy that is uploaded instead of the movie. */
    val watch: Watch = Watch(),
    /**
     * Voice speed limits by voice ([VoiceSpeedLimits]): Dubbing reads them through `DubRules.speedLimit`, and Smart
     * Fit gets a copy when the file is read. A voice not in the map gets the tool's `maxVoiceSpeed`.
     */
    val voiceSpeedLimits: Map<String, Double> = VoiceSpeedLimits.SHIPPED,
) {
    @Serializable
    data class Transcribe(
        val chunkMaxMs: Long = 600_000,
        val silenceWindowMs: Long = 30_000,
        val overlapMs: Long = 2_000,
        val languages: List<String> = listOf("auto", "en", "ko", "zh", "yue", "th", "ja", "hi", "my"),
    )

    @Serializable
    data class Translate(val batchLines: Int = 40, val contextLines: Int = 5, val style: String = "spoken")

    /**
     * Subtitle checks and nudges. [maxCharsPerLine] = the "Line too long" check, in average characters measured by the
     * caption widths (`SubtitleChecks.width`). [minCueMs] = also the shortest part a long burned caption is split into.
     * Burned line lengths (Short / Long) are Caption Fit's, measured in pixels of the frame, not set here.
     */
    @Serializable
    data class Subtitles(val minCueMs: Long = 700, val maxCharsPerLine: Int = 42, val maxLines: Int = 2, val nudgeMs: Long = 100)

    @Serializable
    data class Tts(val maxCharsPerPart: Int = 500, val partGapMs: Long = 300, val m4aBitrate: String = "160k", val tones: JsonObject = TONES) {
        /** The TTS `style` text of a tone chip (`calm`, `lively`, `news`, `story`); null for no tone or an unknown one. */
        fun style(tone: String?): String? = tone?.let { (tones[it] as? JsonPrimitive)?.takeIf { p -> p.isString }?.content?.takeIf(String::isNotBlank) }

        companion object {
            val TONES = JsonObject(mapOf(
                "calm" to "Read calmly and warmly, at an easy pace.",
                "lively" to "Read in a lively, upbeat and energetic way.",
                "news" to "Read clearly and evenly, like a news presenter.",
                "story" to "Read like a storyteller, with warmth and gentle expression.",
            ).mapValues { JsonPrimitive(it.value) })
        }
    }

    @Serializable
    data class Burn(val x264Preset: String = "veryfast", val crf: Int = 20)

    /** Clean up sound: a pause longer than [pauseMs] becomes [keepMs] long; Before / After plays the first [previewMs]. */
    @Serializable
    data class Clean(val pauseMs: Long = 700, val keepMs: Long = 350, val previewMs: Long = 30_000)

    @Serializable
    data class Dubbing(
        val minGapMs: Long = 100,
        val maxVoiceSpeed: Double = 1.0,
        val originalVolume: Double = 0.15,
        val maxSourceMs: Long = 600_000,
        /** Past [maxSourceMs] once the owner agreed for this video (`DubbingTool.lengthOk`): this limit, 0 = none. */
        val customMaxMs: Long = 0,
        val stemGroup: Int = 50,
        /** The original sound between lines when it is lowered only while the voice speaks. */
        val betweenVolume: Double = 1.0,
        /** Ducking fades this long, and lines closer than [duckHoldMs] stay down together. */
        val duckRampMs: Long = 300,
        val duckHoldMs: Long = 1_000,
        /** The original goes down this long before the dub's voice and comes back this long after it. */
        val duckPadStartMs: Long = 150,
        val duckPadEndMs: Long = 250,
        /** Dub coverage (pre-flight): two voices may overlap this long; the original voice heard back up this long in a line is reported. */
        val maxOverlapMs: Long = 50,
        val minLeakMs: Long = 300,
        /** A drawn dub picture of twice this or longer is made in pieces this long (Resume loses one piece at most). */
        val pictureSegmentMs: Long = 600_000,
    )

    /**
     * Read-back: clips per transcription request, and the syllable error rates above which a
     * take is DIFF / BAD (10 % / 25 % until the Voice Bench calibrates them per voice).
     */
    @Serializable
    data class ReadBack(val clipsPerRequest: Int = 10, val diffCer: Double = 0.10, val badCer: Double = 0.25)

    /**
     * Pause finding. [mode] `fixed` (shipped) = each tool's own threshold, as before;
     * `adaptive` = the floor from the sound itself ([io.github.alalkipgen.autoflow.core.audio.AdaptiveSilence]:
     * [percentile]th percentile of the [frameMs] levels + [marginDb], clamped [floorMinDb] … [floorMaxDb]; pauses of at
     * least [minPauseMs], sounds shorter than [minSpeechMs] are not speech). First user: transcription chunking;
     * SilenceTrim and Smart Fit keep −40 dB either way. An unknown mode is `fixed`.
     */
    @Serializable
    data class Silence(
        val mode: String = FIXED,
        val percentile: Int = 20,
        val marginDb: Double = 2.5,
        val floorMinDb: Double = -37.0,
        val floorMaxDb: Double = -27.0,
        val minPauseMs: Long = 650,
        val minSpeechMs: Long = 450,
        val frameMs: Int = 50,
    ) {
        val adaptive: Boolean get() = mode == ADAPTIVE

        companion object {
            const val FIXED = "fixed"
            const val ADAPTIVE = "adaptive"
        }
    }

    /**
     * Watch Mode's proxy: the short side at most [proxyShortSide] px, [fps] frames per second
     * ([slowFps] = the 0.5 fps option), H.264 at [videoKbps], mono AAC at [audioKbps] and [audioRate] Hz.
     */
    @Serializable
    data class Watch(
        val proxyShortSide: Int = 360,
        val fps: Double = 1.0,
        val slowFps: Double = 0.5,
        val videoKbps: Int = 100,
        val audioKbps: Int = 24,
        val audioRate: Int = 16_000,
    )

    companion object {
        const val SCHEMA_VERSION = 1
        private val json = Json { ignoreUnknownKeys = true; isLenient = true }

        /** The shipped text, or the defaults when it is missing or cannot be read. */
        fun parse(text: String?): ToolsConfig =
            if (text.isNullOrBlank()) ToolsConfig()
            else try {
                json.decodeFromString(serializer(), text).let { it.copy(smartFit = it.smartFit.copy(voiceSpeedLimits = it.voiceSpeedLimits)) }
            } catch (e: IllegalArgumentException) { // includes SerializationException
                ToolsConfig()
            }
    }
}
