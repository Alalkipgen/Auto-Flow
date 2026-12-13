package io.github.alalkipgen.autoflow.core.recap

import io.github.alalkipgen.autoflow.core.hash.Sha256
import io.github.alalkipgen.autoflow.core.model.ArtifactId
import kotlin.time.Instant
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

/*
 * Recap data v2. Read and written by Studio v2 screens; v1 ([Recap], [RecapScript])
 * stays readable and is converted by [RecapMigration].
 */

/** The story, an `rs` v2 artifact: each story change writes a new one. */
@Serializable
@SerialName("RecapStory")
data class RecapStory(
    val schemaVersion: Int = SCHEMA_VERSION,
    /** [SOURCE_GEMINI], [SOURCE_MANUAL] or [SOURCE_QUICK]. */
    val source: String,
    val style: RecapStyle = RecapStyle.PLAIN,
    val register: RecapRegister = RecapRegister.SPOKEN,
    val blocks: List<RecapBlock>,
    /** `v2` when ✨ Write script used the v2 rule pack (reported speech, so lint L9 checks it); null = v1 or by hand. */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val prompts: String? = null,
    /**
     * The syllables per second ✨ Write script sized this story with when it was the voice's measured Voice pace; lint's
     * Too long checks the story at the same rate. null = lint's rate (older stories and unmeasured voices).
     */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val rate: Double? = null,
) {
    val durationMs: Long get() = blocks.sumOf { it.durationMs }

    companion object {
        const val SCHEMA_VERSION = 2
        const val SOURCE_GEMINI = "gemini"
        const val SOURCE_MANUAL = "manual"
        const val SOURCE_QUICK = "quick"
    }
}

/** Spoken (everyday) or written (literary) Burmese for the narration. */
@Serializable
@SerialName("RecapRegister")
enum class RecapRegister {
    @SerialName("SPOKEN") SPOKEN,
    @SerialName("WRITTEN") WRITTEN,
}

/** Hook style for the first narration block. */
@Serializable
@SerialName("RecapHookStyle")
enum class RecapHookStyle {
    /** Open with a question that teases the main conflict. */
    @SerialName("QUESTION") QUESTION,
    /** Open with a striking quote or line of dialogue from the movie. */
    @SerialName("QUOTE") QUOTE,
    /** Open by dropping straight into the action with no setup. */
    @SerialName("ACTION") ACTION,
    /** No specific hook instruction; let the AI decide. */
    @SerialName("DEFAULT") DEFAULT,
}

/** One narration block: movie [clips] played in order; captions show [textMy], TTS speaks [speakMy] when set. */
@Serializable
@SerialName("RecapBlock")
data class RecapBlock(
    val id: String,
    val clips: List<RecapClip>,
    val textMy: String = "",
    val speakMy: String? = null,
    /** The ledger beats this block tells (Watch Mode); empty = not from a ledger, and never written then. */
    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val beatIds: List<String> = emptyList(),
    /** The clip matcher may show film an earlier block already uses; never written while false. */
    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val repeat: Boolean = false,
    /**
     * Film moment, marked by the owner (never by the model): the block plays the film's own sound with no narration.
     * Its text is kept but neither spoken nor captioned; unmarking brings it back. Never written while false.
     */
    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val film: Boolean = false,
) {
    val durationMs: Long get() = clips.sumOf { it.durationMs }
}

/** A movie range `[inMs, outMs)`. */
@Serializable
@SerialName("RecapClip")
data class RecapClip(val inMs: Long, val outMs: Long) {
    val durationMs: Long get() = outMs - inMs
}

@Serializable
@SerialName("RecapSources")
data class RecapSources(
    val subtitles: String? = null,
    val subtitleTrack: Int? = null,
    val summary: String? = null,
    val transcript: ArtifactId? = null,
)

@Serializable
@SerialName("TakeSource")
enum class TakeSource {
    @SerialName("TTS") TTS,
    @SerialName("RECORDED") RECORDED,
    @SerialName("IMPORTED") IMPORTED,
    @SerialName("POLISHED") POLISHED,
}

/**
 * A narration take of block [block]. Stale when [spokenHash] ≠ [SpokenText.hash] of the block; provider / model /
 * voice are null for takes made before the voice lock (voice unknown).
 *
 * Take onset: [leadMs] is the silence before the voice starts and [speechMs] the voice from there to its last sound
 * (the Dubbing measure, `PcmWav.voicedMs`); null = not measured yet (older takes are measured once and saved). The
 * export cuts the lead, so the voice starts on its caption; the fit uses [spokenMs].
 */
