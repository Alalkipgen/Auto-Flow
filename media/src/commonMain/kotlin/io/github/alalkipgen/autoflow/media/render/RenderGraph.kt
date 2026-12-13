package io.github.alalkipgen.autoflow.media.render

import io.github.alalkipgen.autoflow.core.model.ArtifactId
import io.github.alalkipgen.autoflow.core.model.Ratio
import io.github.alalkipgen.autoflow.core.recap.FrameBackground
import io.github.alalkipgen.autoflow.core.recap.Layer
import io.github.alalkipgen.autoflow.core.recap.Look
import io.github.alalkipgen.autoflow.core.recap.RecapMask
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * What one render produces: an ordered clip strip, an optional music track, text overlays
 * and the output format. Written next to every render as `exports/<name>.rendergraph.json` (artifact kind `rg`)
 * and kept as `project.timeline`. The same graph compiles to the same ffmpeg command on desktop and Android.
 */
@Serializable
@SerialName("RenderGraph")
data class RenderGraph(
    val schemaVersion: Int = SCHEMA_VERSION,
    val clips: List<Clip>,
    val audio: AudioTrack? = null,
    val overlays: List<Overlay> = emptyList(),
    val output: Output,
    /** Narration takes over the clips' own sound (Movie Recap); not used together with [audio]. */
    val voice: VoiceTrack? = null,
    /** Picture changes for every [Clip.source] clip (Movie Recap looks). */
    val looks: List<Look> = emptyList(),
    /** Composited layers: BLUR, IMAGE, TEXT, BORDER, BACKGROUND drawn in list order. */
    val layers: List<Layer> = emptyList(),
    /** Blur boxes over every [Clip.source] clip, 0–1 of the source picture, drawn before the looks. */
    val masks: List<RecapMask> = emptyList(),
    /** What fills the frame around a [Clip.source] clip whose shape differs from the output. */
    val background: FrameBackground = FrameBackground.BARS,
    /** `#RRGGBB` for [FrameBackground.COLOUR]. */
    val backgroundColour: String = "#000000",
    /**
     * Absolute path to the background image for [FrameBackground.IMAGE]; resolved by the runner.
     * Null = not set.
     */
    val backgroundImageFile: String? = null,
) {
    /** Output length: the clip strip minus crossfade overlaps. */
    val durationMs: Long
        get() = clips.withIndex().sumOf { (i, c) -> c.durationMs - if (i > 0) c.crossfadeMs else 0 }

    /** Film moments: some clips play the film's own sound at full level ([Clip.film]), so the clips' sound is needed. */
    val hasFilm: Boolean get() = clips.any { it.film }

    companion object {
        const val SCHEMA_VERSION = 1
    }
}

/**
 * One shot on the strip. [artifact] null = placeholder card ("#NN — pending", [label]) for a shot without an
 * accepted video, shown for [trimOutMs] − [trimInMs]. [transition] is the change from the previous clip into this one.
 * [source] (used when [artifact] is null) is a project file such as the recap movie; past its end the last frame holds.
 */
@Serializable
@SerialName("Clip")
data class Clip(
    val artifact: ArtifactId?,
    val trimInMs: Long = 0,
    val trimOutMs: Long,
    val transition: Transition = Transition.CUT,
    val transitionMs: Int = 0,
    val label: String = "",
    val source: String? = null,
    /** < 1.0 slows the clip with `setpts` (Smart Fit SLOW_VIDEO). 1.0 = no change. */
    val slowFactor: Float = 1f,
    /**
     * Freeze frame: how much of the source plays from [trimInMs]; the picture then holds its last frame and the clip's
     * own sound fades out (80 ms) and is silent until [durationMs], the output length. Null = the whole clip plays.
     */
    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val sourceDurationMs: Long? = null,
    /**
     * Film moment (a narrated render): this clip plays the movie's own track at gain 1.0 — never [VoiceTrack.clipsSound]
     * — faded in and out over `RenderCompiler.FILM_FADE_MS` at its edges, and the background music goes down under it.
     * The other clips then play at [VoiceTrack.clipsVolume] each. Never written while false.
     */
    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val film: Boolean = false,
) {
    val durationMs: Long get() = trimOutMs - trimInMs

    /** How much of the source plays: [sourceDurationMs] within the clip, else the whole clip. */
    val playMs: Long get() = sourceDurationMs?.coerceIn(1, maxOf(1, durationMs)) ?: durationMs

    /** The last frame holds after [playMs] (Freeze frame). */
    val holds: Boolean get() = playMs < durationMs
    val crossfadeMs: Long get() = if (transition == Transition.CROSSFADE) transitionMs.toLong() else 0
}

@Serializable
@SerialName("Transition")
enum class Transition {
    @SerialName("CUT") CUT,
    @SerialName("CROSSFADE") CROSSFADE,
}

/**
 * The song. [offsetMs] > 0 starts it that late in the video, < 0 skips that much of the song. With [muteClips] the
 * clips' own sound is dropped; otherwise it plays under the song at [clipsVolume].
 */
