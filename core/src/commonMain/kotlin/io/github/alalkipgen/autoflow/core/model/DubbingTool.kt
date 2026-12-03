package io.github.alalkipgen.autoflow.core.model

import io.github.alalkipgen.autoflow.core.recap.CaptionStyle
import io.github.alalkipgen.autoflow.core.recap.MaskStrength
import io.github.alalkipgen.autoflow.core.recap.VoiceLock
import io.github.alalkipgen.autoflow.core.recap.WatermarkAnchor
import io.github.alalkipgen.autoflow.core.recap.WatermarkSize
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** The owner approved the dub script whose spoken lines hash to [hash] (`DubRules.hash`), at [at] (epoch ms). */
@Serializable
@SerialName("DubApproval")
data class DubApproval(val hash: String, val at: Long)

/**
 * A line's dub voice (D-2): the `au` take [au], spoken for take key [key] (`DubRules.takeKey`), with [ms] of voice after
 * the [leadMs] of silence before it (trailing silence not counted) — what the fit (`DubFit`) measures.
 */
@Serializable
@SerialName("DubTake")
data class DubTake(val au: ArtifactId, val key: String, val ms: Long, val leadMs: Long = 0)

/**
 * Original sound under the dub (D-83): [LOWER] to [volume] (music and effects stay) or [MUTE] (everything goes). [duck]
 * (D-110, Lower only): [volume] only while the Burmese voice speaks, back up to `dubbing.betweenVolume` between lines.
 * [REMOVE] (F5 U-6c, D-217): the original voices removed on the device (`voice-removal`), its music and effects at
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

    /** Lower with Louder between lines (D-110): the only mode whose original is ducked (Mute and Remove never are). */
    val ducked: Boolean get() = mode == LOWER && duck
}

/** Where a dub's blur box starts (D-107): a strip, a logo corner, or a box placed anywhere ([CUSTOM], as many as needed). */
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

/** A box over the video (D-107): [rect] = `[x, y, w, h]` in 0–1 of the picture; [fill] null = blurred, else `#RRGGBB`. */
@Serializable
@SerialName("DubMask")
data class DubMask(val kind: DubMaskKind, val rect: List<Float>, val fill: String? = null) {
    val centerY: Float get() = rect.getOrElse(1) { 0f } + rect.getOrElse(3) { 0f } / 2
}

/**
 * The dub's watermark / logo (D-108): the image [file] (project-relative, `library/watermark-<hash>.<ext>`, picked or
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
 * Background music under the dub (D-110): the audio [file] (project-relative, `library/music-<hash>.<ext>`, chosen or
 * taken from the Library; [name] = the name it had), looped to the video's length at [volume] with Movie Recap's fades,
 * and lowered to `DubDuck.MUSIC_UNDER_VOICE` of it while the Burmese voice speaks when [duck].
 */
@Serializable
@SerialName("DubMusic")
data class DubMusic(val file: String, val name: String = "", val volume: Double = 0.18, val duck: Boolean = true)

/**
 * A person who speaks in a dub (P12-1, next-level §6.8, D-163): [id] `S1`, `S2`… (what `SubtitleCue.speaker` holds),
 * [nameMy] the name shown to the user (any language; empty = only the id), [gender] and [ageGroup] (pick the Burmese
 * pronouns, P12-4), [voice] the TTS voice for this person's lines (§6.8 `voiceId`, kept as a full [VoiceLock] so every
 * line keeps the voice-lock rule, D-35; null = the project's [DubbingTool.lock]), [castId] the story-memory character
 * (P001…) when linked. [confirmed]: false while it is the speaker pass's suggestion (R7), true once the user checked it.
 * Model-facing, never shown: [voiceEn] = the model's short description of the voice, [sampleCue] = the cue whose sound
 * is sent as this voice's sample in later requests (P12-2). The optional fields are never written while unset.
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
    /** F5 U-2 (D-222): this person's style (`VoiceTakes.TONES`); null = the project's [DubbingTool.tone]. */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val tone: String? = null,
    /** F5 U-2: this person's speed (`VoiceTakes.SPEEDS`); null = normal. */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val speed: Double? = null,
    /** F5 U-2: the Library voice card (`SavedVoice.id`) this person's voice, style and speed came from; null = none. */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val card: String? = null,
)

/**
 * `project.dubbing` of a [Mode.DUBBING] project (specs/dubbing.md §3, D-83). The video and the current `st` version live
 * in `project.subtitles` as in a Subtitles project (D-88), so Video / Translate reuse the Subtitles screens; the
 * spoken lines (`spokenMy`) live on the `st` cues. [takes]: cue id → its [DubTake] (D-2). [captionStyle]: how the burned
 * Burmese subtitles look (D-106, Movie Recap's [CaptionStyle]; the default = the boxed white Medium of before, and a
 * project that keeps it writes nothing new). [masks]: the blur / colour boxes over the video's own subtitles, logos and
 * other things (D-107), blurred at [blurStrength]; [captionsOnBox] = the Burmese subtitles sit on the lowest box in the
 * lower half (the old subtitles' band). [watermark]: the image on every frame (D-108), null = none. [music]: the
 * background music (D-110), null = none. [size]: the export's short side (D-111, `DubSize`: 1080 / 720), 0 = the
 * video's own size. [speakers] (P12-1): who speaks the lines (`SubtitleCue.speaker` = a [DubSpeaker.id]), in id
 * order; empty = one voice for every line, as before. None of these is written while it keeps its default.
 */
@Serializable
@SerialName("DubbingTool")
data class DubbingTool(
    val schemaVersion: Int = 1,
    val scriptApproved: DubApproval? = null,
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
) {
    companion object {
        /** The burned subtitles before D-106: white, Medium, on the see-through dark box. */
        val DEFAULT_CAPTIONS = CaptionStyle(box = true)
    }
}