@Serializable
@SerialName("BlockTake")
data class BlockTake(
    val block: String,
    val audio: ArtifactId,
    val source: TakeSource,
    val provider: String? = null,
    val model: String? = null,
    val voice: String? = null,
    val durationMs: Long,
    val spokenHash: String,
    val createdAt: Instant? = null,
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val leadMs: Long = 0,
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val speechMs: Long? = null,
) {
    /** How long the voice speaks once its lead is cut: [speechMs], else the whole file. */
    val spokenMs: Long get() = speechMs ?: durationMs

    /** This take with its onset measured from [voiced] (lead, speech; null = silent or not a WAV: the whole file). */
    fun withOnset(voiced: Pair<Long, Long>?): BlockTake =
        if (voiced == null) copy(leadMs = 0, speechMs = durationMs) else copy(leadMs = voiced.first, speechMs = voiced.second)
}

@Serializable
@SerialName("RecapAudio")
data class RecapAudio(
    val movieVolume: Double = Recap.MOVIE_VOLUME_LOW,
    val bgm: ArtifactId? = null,
    val bgmVolume: Double = 0.18,
    val duck: Boolean = true,
    val polish: Boolean = true,
    val trimSilence: Boolean = false,
    val loudnessLufs: Double = -14.0,
    /** Off = the mix is left as it is (no `loudnorm`). */
    val loudness: Boolean = true,
    /**
     * The movie's sound under the narration is its music & effects — the movie's voices removed on
     * the device (`voice-removal`) — at [movieVolume]; off (and old projects) = the movie's own sound.
     */
    val removeVoices: Boolean = false,
)

@Serializable
@SerialName("RecapCaptions")
data class RecapCaptions(
    val burn: Boolean = true,
    val style: String = "default",
    /** x, y, w, h as 0–1 of the frame. */
    val rect: List<Double> = listOf(0.05, 0.78, 0.9, 0.17),
    /** Block id → chunk boundaries (ms into the take) the owner dragged; absent = automatic. */
    val chunkEdits: Map<String, List<Long>> = emptyMap(),
)

