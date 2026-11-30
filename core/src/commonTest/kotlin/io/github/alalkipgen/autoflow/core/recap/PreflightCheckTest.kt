package io.github.alalkipgen.autoflow.core.recap

import io.github.alalkipgen.autoflow.core.model.ArtifactId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PreflightCheckTest {
    private val scenes = listOf(
        RecapScene(0, 10_000, picked = true),
        RecapScene(10_000, 20_000, picked = true),
        RecapScene(20_000, 30_000, picked = true),
    )
    private val baseRecap = Recap(
        rightsConfirmed = true,
        movie = RecapMovie("source/movie.mp4", 9, 60_000),
        scenes = scenes,
        scriptApproved = true,
    )
    private val script = RecapScript(
        source = RecapScript.SOURCE_MANUAL,
        style = RecapStyle.PLAIN,
        segments = scenes.map { RecapSegment(it.startMs, it.endMs, "text ${it.startMs}") },
    )
    private fun take(i: Int, durationMs: Long = 5_000): VoiceTake = VoiceTake(
        i, ArtifactId("au_${i.toString().padStart(12, '0')}"), VoiceSource.TTS, durationMs,
        RecapRules.textHash(script.segments[i].textMy),
    )

    @Test
    fun noScriptReturnsEmpty() {
        assertTrue(PreflightCheck.check(baseRecap, null).isEmpty())
    }

    @Test
    fun unvoicedScenesGenerateWarning() {
        val items = PreflightCheck.check(baseRecap, script)
        assertTrue(items.any { "without a voice take" in it.message && it.kind == PreflightCheck.Kind.WARNING })
    }

    @Test
    fun staleTakeGeneratesWarning() {
        val stale = VoiceTake(0, ArtifactId("au_000000000000"), VoiceSource.TTS, 5_000, "oldHash123456")
        val recap = baseRecap.copy(takes = listOf(stale))
        val items = PreflightCheck.check(recap, script)
        assertTrue(items.any { "stale" in it.message && it.kind == PreflightCheck.Kind.WARNING })
    }

    @Test
    fun rightsIsInfo() {
        val recap = baseRecap.copy(takes = script.segments.indices.map { take(it) })
        val items = PreflightCheck.check(recap, script)
        assertEquals(1, items.size)
        assertEquals(PreflightCheck.Kind.INFO, items.single().kind)
    }

    @Test
    fun runsOnGeneratesWarning() {
        // A take 3 seconds longer than the scene triggers a runs-on warning
        val longTake = take(0, durationMs = 13_000) // scene = 10s, take = 13s → runs on 3s > 2s
        val recap = baseRecap.copy(takes = listOf(longTake))
        val items = PreflightCheck.check(recap, script)
        assertTrue(items.any { "longer than the clip" in it.message && it.kind == PreflightCheck.Kind.WARNING })
    }

    // P11-12: the quality items — one per check, its lines in story order, warn only.
    private val story3 = RecapStory(source = "manual", blocks = listOf("a", "b", "c").map { RecapBlock(it, listOf(RecapClip(0, 1_000)), "t") })

    @Test
    fun qualityItemsCarryTheirLinesInStoryOrder() {
        val items = PreflightCheck.quality(story3, PreflightCheck.Quality(
            lint = mapOf("c" to 2, "a" to 1, "b" to 0), numbers = mapOf("b" to 3), audio = mapOf("a" to 1, "gone" to 4),
            readBack = mapOf("a" to true, "b" to false, "c" to null), mix = 2))
        assertEquals(listOf(PreflightCheck.Reason.LINT, PreflightCheck.Reason.NUMBERS, PreflightCheck.Reason.AUDIO, PreflightCheck.Reason.READ_BACK,
            PreflightCheck.Reason.NOT_READ_BACK, PreflightCheck.Reason.MIX), items.map { it.reason })
        val (lint, numbers, audio, readBack, unread, mix) = items
        assertEquals(listOf(PreflightCheck.Line(1, "a"), PreflightCheck.Line(3, "c")), lint.lines)
        assertEquals(2, lint.count)
        assertEquals("2 lines with writing warnings (lint).", lint.message)
        assertEquals(3 to listOf(2), numbers.count to numbers.lines.map { it.n })
        assertEquals(1 to listOf(1), audio.count to audio.lines.map { it.n }, "a block no longer in the story is not reported")
        assertEquals(listOf("a"), readBack.lines.map { it.block })
        assertEquals(PreflightCheck.Kind.INFO, unread.kind)
        assertEquals(1, unread.count)
        assertTrue(unread.lines.isEmpty())
        assertEquals(2, mix.count)
        assertEquals(null, mix.fix)
        assertEquals(listOf("Script", "Script", "Voice", "Voice", "Voice", null), items.map { it.fix })
        assertTrue(items.none { it.kind == PreflightCheck.Kind.BLOCKER }, "warn only")
    }

    @Test
    fun qualityWithNothingFoundAddsNothing() {
        assertTrue(PreflightCheck.quality(story3, PreflightCheck.Quality()).isEmpty())
        assertTrue(PreflightCheck.quality(story3, PreflightCheck.Quality(lint = mapOf("a" to 0), numbers = emptyMap(), audio = mapOf("b" to 0),
            readBack = mapOf("a" to false), mix = 0)).isEmpty())
    }

    private operator fun <T> List<T>.component6(): T = this[5]
}
