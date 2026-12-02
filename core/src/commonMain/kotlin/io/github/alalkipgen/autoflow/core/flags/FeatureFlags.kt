package io.github.alalkipgen.autoflow.core.flags

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * `config/features.json` (docs/specs/studio-v2.md §1, D-41), overridden by the app settings `featureOverrides`
 * (Self-test → "Preview features"). Only the UI reads flags; `:core` rules never depend on them.
 */
@Serializable
@SerialName("FeatureFlags")
data class FeatureFlags(
    val schemaVersion: Int = SCHEMA_VERSION,
    val studioV2: Boolean = false,
    val quickRecap: Boolean = false,
    /** Phase 7 quick tools (D-84): a Home tile is enabled only when its flag is on and its route works. */
    val tools: Tools = Tools(),
    val labs: Labs = Labs(),
    /** P11-8a: the v2 prompt rule pack (opt-in until the owner's blind reading, P11-8b). */
    val prompts: Prompts = Prompts(),
) {
    /** Every flag by its override key: `studioV2`, `quickRecap`, `labs.dubbing`, … */
    fun asMap(): Map<String, Boolean> = linkedMapOf(
        STUDIO_V2 to studioV2,
        QUICK_RECAP to quickRecap,
        TOOLS_SUBTITLES to tools.subtitles,
        TOOLS_VOICE_AUDIO to tools.voiceAudio,
        "labs.dubbing" to labs.dubbing,
        "labs.edgeVoices" to labs.edgeVoices,
        LABS_SPEAKER_DUB to labs.speakerDub,
        LABS_WATCH_MODE to labs.watchMode,
        LABS_MANUAL_AI to labs.manualAi,
        LABS_HIGHLIGHTS to labs.highlights,
        LABS_DENOISE to labs.denoise,
        LABS_OCR_SUBTITLES to labs.ocrSubtitles,
        PROMPTS_V2 to prompts.v2,
    )

    /** These flags with [overrides] applied; unknown keys are ignored (an old settings file must not break start-up). */
    fun withOverrides(overrides: Map<String, Boolean>): FeatureFlags {
        if (overrides.isEmpty()) return this
        fun v(key: String, current: Boolean) = overrides[key] ?: current
        return copy(
            studioV2 = v(STUDIO_V2, studioV2),
            quickRecap = v(QUICK_RECAP, quickRecap),
            tools = Tools(subtitles = v(TOOLS_SUBTITLES, tools.subtitles), voiceAudio = v(TOOLS_VOICE_AUDIO, tools.voiceAudio)),
            labs = Labs(
                dubbing = v("labs.dubbing", labs.dubbing),
                edgeVoices = v("labs.edgeVoices", labs.edgeVoices),
                speakerDub = v(LABS_SPEAKER_DUB, labs.speakerDub),
                watchMode = v(LABS_WATCH_MODE, labs.watchMode),
                manualAi = v(LABS_MANUAL_AI, labs.manualAi),
                highlights = v(LABS_HIGHLIGHTS, labs.highlights),
                denoise = v(LABS_DENOISE, labs.denoise),
                ocrSubtitles = v(LABS_OCR_SUBTITLES, labs.ocrSubtitles),
            ),
            prompts = Prompts(v2 = v(PROMPTS_V2, prompts.v2)),
        )
    }

    companion object {
        const val SCHEMA_VERSION = 1
        const val STUDIO_V2 = "studioV2"
        const val QUICK_RECAP = "quickRecap"
        const val TOOLS_SUBTITLES = "tools.subtitles"
        const val TOOLS_VOICE_AUDIO = "tools.voiceAudio"
        const val LABS_DUBBING = "labs.dubbing"
        const val LABS_SPEAKER_DUB = "labs.speakerDub"
        const val LABS_WATCH_MODE = "labs.watchMode"
        const val LABS_MANUAL_AI = "labs.manualAi"
        const val LABS_HIGHLIGHTS = "labs.highlights"
        const val LABS_DENOISE = "labs.denoise"
        const val LABS_OCR_SUBTITLES = "labs.ocrSubtitles"
        const val PROMPTS_V2 = "prompts.v2"

        private val json = Json { ignoreUnknownKeys = true; isLenient = true; coerceInputValues = true }

        /** Lenient: a missing or broken file gives every flag off, never a crash. */
        fun parse(text: String?): FeatureFlags =
            if (text.isNullOrBlank()) FeatureFlags()
            else try {
                json.decodeFromString(serializer(), text)
            } catch (e: IllegalArgumentException) { // includes SerializationException
                FeatureFlags()
            }

        /** The bundled file overridden by the settings. */
        fun load(fileText: String?, overrides: Map<String, Boolean>): FeatureFlags = parse(fileText).withOverrides(overrides)
    }
}

/** Phase 7 quick tools (D-84), each off until its route ships; `voiceAudio` arrives with V-1. */
@Serializable
@SerialName("Tools")
data class Tools(
    val subtitles: Boolean = false,
    val voiceAudio: Boolean = false,
)

/** Experimental features, off until their PLAN Labs item ships. */
@Serializable
@SerialName("Labs")
data class Labs(
    val dubbing: Boolean = false,
    val edgeVoices: Boolean = false,
    /**
     * Phase 12 (next-level §8): speaker-aware Dubbing — who says each line, a voice per speaker. Off until the P12-0
     * bench passes and P12-5 is clean (D-162: not passed yet).
     */
    val speakerDub: Boolean = false,
    /**
     * Phase 13 (next-level §9): Watch Mode Recap — the AI watches a low-resolution copy of the movie and writes a beat
     * ledger the user approves. Off until the P13-0 bench and P13-7 pass.
     */
    val watchMode: Boolean = false,
    /**
     * Phase 14 N-14b (D-182): Settings → AI offers "Manual (copy and paste)" for text — the user copies each request
     * into any chatbot and pastes its JSON answer, checked like an API answer. Off until the owner tries it.
     */
    val manualAi: Boolean = false,
    /**
     * Phase 14 N-12b (D-184): "Shorts ideas" under the approved beats — 15–60 s clips the Shorts finder picks from the
     * ledger (D-183). Needs [watchMode] too (no ledger without it). Off until the owner tries it.
     */
    val highlights: Boolean = false,
    /**
     * Phase 14 N-11b (D-187): Clean up sound → Reduce noise offers "Speech (RNNoise)" — ffmpeg's `arnndn` with the
     * shipped model (D-186), only when the ffmpeg build has the filter. Voice recordings only. Off until the owner tries it.
     */
    val denoise: Boolean = false,
    /**
     * Phase 14 N-9b (D-190): the Subtitles source card offers "Read burned-in subtitles" — the bottom of the picture read
     * every half second by Gemini (D-189's 2 fps, the rate that passed), deduped into a new version. Off until the owner tries it.
     */
    val ocrSubtitles: Boolean = false,
)

/**
 * P11-8a: [v2] = Recap script, Dubbing and Subtitles translation use the v2 rule pack (the `docs/prompts` v2 files). Off in
 * the shipped file: it becomes the default only after the P11-8b gate and the owner's blind reading.
 */
@Serializable
@SerialName("Prompts")
data class Prompts(
    val v2: Boolean = false,
)
