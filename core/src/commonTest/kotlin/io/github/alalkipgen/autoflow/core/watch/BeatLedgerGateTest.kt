package io.github.alalkipgen.autoflow.core.watch

import io.github.alalkipgen.autoflow.core.model.ArtifactId
import io.github.alalkipgen.autoflow.core.model.ArtifactKind
import io.github.alalkipgen.autoflow.core.model.CoreJson
import io.github.alalkipgen.autoflow.core.recap.BlockTake
import io.github.alalkipgen.autoflow.core.recap.RecapBlock
import io.github.alalkipgen.autoflow.core.recap.RecapClip
import io.github.alalkipgen.autoflow.core.recap.RecapMovie
import io.github.alalkipgen.autoflow.core.recap.RecapRulesV2
import io.github.alalkipgen.autoflow.core.recap.RecapScene
import io.github.alalkipgen.autoflow.core.recap.RecapStory
import io.github.alalkipgen.autoflow.core.recap.RecapV2
import io.github.alalkipgen.autoflow.core.recap.SpokenText
import io.github.alalkipgen.autoflow.core.recap.TakeSource
import io.github.alalkipgen.autoflow.core.workflow.Blocker
import io.github.alalkipgen.autoflow.core.workflow.WorkflowRules
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** P13-3a (next-level §6.9): the beat ledger's approval gate — no script, voice or render on an unapproved ledger. */
class BeatLedgerGateTest {
    private val movie = RecapMovie("source/movie.mp4", 9_000, durationMs = 120_000)
    private val key = BeatLedgers.movieKey(movie)
    private val block = RecapBlock("b_a", listOf(RecapClip(0, 4_000)), "ပထမ")
    private val story = RecapStory(source = RecapStory.SOURCE_MANUAL, blocks = listOf(block))
    private val take = BlockTake(block.id, ArtifactId("au_aaaaaaaaaaaa"), TakeSource.TTS, durationMs = 3_000, spokenHash = SpokenText.hash(block))
    private val recap = RecapV2(rightsConfirmed = true, movie = movie, scenes = listOf(RecapScene(0, 4_000, picked = true)),
        story = ArtifactId("rs_aaaaaaaaaaaa"), storyApproved = true, takes = listOf(take))
    private val ledgerId = ArtifactId("bl_aaaaaaaaaaaa")

    private fun beat(n: Int, start: Long, end: Long, importance: Int = 3, visual: String = "မြင်ကွင်း") =
        Beat(BeatRules.id(n), start, end, BeatType.VISUAL, visual, importance = importance)

    private val ledger = BeatLedger(movieKey = key, fps = 1.0, windows = 3, beats = listOf(beat(1, 1_000, 9_000), beat(2, 12_000, 20_000)))

    @Test fun withoutWatchModeEveryGateIsAsBefore() {
        assertTrue(WorkflowRules.canUseLedger(recap).allowed)
        assertTrue(RecapRulesV2.canGenerateScript(recap, "summary", "").allowed)
        assertTrue(RecapRulesV2.canVoice(recap, story).allowed)
        assertTrue(RecapRulesV2.canRender(recap, story).allowed)
        assertEquals(listOf(Blocker.NO_PICKED_SCENES, Blocker.NO_SCRIPT_SOURCE), RecapRulesV2.canGenerateScript(recap.copy(scenes = emptyList()), "", "").blockers)
    }

    @Test fun noScriptVoiceOrRenderOnAMissingOrUnapprovedLedger() {
        val none = recap.copy(watch = RecapWatch())
        assertEquals(listOf(Blocker.NO_LEDGER), RecapRulesV2.canGenerateScript(none, "summary", "").blockers)
        assertEquals(listOf(Blocker.NO_LEDGER), RecapRulesV2.canVoice(none, story).blockers)
        assertEquals(listOf(Blocker.NO_LEDGER), RecapRulesV2.canRender(none, story).blockers)

        val unapproved = recap.copy(watch = RecapWatch(ledgerId, key, approved = false))
        assertEquals(listOf(Blocker.LEDGER_NOT_APPROVED), WorkflowRules.canUseLedger(unapproved).blockers)
        assertEquals(listOf(Blocker.LEDGER_NOT_APPROVED), RecapRulesV2.canGenerateScript(unapproved, "summary", "").blockers)
        assertEquals(listOf(Blocker.LEDGER_NOT_APPROVED), RecapRulesV2.canGenerateScript(unapproved.copy(scenes = emptyList()), "", "").blockers,
            "P13-4: in Watch Mode the ledger is the script's source, so picks, summary and subtitles are not asked for")
        assertEquals(listOf(Blocker.LEDGER_NOT_APPROVED), RecapRulesV2.canVoice(unapproved, story).blockers)
        assertEquals(listOf(Blocker.LEDGER_NOT_APPROVED), RecapRulesV2.canRender(unapproved, story).blockers)
        assertEquals(listOf(Blocker.LEDGER_NOT_APPROVED), RecapRulesV2.canVoice(unapproved, null).blockers, "before the story check")

        val approved = unapproved.copy(watch = unapproved.watch!!.copy(approved = true))
        assertTrue(RecapRulesV2.canGenerateScript(approved, "summary", "").allowed)
        assertTrue(RecapRulesV2.canGenerateScript(approved.copy(scenes = emptyList()), "", "").allowed)
        assertTrue(RecapRulesV2.canVoice(approved, story).allowed)
        assertTrue(RecapRulesV2.canRender(approved, story).allowed)
    }

