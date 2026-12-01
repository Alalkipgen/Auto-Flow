package io.github.alalkipgen.autoflow.core.workflow

import io.github.alalkipgen.autoflow.core.model.Project
import io.github.alalkipgen.autoflow.core.model.Shot
import io.github.alalkipgen.autoflow.core.recap.RecapV2
import io.github.alalkipgen.autoflow.core.watch.BeatLedger
import io.github.alalkipgen.autoflow.core.watch.BeatLedgers

/** Why an action is not allowed. The UI maps each value to a message; it never re-implements the rule. */
enum class Blocker {
    EMPTY_LYRICS, NO_DURATION, INVALID_CLIP_LENGTH,
    NO_SPEC, STORYBOARD_NOT_APPROVED,
    NO_PROMPT, PROMPT_NOT_APPROVED, PROMPT_STALE,
    NO_CHOSEN_REF, REF_NOT_APPROVED,
    NO_VIDEOS, NO_ACCEPTED_VIDEOS,
    // Movie Recap (RecapRules, D-33)
    NO_RIGHTS, NO_MOVIE, NO_PICKED_SCENES, NO_SCRIPT_SOURCE, NO_SCRIPT, SCRIPT_OUTDATED, BLANK_SEGMENT,
    SCRIPT_NOT_APPROVED, NO_VOICE,
    // Watch Mode beat ledger (P13-3a, next-level §6.9, D-174)
    NO_LEDGER, LEDGER_OUTDATED, LEDGER_EMPTY, LEDGER_INVALID, LEDGER_NOT_APPROVED,
}

/** Result of a gate check: allowed when there are no [blockers]. */
data class Gate(val blockers: List<Blocker>) {
    val allowed: Boolean get() = blockers.isEmpty()

    companion object {
        val ALLOWED = Gate(emptyList())
        fun of(vararg checks: Pair<Boolean, Blocker>) = Gate(checks.filter { !it.first }.map { it.second })
    }
}

enum class ApprovalStep { STORYBOARD, PROMPT, REF, VIDEO }

/** Approval gates (specs/workflow-and-approval.md "Gates"). Pure functions; the UI only reflects their result. */
object WorkflowRules {
    /** Lyrics live in `source/`, not in project.json, so the caller passes them in. */
    fun canGenerateStoryboard(project: Project, lyricsMy: String): Gate = Gate.of(
        lyricsMy.isNotBlank() to Blocker.EMPTY_LYRICS,
        (project.settings.durationMs > 0) to Blocker.NO_DURATION,
        (project.settings.clipMs > 0) to Blocker.INVALID_CLIP_LENGTH,
    )

    /** P10-4 "✎ Write it myself": no AI, so lyrics are optional; only the song length and clip length are needed. */
    fun canWriteStoryboard(project: Project): Gate = Gate.of(
        (project.settings.durationMs > 0) to Blocker.NO_DURATION,
        (project.settings.clipMs > 0) to Blocker.INVALID_CLIP_LENGTH,
    )

    fun canCompilePrompt(shot: Shot): Gate = Gate.of(
        (shot.spec != null) to Blocker.NO_SPEC,
        shot.approvals.storyboard to Blocker.STORYBOARD_NOT_APPROVED,
    )

    fun canGenerateRef(project: Project, shot: Shot, lookup: ArtifactLookup): Gate = Gate.of(
        (shot.promptIr != null) to Blocker.NO_PROMPT,
        shot.approvals.prompt to Blocker.PROMPT_NOT_APPROVED,
        !Stale.prompt(project, shot, lookup) to Blocker.PROMPT_STALE,
    )

    /** The chosen reference may be user-uploaded. */
    fun canHandoff(shot: Shot): Gate = Gate.of(
        (shot.chosenRef != null) to Blocker.NO_CHOSEN_REF,
        shot.approvals.ref to Blocker.REF_NOT_APPROVED,
    )

    fun canAccept(shot: Shot): Gate = Gate.of(shot.videos.isNotEmpty() to Blocker.NO_VIDEOS)

    /** Needs at least one accepted video; [placeholderShots] lists what renders as "#NN — pending" cards. */
    fun canRender(project: Project): Gate =
        Gate.of(project.shots.any { it.acceptedVideo != null } to Blocker.NO_ACCEPTED_VIDEOS)

    /**
     * P13-3a (next-level §6.9): the ledger can be approved when it is the current movie's, has beats, and every beat is
     * valid (1–20 s inside the film, importance 1–5, something seen) with continuous ids.
     */
    fun canApproveLedger(recap: RecapV2, ledger: BeatLedger?): Gate {
        val movie = recap.movie
        val watch = recap.watch
        return when {
            ledger == null || watch?.ledger == null -> Gate(listOf(Blocker.NO_LEDGER))
            movie == null || ledger.movieKey != BeatLedgers.movieKey(movie) || watch.movieKey != ledger.movieKey -> Gate(listOf(Blocker.LEDGER_OUTDATED))
            ledger.beats.isEmpty() -> Gate(listOf(Blocker.LEDGER_EMPTY))
            !BeatLedgers.numbered(ledger) || BeatLedgers.problems(ledger, movie.durationMs).isNotEmpty() -> Gate(listOf(Blocker.LEDGER_INVALID))
            else -> Gate.ALLOWED
        }
    }

    /**
     * P13-3a: the Watch Mode approval gate. A recap without Watch Mode (`watch` null) is allowed as before; with it, no
     * script, voice or render runs until its ledger exists, belongs to the current movie and is approved.
     */
    fun canUseLedger(recap: RecapV2): Gate {
        val watch = recap.watch ?: return Gate.ALLOWED
        val movie = recap.movie
        return when {
            watch.ledger == null -> Gate(listOf(Blocker.NO_LEDGER))
            movie == null || watch.movieKey != BeatLedgers.movieKey(movie) -> Gate(listOf(Blocker.LEDGER_OUTDATED))
            !watch.approved -> Gate(listOf(Blocker.LEDGER_NOT_APPROVED))
            else -> Gate.ALLOWED
        }
    }

    fun placeholderShots(project: Project): List<Int> =
        project.shots.filter { it.acceptedVideo == null }.map { it.number }

    /**
     * "Approve all": sets [step]'s flag on every shot whose required artifact exists and is not stale. Other shots
     * and other flags are left as they are; approvals are never cleared here.
     */
    fun approveAll(project: Project, step: ApprovalStep, lookup: ArtifactLookup): Project = project.copy(
        shots = project.shots.map { shot ->
            val eligible = when (step) {
                ApprovalStep.STORYBOARD -> shot.spec != null && !Stale.spec(project, shot, lookup)
                ApprovalStep.PROMPT -> shot.promptIr != null && !Stale.prompt(project, shot, lookup)
                ApprovalStep.REF -> shot.chosenRef != null && !Stale.ref(shot, lookup)
                ApprovalStep.VIDEO -> shot.acceptedVideo != null && !Stale.video(shot, lookup)
            }
            if (!eligible) shot else shot.copy(
                approvals = when (step) {
                    ApprovalStep.STORYBOARD -> shot.approvals.copy(storyboard = true)
                    ApprovalStep.PROMPT -> shot.approvals.copy(prompt = true)
                    ApprovalStep.REF -> shot.approvals.copy(ref = true)
                    ApprovalStep.VIDEO -> shot.approvals.copy(video = true)
                },
            )
        },
    )
}
