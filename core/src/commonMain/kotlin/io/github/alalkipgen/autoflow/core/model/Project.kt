package io.github.alalkipgen.autoflow.core.model

import kotlin.time.Instant
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

/** Root of `project.json` (specs/project-format.md §2). */
@Serializable
@SerialName("Project")
data class Project(
    val schemaVersion: Int = SCHEMA_VERSION,
    val id: String,
    val name: String,
    val mode: Mode,
    val createdAt: Instant,
    val updatedAt: Instant,
    val settings: ProjectSettings = ProjectSettings(),
    val globalStyle: GlobalStyle = GlobalStyle(),
    val characters: List<Character> = emptyList(),
    val analysis: ArtifactId? = null,
    /** Line timings of the song (`tx`, [io.github.alalkipgen.autoflow.core.lyrics.LyricTimings]; D-30). */
    val lyricTiming: ArtifactId? = null,
    val storyboards: List<ArtifactId> = emptyList(),
    val currentStoryboard: ArtifactId? = null,
    val shots: List<Shot> = emptyList(),
    /** RenderGraph (specs/render-graph.md), typed by the PLAN 1D RenderGraph task; kept opaque so nothing is lost. */
    val timeline: JsonElement? = null,
    val flowCredits: FlowCredits = FlowCredits(),
    /** Movie Recap state v2 (docs/specs/studio-v2.md §2, D-36); null in Music Video projects. */
    val recap: io.github.alalkipgen.autoflow.core.recap.RecapV2? = null,
    /** Subtitles tool state (D-77); never written when null, so other projects keep their bytes (D-78). */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val subtitles: SubtitlesTool? = null,
    /** Voice & Audio tool state (D-77); never written when null (D-78). */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val voice: VoiceTool? = null,
    /** Dubbing state (D-83); never written when null (D-78). */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val dubbing: DubbingTool? = null,
    /** P10-11 (D-123): the lyric lines' Burmese for the captions, by original line; never written while empty. */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val lyricTranslations: List<io.github.alalkipgen.autoflow.core.lyrics.LyricTranslation> = emptyList(),
) {
    companion object {
        const val SCHEMA_VERSION = 2
    }
}

/**
 * [textModel] and [imageModel] are references into `config/models.json` (e.g. `ref:models.text.default`), never
 * literal model names (D-10).
 */
@Serializable
@SerialName("ProjectSettings")
data class ProjectSettings(
    val ratio: Ratio = Ratio.R9_16,
    val clipMs: Long = 8_000,
    val durationMs: Long = 0,
    val storyboardMode: StoryboardMode = StoryboardMode.NARRATIVE,
    val songStyle: String = "",
    val videoStyle: String = "",
    val mood: String = "",
    val textModel: String = "ref:models.text.default",
    val imageModel: String = "ref:models.image.default",
    /** Storyboard "Snap cuts to beat" (Q-12, D-32): cuts move onto the nearest beat within ±250 ms. */
    val snapToBeat: Boolean = false,
    /**
     * Music Video lyric fit (P10-3): lines on screen 1 / 2, 0 = automatic by the frame (landscape 1, else 2). Never
     * written while default, so other projects keep their bytes (D-78).
     */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val lyricLines: Int = 0,
    /** Music Video lyric line length: "SHORT" (`subtitles.shortCharsPerLine`) or "LONG" (`subtitles.maxCharsPerLine`). */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val lyricLength: String = "SHORT",
    /**
     * P10-1 (D-113): the language of the human-facing storyboard text (`sceneMy`, the analysis' `themeMy` …), or Both
     * (P10-2, D-114). Null = not chosen: Burmese once the project has a storyboard (old projects unchanged), else by the
     * lyrics ([io.github.alalkipgen.autoflow.core.lyrics.LyricsLanguage.defaultScene]). Never written while null (D-78).
     */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val sceneLang: SceneLang? = null,
    /** P10-7 (D-118): the user's optional "MV idea" for the storyboard. Never written while blank. */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val mvIdea: String = "",
    /** P10-7 (D-118): what the storyboard should avoid ("Avoid"). Never written while blank. */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val avoid: String = "",
    /**
     * P10-9 (D-120): the Music Video lyric style — the Recap / Dubbing caption style (size, colour, outline or box).
     * null = white with the automatic outline, as before. Never written while null.
     */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val lyricStyle: io.github.alalkipgen.autoflow.core.recap.CaptionStyle? = null,
    /** P10-9 (D-120): where the lyrics sit, always inside the safe area. Never written while BOTTOM. */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val lyricPosition: LyricPosition = LyricPosition.BOTTOM,
    /**
     * P10-10 (D-121): the Music Video watermark / logo — the Dubbing watermark (an image copied into the project's
     * `library/`, its corner and width), drawn inside the safe area. Never written while null.
     */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val mvWatermark: DubWatermark? = null,
    /** P10-10b (D-122): the song's fade in / out at the video's start / end, in ms (0 = none). Never written while 0. */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val songFadeInMs: Int = 0,
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val songFadeOutMs: Int = 0,
    /**
     * P11-5b (D-146): "Read numbers as words" — SAFE numbers in the speech text (Recap, Dubbing, Voice & Audio) are
     * spoken as Burmese words; captions keep the digits. Off by default (opt-in until its bench gate passes, Q-55);
     * existing projects are never switched on. Never written while false.
     */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val numbersAsWords: Boolean = false,
    /** P10-10b (D-122): the song's volume (1.0 = as it is). Never written while 1.0. */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val songVolume: Double = 1.0,
    /**
     * P10-10b (D-122): a short dissolve where the song's section changes (verse → chorus …) instead of a cut; every
     * shot still starts at its own song time. Never written while false.
     */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val sectionDissolve: Boolean = false,
    /** P10-11 (D-123): the captions' languages — the original lyrics (default), original + Burmese, or Burmese only. */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val captionLangs: io.github.alalkipgen.autoflow.core.lyrics.CaptionLangs = io.github.alalkipgen.autoflow.core.lyrics.CaptionLangs.ORIGINAL,
    /** P10-11b (D-124): a title card over the video's first seconds and an end card over its last ("" = none). */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val titleCard: String = "",
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val endCard: String = "",
    /** P10-11b (D-124): line karaoke — with synced timings the next line waits, dimmed, under the line being sung. */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val karaoke: Boolean = false,
)

