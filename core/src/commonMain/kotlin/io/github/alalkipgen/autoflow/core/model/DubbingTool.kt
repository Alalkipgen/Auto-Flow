package io.github.alalkipgen.autoflow.core.model

import io.github.alalkipgen.autoflow.core.recap.BoxRectSerializer
import io.github.alalkipgen.autoflow.core.recap.CaptionStyle
import io.github.alalkipgen.autoflow.core.recap.MaskStrength
import io.github.alalkipgen.autoflow.core.recap.VoiceLock
import io.github.alalkipgen.autoflow.core.recap.WatermarkAnchor
import io.github.alalkipgen.autoflow.core.recap.WatermarkSize
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** The owner approved the dub script whose spoken lines hash to [hash] (`DubRules.hash`: ids and spoken text), at [at] (epoch ms). */
@Serializable
@SerialName("DubApproval")
data class DubApproval(val hash: String, val at: Long)

/**
 * A line's dub voice: the `au` take [au], spoken for take key [key] (`DubRules.takeKey`), with [ms] of voice after
 * the [leadMs] of silence before it (trailing silence not counted) — what the fit (`DubFit`) measures.
 */
@Serializable
@SerialName("DubTake")
data class DubTake(val au: ArtifactId, val key: String, val ms: Long, val leadMs: Long = 0)

/**
 * Original sound under the dub: [LOWER] to [volume] (music and effects stay) or [MUTE] (everything goes). [duck]
 * (Lower only): [volume] only while the Burmese voice speaks, back up to `dubbing.betweenVolume` between lines.
 * [REMOVE]: the original voices removed on the device (`voice-removal`), its music and effects at
 * [volume] (1.0) under the dub; where voice removal cannot run, the export plays the original as Lower at
 * `dubbing.originalVolume` instead and says why. A new Dubbing project starts at Remove where the device offers it.
 */
@Serializable
@SerialName("DubOriginal")
data class DubOriginal(
    val mode: String = LOWER,
    val volume: Double = 0.15,
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val duck: Boolean = false,
) {
    companion object {
        const val LOWER = "lower"
        const val MUTE = "mute"
        const val REMOVE = "remove"
    }

    /** Lower with Louder between lines: the only mode whose original is ducked (Mute and Remove never are). */
    val ducked: Boolean get() = mode == LOWER && duck
}

/** Where a dub's blur box starts: a strip, a logo corner, or a box placed anywhere ([CUSTOM], as many as needed). */
@Serializable
@SerialName("DubMaskKind")
enum class DubMaskKind(val rect: List<Float>) {
    /** The original video's own subtitles. */
    @SerialName("BOTTOM") BOTTOM(listOf(0f, 0.8f, 1f, 0.17f)),
    @SerialName("TOP") TOP(listOf(0f, 0.03f, 1f, 0.12f)),
    @SerialName("LOGO_TL") LOGO_TL(listOf(0.02f, 0.03f, 0.22f, 0.13f)),
    @SerialName("LOGO_TR") LOGO_TR(listOf(0.76f, 0.03f, 0.22f, 0.13f)),
    @SerialName("LOGO_BL") LOGO_BL(listOf(0.02f, 0.84f, 0.22f, 0.13f)),
    @SerialName("LOGO_BR") LOGO_BR(listOf(0.76f, 0.84f, 0.22f, 0.13f)),
    @SerialName("CUSTOM") CUSTOM(listOf(0.3f, 0.3f, 0.4f, 0.2f)),
    ;

    /** Full-width strips move only up / down. */
    val isStrip: Boolean get() = this == BOTTOM || this == TOP
}

/** A box over the video: [rect] = `[x, y, w, h]` in 0–1 of the picture; [fill] null = blurred, else `#RRGGBB`. */
@Serializable
@SerialName("DubMask")
data class DubMask(val kind: DubMaskKind, @Serializable(with = BoxRectSerializer::class) val rect: List<Float>, val fill: String? = null) {
    val centerY: Float get() = rect.getOrElse(1) { 0f } + rect.getOrElse(3) { 0f } / 2
}

/**
 * The dub's watermark / logo: the image [file] (project-relative, `library/watermark-<hash>.<ext>`, picked or
 * taken from a Brand Kit), [widthPercent] of the video's width (aspect kept) at [anchor], over the boxes and under the
 * subtitles, at Movie Recap's opacity.
 */
@Serializable
@SerialName("DubWatermark")
data class DubWatermark(
    val file: String,
    val anchor: WatermarkAnchor = WatermarkAnchor.BOTTOM_RIGHT,
    val widthPercent: Int = WatermarkSize.MEDIUM,
)

/**
 * Background music under the dub: the audio [file] (project-relative, `library/music-<hash>.<ext>`, chosen or
 * taken from the Library; [name] = the name it had), looped to the video's length at [volume] with Movie Recap's fades,
 * and lowered to `DubDuck.MUSIC_UNDER_VOICE` of it while the Burmese voice speaks when [duck].
 */
