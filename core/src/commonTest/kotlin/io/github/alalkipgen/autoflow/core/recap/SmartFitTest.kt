package io.github.alalkipgen.autoflow.core.recap

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SmartFitTest {

    @Test
    fun fitChoice_defaultIsExtend() {
        val recap = Recap()
        assertNull(recap.fit[0]) // absent = default EXTEND
    }

    @Test
    fun fitChoice_setAndRetrieve() {
        val recap = Recap(fit = mapOf(0 to FitChoice.SPEED, 2 to FitChoice.FREEZE))
        assertEquals(FitChoice.SPEED, recap.fit[0])
        assertEquals(FitChoice.FREEZE, recap.fit[2])
        assertNull(recap.fit[1])
    }

    @Test
    fun fitChoice_copy_updatesMap() {
        val recap = Recap(fit = mapOf(1 to FitChoice.EXTEND))
        val updated = recap.copy(fit = recap.fit + (1 to FitChoice.NEXT_RANGE))
        assertEquals(FitChoice.NEXT_RANGE, updated.fit[1])
    }

    @Test
    fun freezeHoldsTheRestAndSlowSaysWhatStillRunsOn() {
        val b = RecapBlock("b", listOf(RecapClip(0, 3_000)), "a")
        val story = RecapStory(source = RecapStory.SOURCE_MANUAL, blocks = listOf(b))
        val take = BlockTake(b.id, io.github.alalkipgen.autoflow.core.model.ArtifactId("va_aaaaaaaaaaaa"), TakeSource.TTS, durationMs = 4_100,
            spokenHash = SpokenText.hash(b))
        val r = RecapV2(takes = listOf(take))
        fun row(choice: FitChoice) = RecapFit.rows(r.copy(fit = mapOf(b.id to choice.name)), story).single()
        // 4.1 s + 0.4 s on a 3 s scene: Freeze plays the 3 s and holds 1.5 s.
        assertEquals(1_500, row(FitChoice.FREEZE).freezeMs)
        assertEquals(4_500, row(FitChoice.FREEZE).clipMs)
        assertEquals(0, row(FitChoice.EXTEND).freezeMs)
        // Slow needs 3 / 4.5 = 0.67×; held at 0.8× the slowed scene is 3.75 s, so 0.75 s still runs on.
        assertEquals(0.8f, row(FitChoice.SLOW_VIDEO).videoSlow)
        assertEquals(750, row(FitChoice.SLOW_VIDEO).slowRunsOnMs)
        assertEquals(0, row(FitChoice.FREEZE).slowRunsOnMs)
        // A saved "next range" (no longer offered) reads as Extend.
        assertEquals(FitChoice.EXTEND, r.copy(fit = mapOf(b.id to "NEXT_RANGE")).fitChoice(b.id))
    }

    @Test
    fun smartFitConfig_defaults() {
        val cfg = SmartFitConfig()
        // The Voice Bench limits: no voice speed-up, the picture down to 0.8×.
        assertEquals(1.0f, cfg.maxVoiceSpeed)
        assertEquals(0.8f, cfg.maxVideoSlow)
        assertEquals(350, cfg.silenceGapMs)
        assertFalse(cfg.canSpeedUp)
        assertTrue(SmartFitConfig(maxVoiceSpeed = 1.05f).canSpeedUp)
    }

    @Test
    fun fitChoiceEnum_allValues() {
        val choices = FitChoice.entries
        assert(FitChoice.EXTEND in choices)
        assert(FitChoice.NEXT_RANGE in choices)
        assert(FitChoice.SPEED in choices)
        assert(FitChoice.SLOW_VIDEO in choices)
        assert(FitChoice.FREEZE in choices)
    }
}
