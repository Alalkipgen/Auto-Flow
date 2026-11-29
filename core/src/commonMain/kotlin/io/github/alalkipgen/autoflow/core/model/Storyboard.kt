package io.github.alalkipgen.autoflow.core.model

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * One storyboard version, stored as an `sb` artifact: the analysis it came from and every shot with its timing and
 * spec. `project.storyboards` lists the versions; switching back re-puts these specs as `sp` artifacts (same bytes,
 * same ids), so a version can always be restored.
 */
@Serializable
@SerialName("StoryboardVersion")
data class StoryboardVersion(
    val schemaVersion: Int = SCHEMA_VERSION,
    val analysis: ArtifactId? = null,
    val shots: List<StoryboardShot>,
    /**
     * P10-5 (D-116): the lyrics this version was made for, one hash per sung line (`LyricsChange.hashes`), so a later
     * lyric change can say which lines and shots it touches. Null for versions made before (never written while null).
     */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val lyricLines: List<String>? = null,
    /** P10-6 (D-117): the cuts follow synced lyric lines (`SyncedSplitter`); false = estimated (labelled). Never written while false. */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val syncedTiming: Boolean = false,
) {
    companion object {
        const val SCHEMA_VERSION = 1
    }
}

@Serializable
@SerialName("StoryboardShot")
data class StoryboardShot(
    val number: Int,
    val startMs: Long,
    val durationMs: Long,
    val section: Section? = null,
    val spec: ShotSpec,
)
