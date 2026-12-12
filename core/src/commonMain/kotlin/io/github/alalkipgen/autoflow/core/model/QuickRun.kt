package io.github.alalkipgen.autoflow.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** The two Quick tools (Quick Subtitles and Quick Dub). */
@Serializable
@SerialName("QuickTool")
enum class QuickTool {
    @SerialName("subtitles") SUBTITLES,
    @SerialName("dub") DUB,
}

/**
 * Where a Quick run is: [CONFIRM] waits on the one Quick card; [TRANSCRIBE], [TRANSLATE], [SPEAK] and [EXPORT]
 * run by themselves; [REVIEW] waits on the one approval (Quick Subtitles: the lines, then Export opens; Quick Dub: the
 * Dub script's own Approve).
 */
@Serializable
@SerialName("QuickStage")
enum class QuickStage {
    @SerialName("confirm") CONFIRM,
    @SerialName("transcribe") TRANSCRIBE,
    @SerialName("translate") TRANSLATE,
    @SerialName("review") REVIEW,
    @SerialName("speak") SPEAK,
    @SerialName("export") EXPORT,
}

/**
 * `project.subtitles.quick`: a Quick Subtitles or Quick Dub run of a normal Subtitles / Dubbing project —
 * one confirm card ([QuickStage.CONFIRM]: how the speech is heard, and for Dub the voice), one approval
 * ([QuickStage.REVIEW]), everything else by itself up to the export draft. [lang] / [engine] are the confirm card's
 * spoken language and how it is heard (`MediaTranscribeRequest.ON_DEVICE` / `GEMINI`); null = the Transcribe defaults.
 * [model] is the on-device speech model picked on the card (null = the language's own) — a Quick run never picks a choice by itself.
 * The run never sends anything before Start on its card, and every step stays the same project's normal step.
 */
@Serializable
@SerialName("QuickRun")
data class QuickRun(
    val tool: QuickTool,
    val stage: QuickStage = QuickStage.CONFIRM,
    val lang: String? = null,
    val engine: String? = null,
    val model: String? = null,
)

/** The order of a Quick run; pure. */
object QuickRuns {
    /** [tool]'s stages in order: Subtitles ends on the approval (Export opens), Dub goes on to the voices and the video. */
    fun stages(tool: QuickTool): List<QuickStage> = when (tool) {
        QuickTool.SUBTITLES -> listOf(QuickStage.CONFIRM, QuickStage.TRANSCRIBE, QuickStage.TRANSLATE, QuickStage.REVIEW)
        QuickTool.DUB -> listOf(QuickStage.CONFIRM, QuickStage.TRANSCRIBE, QuickStage.TRANSLATE, QuickStage.REVIEW, QuickStage.SPEAK, QuickStage.EXPORT)
    }

    /** The stage after [stage]; null = the run is over and the project goes on step by step. */
    fun next(tool: QuickTool, stage: QuickStage): QuickStage? = stages(tool).let { s -> s.indexOf(stage).takeIf { it >= 0 }?.let { s.getOrNull(it + 1) } }

    /** Runs by itself once started (no card waits on the user). */
    fun automatic(stage: QuickStage): Boolean = stage == QuickStage.TRANSCRIBE || stage == QuickStage.TRANSLATE ||
        stage == QuickStage.SPEAK || stage == QuickStage.EXPORT

    /** 1-based place of [stage] among the steps after the confirm card ("Step 2 of 5"), with their count. */
    fun place(tool: QuickTool, stage: QuickStage): Pair<Int, Int> = stages(tool).drop(1).let { s -> (s.indexOf(stage) + 1).coerceAtLeast(0) to s.size }
}
