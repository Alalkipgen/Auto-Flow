package io.github.alalkipgen.autoflow.core.model

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * The copied source video of a tool project: `RecapMovie` plus [fps]. [audioLeadMs] is when its sound starts against
 * its picture (audio `start_time` − video `start_time`; source sound alignment puts the sound on the picture's timeline).
 */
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
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val audioLeadMs: Long = 0,
    /** The size of the file the owner chose when import rewrapped it (`.ts` → `source/movie.mkv`); 0 = [file] is that file. */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val originalSizeBytes: Long = 0,
    /** The link Link import downloaded it from; null = a picked file. VM render can fetch the video by it. */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val link: String? = null,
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
    /**
     * "Video with subtitles": the burned captions' look (Movie Recap's caption style: colour, outline or box, size,
     * Caption Place); null = Clean, Medium, at the bottom. Never written while null.
     */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val burnStyle: io.github.alalkipgen.autoflow.core.recap.CaptionStyle? = null,
    /** The burn's Caption Fit: lines 1 / 2 and "SHORT" / "LONG"; 0 / "" = by the frame. Never written while default. */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val burnLines: Int = 0,
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val burnLength: String = "",
    /** Translate with a chat app: the `.srt` sent out, waiting for its answer; null = none. Never written while null. */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val chat: ChatExport? = null,
)

/**
 * The lines Translate with a chat app sent out: those of [version] that Translate would send ([replaceEdited] = typed
 * lines too), within [fromMs]–[toMs] when set (a long film goes out in parts). The answer is checked against exactly
 * these lines.
 */
@Serializable
@SerialName("ChatExport")
data class ChatExport(
    val version: ArtifactId,
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val replaceEdited: Boolean = false,
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val fromMs: Long? = null,
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val toMs: Long? = null,
    /** The Translate card's style ("" = spoken) and names, for Copy instructions. */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val style: String = "",
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val names: List<io.github.alalkipgen.autoflow.core.subtitles.TranslateName> = emptyList(),
)