/** `project.recap` v2. [layers] and [quick] stay opaque until their tasks type them. */
@Serializable
@SerialName("RecapV2")
data class RecapV2(
    val rightsConfirmed: Boolean = false,
    val movie: RecapMovie? = null,
    val targetMs: Long = Recap.DEFAULT_TARGET_MS,
    val scenes: List<RecapScene> = emptyList(),
    val sceneThreshold: Int = Scenes.THRESHOLD_NORMAL,
    val sources: RecapSources = RecapSources(),
    val story: ArtifactId? = null,
    val storyApproved: Boolean = false,
    val voiceLock: VoiceLock? = null,
    val takes: List<BlockTake> = emptyList(),
    /** Block id → chosen take's audio. */
    val chosenTakes: Map<String, ArtifactId> = emptyMap(),
    /** Block id → Smart Fit choice. */
    val fit: Map<String, String> = emptyMap(),
    /** What a block with no [fit] choice uses: EXTEND (older projects), RECOMMENDED for new ones. Never written while EXTEND. */
    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val fitDefaults: FitDefaults = FitDefaults.EXTEND,
    /** Block lead per block (block id → ms, 0–1000): how far into its clip the voice starts ([blockLead]). Never written while empty. */
    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val blockLeads: Map<String, Long> = emptyMap(),
    /** Composited layers. */
    val layers: List<Layer> = emptyList(),
    val audio: RecapAudio = RecapAudio(),
    val captions: RecapCaptions = RecapCaptions(),
    val looks: List<Look> = emptyList(),
    val quality: ExportQuality = ExportQuality.AUTO,
    val quick: JsonElement? = null,
    /** Picture: blur boxes over the movie, the space around it. */
    val visual: RecapVisual = RecapVisual(),
    /** Caption appearance (colour, size, stroke). Stored here for direct access; `captions.burn` controls whether captions are burned. */
    val captionStyle: CaptionStyle = CaptionStyle(),
    /**
     * Recap caption fit: lines on screen, 1 or 2; 0 = by the frame (16:9 one line, 9:16 and 1:1 two). Beside
     * [captionStyle], not in it, so a look preset keeps it. Never written while 0.
     */
    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val captionLines: Int = 0,
    /**
     * Recap caption line length: "LONG" (the frame's whole safe width) or "SHORT" (about two thirds of it); "" = by the
     * frame (16:9 Short, 9:16 and 1:1 Long). Measured in pixels (Caption Fit). Never written while "".
     */
    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val captionLength: String = "",
    /** Publish Kit text. */
    val publishKit: PublishKit? = null,
    /** Hook style for the first narration block. */
    val hookStyle: RecapHookStyle = RecapHookStyle.DEFAULT,
    /** Credit / source line appended to the last block. Empty = no credit. */
    val creditLine: String = "",
    /** ✨ Write script presets; null = none chosen. Never written while null — older projects load unchanged. */
    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val preset: ScriptPreset? = null,
    /** Watch Mode's beat ledger and its approval; null = no Watch Mode. Never written while null. */
    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val watch: io.github.alalkipgen.autoflow.core.watch.RecapWatch? = null,
) {
    /** Convenience: whether captions are burned (delegates to [captions]). */
    val burnCaptions: Boolean get() = captions.burn
    /** Convenience: movie audio volume under narration (delegates to [audio]). */
    val movieVolume: Double get() = audio.movieVolume
    /** Alias for [story] — used by code that hasn't been updated from v1 yet. */
    val script: ArtifactId? get() = story
    /** Picked scenes (scenes with picked=true), for backward-compat with v1 UI code. */
    val picked: List<RecapScene> get() = scenes.filter { it.picked }
    /** Total ms of picked scenes. */
    val pickedMs: Long get() = picked.sumOf { it.durationMs }
    /** Whether the story is approved; alias for [storyApproved]. */
    val scriptApproved: Boolean get() = storyApproved
    /** Subtitle path from sources; backward-compat with v1 UI code. */
    val subtitles: String? get() = sources.subtitles
    val subtitleTrack: Int? get() = sources.subtitleTrack
    /** Voice source: TTS when voiceLock is set, else RECORDED. */
    val voiceSource: VoiceSource get() = if (voiceLock != null) VoiceSource.TTS else VoiceSource.RECORDED
    /** TTS voice from voiceLock, or the default. */
    val ttsVoice: String get() = voiceLock?.voice ?: Recap.DEFAULT_TTS_VOICE
    /** Script style from the story artifact — not stored in RecapV2 directly; callers set _style in RecapModel. */
    val style: RecapStyle get() = RecapStyle.PLAIN
    /** Script register — not stored in RecapV2 directly. */
    val register: RecapRegister get() = RecapRegister.SPOKEN
    /** The Smart Fit choice saved for block [blockId] (`fit` is keyed by block id), null = none ([fitDefaults] decides). */
    fun fitChoice(blockId: String): FitChoice? =
        fit[blockId]?.let { runCatching { FitChoice.valueOf(it) }.getOrNull() }?.let { if (it == FitChoice.NEXT_RANGE) FitChoice.EXTEND else it }
    /** Block [blockId]'s lead: its [blockLeads] entry held to 0…`RecapFit.MAX_LEAD_MS`, else `RecapFit.LEAD_MS` (200 ms). */
    fun blockLead(blockId: String): Long = blockLeads[blockId]?.coerceIn(0, RecapFit.MAX_LEAD_MS) ?: RecapFit.LEAD_MS
    /** This recap with block [blockId]'s lead set to [ms] (held to 0…1000; the default 200 ms removes the entry). */
    fun withBlockLead(blockId: String, ms: Long): RecapV2 = ms.coerceIn(0, RecapFit.MAX_LEAD_MS).let { held ->
        copy(blockLeads = if (held == RecapFit.LEAD_MS) blockLeads - blockId else blockLeads + (blockId to held))
    }
    /** The chosen take of [blockId], else its newest. */
    fun takeFor(blockId: String): BlockTake? {
        val mine = takes.filter { it.block == blockId }
        val chosen = chosenTakes[blockId]
        return mine.lastOrNull { it.audio == chosen } ?: mine.lastOrNull()
    }
}

/** Block ids for migrated stories: `b_` + 8 hex of SHA-256("<index>:<startMs>-<endMs>"). */
fun migratedBlockId(index: Int, startMs: Long, endMs: Long): String =
    "b_" + Sha256.hex("$index:$startMs-$endMs".encodeToByteArray()).take(8)