    @Test fun aNewMovieMakesTheLedgerOutdatedEvenWhenApproved() {
        val approved = recap.copy(watch = RecapWatch(ledgerId, key, approved = true))
        val other = approved.copy(movie = movie.copy(sizeBytes = 8_000))
        assertEquals(listOf(Blocker.LEDGER_OUTDATED), WorkflowRules.canUseLedger(other).blockers)
        assertEquals(listOf(Blocker.LEDGER_OUTDATED), RecapRulesV2.canVoice(other, story).blockers)
        assertEquals(listOf(Blocker.LEDGER_OUTDATED), WorkflowRules.canUseLedger(approved.copy(movie = null)).blockers)
    }

    @Test fun aLedgerCanBeApprovedOnlyWhenCurrentNotEmptyAndValid() {
        val set = recap.copy(watch = RecapWatch(ledgerId, key))
        assertTrue(WorkflowRules.canApproveLedger(set, ledger).allowed)
        assertEquals(listOf(Blocker.NO_LEDGER), WorkflowRules.canApproveLedger(set, null).blockers)
        assertEquals(listOf(Blocker.NO_LEDGER), WorkflowRules.canApproveLedger(recap, ledger).blockers)
        assertEquals(listOf(Blocker.LEDGER_OUTDATED), WorkflowRules.canApproveLedger(set, ledger.copy(movieKey = "1-2")).blockers)
        assertEquals(listOf(Blocker.LEDGER_OUTDATED), WorkflowRules.canApproveLedger(set.copy(movie = movie.copy(durationMs = 90_000)), ledger).blockers)
        assertEquals(listOf(Blocker.LEDGER_EMPTY), WorkflowRules.canApproveLedger(set, ledger.copy(beats = emptyList())).blockers)
        val tooLong = ledger.copy(beats = listOf(beat(1, 1_000, 9_000), beat(2, 12_000, 40_000)))
        assertEquals(listOf(Blocker.LEDGER_INVALID), WorkflowRules.canApproveLedger(set, tooLong).blockers)
        assertEquals(mapOf("B002" to "it is longer than 20 seconds"), BeatLedgers.problems(tooLong, movie.durationMs))
        val gap = ledger.copy(beats = listOf(beat(1, 1_000, 9_000), beat(3, 12_000, 20_000)))
        assertFalse(BeatLedgers.numbered(gap))
        assertEquals(listOf(Blocker.LEDGER_INVALID), WorkflowRules.canApproveLedger(set, gap).blockers, "ids must continue")
        assertEquals(listOf(Blocker.LEDGER_INVALID), WorkflowRules.canApproveLedger(set, ledger.copy(beats = listOf(beat(1, 1_000, 9_000, importance = 7)))).blockers)
        assertEquals(listOf(Blocker.LEDGER_INVALID), WorkflowRules.canApproveLedger(set, ledger.copy(beats = listOf(beat(1, 115_000, 125_000)))).blockers,
            "past the film's end")
        assertEquals("what is seen is empty", BeatLedgers.problem(beat(1, 1_000, 3_000, visual = " "), movie.durationMs))
    }

    @Test fun watchIsNeverWrittenWhileUnsetAndTheLedgerIsAnArtifactKind() {
        val json = CoreJson.encodeToString(RecapV2.serializer(), recap)
        assertFalse("watch" in json, json)
        assertNull(CoreJson.decodeFromString(RecapV2.serializer(), json).watch)
        val with = recap.copy(watch = RecapWatch(ledgerId, key, approved = true))
        assertEquals(with, CoreJson.decodeFromString(RecapV2.serializer(), CoreJson.encodeToString(RecapV2.serializer(), with)))
        assertEquals(ArtifactKind.BEAT_LEDGER, ledgerId.kind)
        assertEquals("9000-120000", key)
        assertEquals(ledger, CoreJson.decodeFromString(BeatLedger.serializer(), CoreJson.encodeToString(BeatLedger.serializer(), ledger)))
    }
}
