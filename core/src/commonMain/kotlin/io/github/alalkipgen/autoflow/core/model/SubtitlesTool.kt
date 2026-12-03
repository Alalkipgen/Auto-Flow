package io.github.alalkipgen.autoflow.core.model

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** The copied source video of a Phase 7 tool project (specs/quick-tools.md §3): `RecapMovie` plus [fps]. */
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

/** `project.subtitles` of a [Mode.SUBTITLES] project (D-77). */
@Serializable
@SerialName("SubtitlesTool")
data class SubtitlesTool(
    val schemaVersion: Int = 1,
    val video: SourceVideo? = null,
    /** The current `st` version (D-79); null until a source is chosen. Saves move only this pointer. */
    val current: ArtifactId? = null,
    /**
     * F5 U-5 (D-223): Quick Subtitles / Quick Dub while it runs ([QuickRun]); null = step by step (every project before
     * U-5, and one whose Quick run ended or was turned into step by step). Not written while null.
     */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val quick: QuickRun? = null,
)