@Serializable
@SerialName("DubMusic")
data class DubMusic(val file: String, val name: String = "", val volume: Double = 0.18, val duck: Boolean = true)

/**
 * A person who speaks in a dub: [id] `S1`, `S2`… (what `SubtitleCue.speaker` holds),
 * [nameMy] the name shown to the user (any language; empty = only the id), [gender] and [ageGroup] (pick the Burmese
 * pronouns), [voice] the TTS voice for this person's lines (`voiceId`, kept as a full [VoiceLock] so every
 * line keeps the voice-lock rule; null = the project's [DubbingTool.lock]), [castId] the story-memory character
 * (P001…) when linked. [confirmed]: false while it is the speaker pass's suggestion, true once the user checked it.
 * Model-facing, never shown: [voiceEn] = the model's short description of the voice, [sampleCue] = the cue whose sound
 * is sent as this voice's sample in later requests. The optional fields are never written while unset.
 */
@Serializable
@SerialName("DubSpeaker")
data class DubSpeaker(
    val id: String,
    val nameMy: String = "",
    val gender: CastGender = CastGender.UNKNOWN,
    val ageGroup: CastAge = CastAge.UNKNOWN,
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val voice: VoiceLock? = null,
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val castId: String? = null,
    val confirmed: Boolean = false,
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val voiceEn: String = "",
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val sampleCue: String? = null,
    /** This person's style (`VoiceTakes.TONES`); null = the project's [DubbingTool.tone]. */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val tone: String? = null,
    /** This person's speed (`VoiceTakes.SPEEDS`); null = normal. */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val speed: Double? = null,
    /** The Library voice card (`SavedVoice.id`) this person's voice, style and speed came from; null = none. */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val card: String? = null,
)

/**
 * `project.dubbing` of a [Mode.DUBBING] project (docs/specs/dubbing.md). The video and the current `st` version live
 * in `project.subtitles` as in a Subtitles project, so Video / Translate reuse the Subtitles screens; the
 * spoken lines (`spokenMy`) live on the `st` cues. [takes]: cue id → its [DubTake]. [captionStyle]: how the burned
 * Burmese subtitles look (Movie Recap's [CaptionStyle]; the default = the boxed white Medium of before, and a
 * project that keeps it writes nothing new). [masks]: the blur / colour boxes over the video's own subtitles, logos and
 * other things, blurred at [blurStrength]; [captionsOnBox] = the Burmese subtitles sit on the lowest box in the
 * lower half (the old subtitles' band). [watermark]: the image on every frame, null = none. [music]: the
 * background music, null = none. [size]: the export's short side (`DubSize`: 1080 / 720), 0 = the
 * video's own size. [speakers]: who speaks the lines (`SubtitleCue.speaker` = a [DubSpeaker.id]), in id
 * order; empty = one voice for every line, as before. [burnLines] / [burnLength]: the burned subtitles' Caption Fit
 * (1 / 2 lines, "SHORT" / "LONG"; 0 / "" = by the frame). None of these is written while it keeps its default.
 */
@Serializable
@SerialName("DubbingTool")
data class DubbingTool(
    val schemaVersion: Int = 1,
    val scriptApproved: DubApproval? = null,
    /** The video ([io.github.alalkipgen.autoflow.core.dubbing.DubRules.videoKey]) the owner agreed to dub past the length limit; null = none. */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val lengthOk: String? = null,
    /** The line count the owner agreed to on the length card after Transcribe; null = the first card, which counts by length. */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val lengthLines: Int? = null,
    val lock: VoiceLock? = null,
    val tone: String? = null,
    val takes: Map<String, DubTake> = emptyMap(),
    val original: DubOriginal = DubOriginal(),
    val burnSubtitles: Boolean = false,
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val captionStyle: CaptionStyle = DEFAULT_CAPTIONS,
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val masks: List<DubMask> = emptyList(),
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val blurStrength: MaskStrength = MaskStrength.STRONG,
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val captionsOnBox: Boolean = true,
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val watermark: DubWatermark? = null,
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val music: DubMusic? = null,
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val size: Int = 0,
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val speakers: List<DubSpeaker> = emptyList(),
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val burnLines: Int = 0,
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val burnLength: String = "",
    /**
     * Voice offset per line (cue id → ms, −1000…+2000): where the line's voice starts against its time
     * (`DubRules.effectiveStartMs`). Not part of the line, so the approval and the takes stay.
     */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val voiceOffsets: Map<String, Long> = emptyMap(),
) {
    companion object {
        /** The burned subtitles before caption styles: white, Medium, on the see-through dark box. */
        val DEFAULT_CAPTIONS = CaptionStyle(box = true)
    }
}
