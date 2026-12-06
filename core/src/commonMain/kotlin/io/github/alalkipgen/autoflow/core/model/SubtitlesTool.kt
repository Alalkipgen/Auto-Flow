package io.github.alalkipgen.autoflow.core.model

import io.github.alalkipgen.autoflow.core.recap.CaptionStyle
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** The copied source video of a tool project: `RecapMovie` plus [fps]. */
@Serializable
@SerialName("SourceVideo")
data class SourceVideo(
    val file: String,
    val sizeBytes: Long,
    val durationMs: Long,
    val width: Int = 0,
    val height: Int = 0,
    val fps: Double? = null,
    val hasAudio: Boolean = true,
)

/** `project.subtitles` of a [Mode.SUBTITLES] project. */
@Serializable
@SerialName("SubtitlesTool")
data class SubtitlesTool(
    val schemaVersion: Int = 1,
    val video: SourceVideo? = null,
    /** The current `st` version; null until a source is chosen. Saves move only this pointer. */
    val current: ArtifactId? = null,
    /**
     * Quick Subtitles / Quick Dub while it runs ([QuickRun]); null = step by step (every project before
     * Quick tools, and one whose Quick run ended or was turned into step by step). Not written while null.
     */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val quick: QuickRun? = null,
    /** Video with subtitles: the look ("CLEAN" / "BOXED" / "OUTLINE") last chosen; "" = Clean. Never written while "". */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val burnLook: String = "",
    /** Video with subtitles: the size ("SMALL" / "MEDIUM" / "LARGE") last chosen; "" = Medium. Never written while "". */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val burnSize: String = "",
    /**
     * Video with subtitles: the caption style (Movie Recap's and Dubbing's — preset, colour, outline, box, size); null = [burnLook]
     * at [burnSize] (every project before it). Once set, [burnLook] / [burnSize] are cleared. Never written while null.
     */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val burnStyle: CaptionStyle? = null,
    /** Video with subtitles: lines on screen (1 / 2); 0 = by the video's frame. Never written while 0. */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val burnLines: Int = 0,
    /** Video with subtitles: line length ("SHORT" / "LONG"); "" = by the video's frame. Never written while "". */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val burnLength: String = "",
    /** Video with subtitles: moved by hand (Bottom / Middle / Top, nudged); null = the bottom of the safe area. Never written while null. */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val burnPlace: io.github.alalkipgen.autoflow.core.recap.CaptionPlace? = null,
)
