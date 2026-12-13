package io.github.alalkipgen.autoflow.core.recap

import io.github.alalkipgen.autoflow.core.workflow.Blocker
import io.github.alalkipgen.autoflow.core.workflow.Gate
import io.github.alalkipgen.autoflow.core.workflow.WorkflowRules

/**
 * Movie Recap gates for v2 data (RecapV2 + RecapStory). Mirrors [RecapRules] for v1.
 * Pure functions; the UI only reflects their result.
 */
object RecapRulesV2 {
    fun canImportMovie(recap: RecapV2): Gate = Gate.of(recap.rightsConfirmed to Blocker.NO_RIGHTS)

    fun canFindScenes(recap: RecapV2): Gate = Gate.of(
        recap.rightsConfirmed to Blocker.NO_RIGHTS,
        (recap.movie != null) to Blocker.NO_MOVIE,
    )

    /** v2: picked scenes = scenes with picked=true */
    fun pickedScenes(recap: RecapV2): List<RecapScene> = recap.scenes.filter { it.picked }

    /** With Watch Mode the ledger must be approved first ([WorkflowRules.canUseLedger]); without it, as before. */
    /**
     * In Watch Mode the approved ledger is the script's source — picked scenes, a summary or subtitles are
     * not needed then; only the ledger gate applies.
     */
    fun canGenerateScript(recap: RecapV2, summary: String, subtitles: String): Gate {
        if (recap.watch != null) return WorkflowRules.canUseLedger(recap)
        val gate = Gate.of(
            pickedScenes(recap).isNotEmpty() to Blocker.NO_PICKED_SCENES,
            (summary.isNotBlank() || subtitles.isNotBlank()) to Blocker.NO_SCRIPT_SOURCE,
        )
        return gate
    }

    fun canWriteManually(recap: RecapV2): Gate = Gate.of(pickedScenes(recap).isNotEmpty() to Blocker.NO_PICKED_SCENES)

    /**
     * v2 "outdated": only a clip outside the current movie (a new import) makes a story
     * outdated. Blocks may have several clips and need not follow the picks: picks only build the first story, so the
     * v1 rule "segments = picked scenes" (first clip only) does not apply.
     */
    fun isCurrent(recap: RecapV2, story: RecapStory): Boolean {
        val movie = recap.movie ?: return false
        return story.blocks.isNotEmpty() && story.blocks.all { b ->
            b.clips.isNotEmpty() && b.clips.all { it.inMs >= 0 && it.outMs > it.inMs && it.outMs <= movie.durationMs }
        }
    }

    fun canApproveScript(recap: RecapV2, story: RecapStory?): Gate = when {
        story == null -> Gate(listOf(Blocker.NO_SCRIPT))
        !isCurrent(recap, story) -> Gate(listOf(Blocker.SCRIPT_OUTDATED))
        // A film moment needs no text: it is never spoken.
        story.blocks.any { it.textMy.isBlank() && !it.film } -> Gate(listOf(Blocker.BLANK_SEGMENT))
        else -> Gate.ALLOWED
    }

    /** Watch Mode: an unapproved ledger blocks voice and render before anything else. */
    fun canVoice(recap: RecapV2, story: RecapStory?): Gate = when {
        !WorkflowRules.canUseLedger(recap).allowed -> WorkflowRules.canUseLedger(recap)
        story == null -> Gate(listOf(Blocker.NO_SCRIPT))
        !isCurrent(recap, story) -> Gate(listOf(Blocker.SCRIPT_OUTDATED))
        !recap.storyApproved -> Gate(listOf(Blocker.SCRIPT_NOT_APPROVED))
        else -> Gate.ALLOWED
    }

    /** Render needs an approved story with at least one block whose current take speaks its current text. */
    fun canRender(recap: RecapV2, story: RecapStory?, lexicon: Lexicon = Lexicon.EMPTY): Gate {
        val voice = canVoice(recap, story)
        if (!voice.allowed) return voice
        return Gate.of(story!!.blocks.any { currentTake(recap, it, lexicon) != null } to Blocker.NO_VOICE)
    }

    /** The chosen take for block [blockId], else its newest, stale or not; null without takes. */
    fun currentTakeFor(recap: RecapV2, blockId: String): BlockTake? = recap.takeFor(blockId)

    /**
     * The take that plays for [block]: the chosen one, else the newest — when it speaks the block's current text
     * ([SpokenText]); a stale take plays as "no voice" until it is spoken again (as in v1). A film moment plays no
     * take (its takes are kept and come back when it is unmarked).
     */
    fun currentTake(recap: RecapV2, block: RecapBlock, lexicon: Lexicon = Lexicon.EMPTY): BlockTake? =
        if (block.film) null else recap.takeFor(block.id)?.takeUnless { SpokenText.isStale(it, block, lexicon) }

    /** The block has a take, but it was made for another text (⚠ Stale); never a film moment, which is not spoken. */
    fun isStale(recap: RecapV2, block: RecapBlock, lexicon: Lexicon = Lexicon.EMPTY): Boolean =
        !block.film && recap.takeFor(block.id)?.let { SpokenText.isStale(it, block, lexicon) } == true
}
