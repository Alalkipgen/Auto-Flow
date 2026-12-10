package io.github.alalkipgen.autoflow.core.recap

import io.github.alalkipgen.autoflow.core.model.ArtifactId
import io.github.alalkipgen.autoflow.core.model.CoreJson
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

/** Take onset: a take's lead and spoken length, measured once; the fit counts the voice, not the file's silence. */
class TakeOnsetTest {
    private val block = RecapBlock("b_a", listOf(RecapClip(0, 2_000)), "ကောင်လေး")
    private val story = RecapStory(source = RecapStory.SOURCE_MANUAL, blocks = listOf(block))
    private val take = BlockTake(block.id, ArtifactId("au_000000000001"), TakeSource.TTS, durationMs = 2_000, spokenHash = SpokenText.hash(block))

    @Test fun anUnmeasuredTakeSpeaksForItsWholeFile() {
        assertNull(take.speechMs)
        assertEquals(2_000, take.spokenMs)
        assertEquals(0, take.leadMs)
    }

    @Test fun aMeasuredTakeKeepsItsLeadAndSpokenLength() {
        val measured = take.withOnset(250L to 1_500L)
        assertEquals(250, measured.leadMs); assertEquals(1_500L, measured.speechMs); assertEquals(1_500, measured.spokenMs)
        val silent = take.withOnset(null)
        assertEquals(0, silent.leadMs); assertEquals(2_000L, silent.speechMs, "not a WAV or silent: the whole file, measured")
    }

    @Test fun theFitCountsTheSpokenLength() {
        // 2.0 s file, 1.5 s of voice: 1.5 s + the 0.4 s tail fits the 2 s block; the whole file would run on.
        val recap = RecapV2(story = ArtifactId("rs_aaaaaaaaaaaa"), takes = listOf(take.withOnset(250L to 1_500L)))
        assertEquals(FitStatus.FITS, RecapFit.rows(recap, story).single().status)
        assertEquals(FitStatus.RUNS_ON, RecapFit.rows(recap.copy(takes = listOf(take)), story).single().status)
    }

    @Test fun oldTakesReadWithoutAnOnsetAndNewFieldsAreOnlyWrittenWhenSet() {
        val json = CoreJson.encodeToString(BlockTake.serializer(), take)
        assertFalse("leadMs" in json || "speechMs" in json, json)
        assertEquals(take, CoreJson.decodeFromString(BlockTake.serializer(), json))
        val measured = take.withOnset(120L to 1_800L)
        assertEquals(measured, CoreJson.decodeFromString(BlockTake.serializer(), CoreJson.encodeToString(BlockTake.serializer(), measured)))
    }
}
