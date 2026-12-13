package io.github.alalkipgen.autoflow.core.recap

import io.github.alalkipgen.autoflow.core.model.ArtifactId
import io.github.alalkipgen.autoflow.core.model.CoreJson
import io.github.alalkipgen.autoflow.core.watch.ClipMatcher
import io.github.alalkipgen.autoflow.core.watch.MatchInput
import io.github.alalkipgen.autoflow.core.watch.Beat
import io.github.alalkipgen.autoflow.core.watch.BeatRules
import io.github.alalkipgen.autoflow.core.watch.BeatType
import io.github.alalkipgen.autoflow.core.workflow.Blocker
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Film moments (`RecapBlock.film`): the owner marks a block; it is never spoken or captioned, keeps its text and takes,
 * may be blank, has no "no voice" warning, and its film is not shown again by the other blocks' clips.
 */
class FilmMomentTest {
    private val movie = RecapMovie("source/movie.mp4", 1, durationMs = 10_000, width = 1920, height = 1080)
    private val a = RecapBlock("b_a", listOf(RecapClip(0, 2_000)), "ပထမ")
    private val b = RecapBlock("b_b", listOf(RecapClip(3_000, 5_000)), "ဒုတိယ")
    private val story = RecapStory(source = RecapStory.SOURCE_MANUAL, blocks = listOf(a, b))
    private val recap = RecapV2(rightsConfirmed = true, movie = movie, story = ArtifactId("rs_aaaaaaaaaaaa"), storyApproved = true,
        scenes = listOf(RecapScene(0, 4_200, picked = true)))

    private fun take(block: RecapBlock, audio: String, ms: Long) =
        BlockTake(block.id, ArtifactId(audio), TakeSource.TTS, durationMs = ms, spokenHash = SpokenText.hash(block))

    @Test fun theFlagIsNeverWrittenWhileFalseSoOldProjectsDoNotChange() {
        val plain = CoreJson.encodeToString(RecapStory.serializer(), story)
        assertFalse("\"film\"" in plain, plain)
        val marked = CoreJson.encodeToString(RecapStory.serializer(), story.copy(blocks = listOf(a, b.copy(film = true))))
        assertTrue("\"film\":true" in marked.replace(" ", ""), marked)
        assertEquals(story, CoreJson.decodeFromString(RecapStory.serializer(), plain))
        assertTrue(CoreJson.decodeFromString(RecapStory.serializer(), marked).blocks[1].film)
    }

    @Test fun aBlankFilmMomentMayBeApprovedButABlankNarratedBlockMayNot() {
        val blank = b.copy(textMy = "")
        assertEquals(listOf(Blocker.BLANK_SEGMENT), RecapRulesV2.canApproveScript(recap, story.copy(blocks = listOf(a, blank))).blockers)
        assertTrue(RecapRulesV2.canApproveScript(recap, story.copy(blocks = listOf(a, blank.copy(film = true)))).allowed)
    }

    @Test fun aFilmMomentPlaysNoTakeAndIsNeverStaleButKeepsItsTakes() {
        val t = take(b, "va_b00000000000", 1_500)
        val r = recap.copy(takes = listOf(t))
        val film = b.copy(film = true)
        assertNull(RecapRulesV2.currentTake(r, film))
        assertFalse(RecapRulesV2.isStale(r, film.copy(textMy = "အသစ်")))
        // Unmarked again: the same take plays (it was kept).
        assertEquals(t, RecapRulesV2.currentTake(r, film.copy(film = false)))
        assertEquals(listOf(t), r.takes)
    }

    @Test fun smartFitTakesAFilmMomentsClipAsItIs() {
        val r = recap.copy(takes = listOf(take(b, "va_b00000000000", 4_000)), fit = mapOf(b.id to FitChoice.SLOW_VIDEO.name))
        val rows = RecapFit.rows(r, story.copy(blocks = listOf(a, b.copy(film = true))))
        val row = rows[1]
        assertNull(row.takeMs)
        assertEquals(2_000, row.clipMs)
        assertEquals(1f, row.videoSlow)
        assertEquals(1f, row.voiceSpeed)
    }

    @Test fun preflightHasNoVoiceWarningForAFilmMoment() {
        val voicedA = recap.copy(takes = listOf(take(a, "va_a00000000000", 1_000)))
        val narrated = PreflightCheck.check(voicedA, story)
        assertTrue(narrated.any { "1 scene without a voice take" in it.message }, narrated.toString())
        val film = PreflightCheck.check(voicedA, story.copy(blocks = listOf(a, b.copy(film = true))))
        assertFalse(film.any { "without a voice take" in it.message }, film.toString())
    }

    @Test fun canRenderIsUnchangedByAFilmMoment() {
        val voicedA = recap.copy(takes = listOf(take(a, "va_a00000000000", 1_000)))
        val withFilm = story.copy(blocks = listOf(a, b.copy(film = true)))
        assertEquals(RecapRulesV2.canRender(voicedA, story).blockers, RecapRulesV2.canRender(voicedA, withFilm).blockers)
        assertEquals(RecapRulesV2.canRender(recap, story).blockers, RecapRulesV2.canRender(recap, withFilm).blockers)
    }

    @Test fun reservedFilmIsNotShownByAnotherBlock() {
        val beats = listOf(Beat(BeatRules.id(1), 0, 20_000, BeatType.VISUAL, "မြင်ကွင်း 1"))
        val free = ClipMatcher.match(listOf(MatchInput("a", listOf(BeatRules.id(1)), 32)), beats, emptyList(), 60_000, 4.0).single()
        assertEquals(0L to 8_000L, free.inMs to free.outMs)
        // A film moment keeps 0–5 s: the block goes after it.
        val moved = ClipMatcher.match(listOf(MatchInput("a", listOf(BeatRules.id(1)), 32)), beats, emptyList(), 60_000, 4.0,
            reserved = listOf(0L until 5_000L)).single()
        assertEquals(5_000L to 13_000L, moved.inMs to moved.outMs)
        // A repeat may still show it.
        val repeat = ClipMatcher.match(listOf(MatchInput("a", listOf(BeatRules.id(1)), 32, repeat = true)), beats, emptyList(), 60_000, 4.0,
            reserved = listOf(0L until 5_000L)).single()
        assertEquals(0L to 8_000L, repeat.inMs to repeat.outMs)
    }
}