/** P10-9 (D-120): the Music Video lyrics' place in the frame. */
@Serializable
enum class LyricPosition {
    @SerialName("bottom") BOTTOM,
    @SerialName("middle") MIDDLE,
    @SerialName("top") TOP,
}

/**
 * The storyboard's scene language (P10-1, D-113): Burmese, English, or [BOTH] (P10-2, D-114: each shot has a scene in
 * each language — the lyrics' language in `sceneMy`, the other in `sceneAltMy`). A [ShotSpec.sceneLang] is never BOTH.
 */
@Serializable
enum class SceneLang {
    @SerialName("my") BURMESE,
    @SerialName("en") ENGLISH,
    @SerialName("both") BOTH,
}

/** Model-bound visual style. [hash] (`gs_…`) is derived from the other fields when the project is saved. */
@Serializable
@SerialName("GlobalStyle")
data class GlobalStyle(
    val visual: String = "",
    val palette: String = "",
    val lighting: String = "",
    val camera: String = "",
    val negative: String = "",
    val hash: String = "",
)

/**
 * [token] is referenced as `{{TOKEN}}` in `*En` fields; [descriptionEn] replaces it at compile time.
 *
 * P11-11 story memory (next-level §6.8, D-157): [castId] (P001…), [gender], [ageGroup] and [relationsMy] are optional
 * and never written while unset, so older projects keep their bytes. [confirmed] = false for an entry the AI made (a
 * hint until the owner confirms it); everything the owner typed is confirmed, and a confirmed [nameMy] is locked —
 * prompts give it as the one spelling ([io.github.alalkipgen.autoflow.core.prompt.StoryMemory]).
 */
@Serializable
@SerialName("Character")
@OptIn(ExperimentalSerializationApi::class)
data class Character(
    val token: String,
    val nameMy: String = "",
    val descriptionEn: String = "",
    val refImages: List<ArtifactId> = emptyList(),
    @EncodeDefault(EncodeDefault.Mode.NEVER) val castId: String? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val gender: CastGender? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val ageGroup: CastAge? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val relationsMy: String? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val confirmed: Boolean = true,
)

/** P11-11 (§6.8): who a character is, for the story memory; UNKNOWN = not said. */
@Serializable
@SerialName("CastGender")
enum class CastGender { @SerialName("MALE") MALE, @SerialName("FEMALE") FEMALE, @SerialName("UNKNOWN") UNKNOWN }

@Serializable
@SerialName("CastAge")
enum class CastAge { @SerialName("CHILD") CHILD, @SerialName("ADULT") ADULT, @SerialName("ELDER") ELDER, @SerialName("UNKNOWN") UNKNOWN }

@Serializable
@SerialName("Shot")
data class Shot(
    val number: Int,
    val startMs: Long,
    val durationMs: Long,
    val section: Section? = null,
    val lyricsMy: String = "",
    val spec: ArtifactId? = null,
    val promptIr: ArtifactId? = null,
    val refImages: List<ArtifactId> = emptyList(),
    val chosenRef: ArtifactId? = null,
    val videos: List<ArtifactId> = emptyList(),
    val acceptedVideo: ArtifactId? = null,
    val approvals: Approvals = Approvals(),
    val handoff: Handoff = Handoff(),
)

/** Per-shot approval flags (specs/workflow-and-approval.md "Approval flags"). */
@Serializable
@SerialName("Approvals")
data class Approvals(
    val storyboard: Boolean = false,
    val prompt: Boolean = false,
    val ref: Boolean = false,
    val video: Boolean = false,
)

@Serializable
@SerialName("Handoff")
data class Handoff(
    val state: HandoffState = HandoffState.NONE,
    val sentAt: Instant? = null,
    val pass: Pass = Pass.DRAFT,
    val note: String? = null,
)

/** Flow credits are logged by hand; costs are never computed in code (D-10). */
@Serializable
@SerialName("FlowCredits")
data class FlowCredits(
    val manualLog: List<CreditEntry> = emptyList(),
)

@Serializable
@SerialName("CreditEntry")
data class CreditEntry(
    /** ISO calendar date, `YYYY-MM-DD`. */
    val date: String,
    val credits: Int,
    val shot: Int? = null,
)