@Serializable
@SerialName("AudioTrack")
data class AudioTrack(
    val file: String,
    val offsetMs: Long = 0,
    val fadeInMs: Int = 0,
    val fadeOutMs: Int = 0,
    val muteClips: Boolean = true,
    val clipsVolume: Double = 0.3,
    /** The song's own volume (1.0 = as it is). */
    val volume: Double = 1.0,
)

/**
 * Narration: each cue's file starts at [VoiceCue.startMs] of the output; the clips' own sound plays under it at
 * [clipsVolume] (0 = off).
 */
@Serializable
@SerialName("VoiceTrack")
data class VoiceTrack(
    val cues: List<VoiceCue>,
    val clipsVolume: Double = 0.2,
    /** Voice polish on every cue (high-pass, de-noise, compressor; `AudioFilters.voicePolish`). */
    val polish: Boolean = false,
    /** Background music under everything, looped and faded, ducked under the narration when [MusicBed.duck]. */
    val music: MusicBed? = null,
    /** Final loudness target (single-pass `loudnorm`), e.g. −14 LUFS; null = left as mixed. */
    val loudnessLufs: Double? = null,
    /**
     * The movie clips' sound (`Clip.source`) is read from this file at the same times instead of the movie's
     * own track — the movie's music & effects from voice removal, as long as the movie; like [VoiceCue.file].
     */
    val clipsSound: String? = null,
)

/** Background music for a narrated render; [file] like [VoiceCue.file]. */
@Serializable
@SerialName("MusicBed")
data class MusicBed(val file: String, val volume: Double = 0.18, val duck: Boolean = true)

/**
 * [file] is relative to the project folder (an `au` artifact) or absolute.
 * [speedFactor] > 1.0 applies `atempo` to fit the voice in a shorter scene (Smart Fit SPEED).
 * [slowFactor] < 1.0 applies `setpts` to slow down the companion video clip (Smart Fit SLOW_VIDEO).
 * [trimStartMs] is cut from the file's start (a take's lead, take onset), so the voice itself starts at [startMs].
 */
@Serializable
@SerialName("VoiceCue")
data class VoiceCue(
    val file: String,
    val startMs: Long,
    val speedFactor: Float = 1f,
    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val trimStartMs: Long = 0,
)

/**
 * A text overlay (lyrics, title card), drawn by libass from the fonts dir. [font] is the family name inside a
 * font file of that dir, [sizePx] the em size in output pixels (as in the Compose preview), [color] `#RRGGBB` or
 * `#AARRGGBB`. Long Burmese lines are broken by the caller with `\n` (no auto-wrap).
 */
@Serializable
@SerialName("Overlay")
data class Overlay(
    val text: String,
    val startMs: Long,
    val endMs: Long,
    val font: String,
    val sizePx: Int,
    val color: String = "#FFFFFF",
    val position: Pos = Pos.BOTTOM,
    val anim: Anim = Anim.NONE,
    /** When set, the text is centred at this height (0–1 of the frame) instead of [position] (captions on a mask). */
    val centerY: Float? = null,
    /** A see-through dark box behind the text instead of the outline (caption style). */
    val box: Boolean = false,
    /** Outline / stroke width in pixels at the output resolution. 0 = use default auto outline. */
    val strokeWidth: Int = 0,
    /** Outline colour `#RRGGBB`. Used when [strokeWidth] > 0. */
    val strokeColour: String = "#000000",
    /** When set, the text is centred at this x (0–1 of the frame) instead of the middle (a TEXT layer's rect). */
    val centerX: Float? = null,
    /** Caption Place nudges: the block moves this share of the frame's width / height (then stays inside the frame). */
    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val nudgeX: Float = 0f,
    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val nudgeY: Float = 0f,
    /** Word karaoke steps ([WordKaraoke]), by text offset; empty = the whole text in [color]. */
    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val karaoke: List<KaraokeStep> = emptyList(),
)

@Serializable
@SerialName("Pos")
enum class Pos {
    @SerialName("TOP") TOP,
    @SerialName("CENTER") CENTER,
    @SerialName("BOTTOM") BOTTOM,
}

@Serializable
@SerialName("Anim")
enum class Anim {
    @SerialName("NONE") NONE,
    @SerialName("FADE") FADE,
}

/** Encoder settings of a [RenderPreset]: Preview = fast proxy, Export = final quality. */
@Serializable
@SerialName("Quality")
enum class Quality(val x264Preset: String, val crf: Int, val audioBitrate: String) {
    @SerialName("PREVIEW") PREVIEW("ultrafast", 23, "128k"),
    @SerialName("EXPORT") EXPORT("slow", 18, "192k"),
}

@Serializable
@SerialName("Output")
data class Output(
    val ratio: Ratio,
    val width: Int,
    val height: Int,
    val fps: Int,
    val quality: Quality,
    val preset: String,
)
