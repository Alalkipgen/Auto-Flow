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
        // An unmeasured or recorded voice gets maxVoiceSpeed; the measured voices their own limit.
        assertFalse(cfg.canSpeedUp(null)); assertFalse(cfg.canSpeedUp("Zephyr")); assertFalse(cfg.canSpeedUp("Charon"))
        assertTrue(SmartFitConfig(maxVoiceSpeed = 1.05f).canSpeedUp("Zephyr"))
        assertEquals(1.0f, cfg.copy(voiceSpeedLimits = emptyMap()).limitFor("Kore"), "a voice not in the map gets maxVoiceSpeed")
        val shipped = SmartFitConfig(voiceSpeedLimits = io.github.alalkipgen.autoflow.core.config.VoiceSpeedLimits.SHIPPED)
        assertEquals(listOf(1.05f, 1.05f, 1.05f, 1.15f, 1.0f), listOf("Kore", "Puck", "my-MM-ThihaNeural", "my-MM-NilarNeural", "Charon").map(shipped::limitFor))
    }

    @Test
    fun oneBudgetLeavesTheLeadAndTheTail() {
        assertEquals(4_600, RecapFit.budgetMs(5_000))
        assertEquals(4_100, RecapFit.budgetMs(5_000, leadMs = 700))
        assertEquals(5_000, RecapFit.needMs(4_600))
        assertEquals(RecapFit.budgetMs(5_000) + RecapFit.TAIL_MS, 5_000L, "the default lead: scene − 0.4 s, as the fit always was")
    }

    @Test
    fun aBlockLeadMovesTheVoiceAndTheBudget() {
        val b = RecapBlock("b", listOf(RecapClip(0, 5_000)), "a")
        val story = RecapStory(source = RecapStory.SOURCE_MANUAL, blocks = listOf(b))
        val take = BlockTake(b.id, io.github.alalkipgen.autoflow.core.model.ArtifactId("va_aaaaaaaaaaaa"), TakeSource.TTS, durationMs = 4_700,
            spokenHash = SpokenText.hash(b))
        val r = RecapV2(takes = listOf(take))
        assertEquals(RecapFit.LEAD_MS, r.blockLead(b.id))
        // 4.7 s runs on 0.1 s with the 0.2 s lead; with the voice right at the start it fits.
        assertEquals(FitStatus.RUNS_ON, RecapFit.rows(r, story).single().status)
        val early = r.withBlockLead(b.id, 0)
        assertEquals(mapOf(b.id to 0L), early.blockLeads)
        val row = RecapFit.rows(early, story).single()
        assertEquals(FitStatus.FITS, row.status)
        assertEquals(0L, row.leadMs)
        assertEquals(1_000L, r.withBlockLead(b.id, 5_000).blockLead(b.id), "held to 1 s")
        assertEquals(1_000L, r.copy(blockLeads = mapOf(b.id to 9_000)).blockLead(b.id), "a hand-edited file too")
        assertEquals(emptyMap<String, Long>(), early.withBlockLead(b.id, RecapFit.LEAD_MS).blockLeads, "the default removes it")
        assertEquals(5_900L, RecapFit.rows(r.withBlockLead(b.id, 1_000), story).single().clipMs, "4.7 + 1 + 0.2 s")
        val json = io.github.alalkipgen.autoflow.core.model.CoreJson.encodeToString(RecapV2.serializer(), RecapV2())
        assertFalse("blockLeads" in json, "not written until set")
    }

    @Test
    fun theRecommendationGoesSpeedSlowFreezeThenExtend() {
        val fit = SmartFitConfig()
        // A 5 s scene holds 4.6 s of voice.
        assertNull(RecapFit.recommend(5_000, 4_600, 1.05f, fit), "it fits")
        assertEquals(FitChoice.SPEED, RecapFit.recommend(5_000, 4_830, 1.05f, fit), "4.83 / 4.6 = 1.05×")
        assertEquals(FitChoice.SLOW_VIDEO, RecapFit.recommend(5_000, 4_830, 1.0f, fit), "the voice may not speed up; 5 / 5.23 = 0.96×")
        assertEquals(FitChoice.SLOW_VIDEO, RecapFit.recommend(5_000, 5_850, 1.05f, fit), "5 / 6.25 = 0.8× exactly")
        assertEquals(FitChoice.FREEZE, RecapFit.recommend(5_000, 5_900, 1.05f, fit), "past 0.8×, 1.3 s over")
        assertEquals(FitChoice.FREEZE, RecapFit.recommend(5_000, 6_100, 1.05f, fit), "1.5 s over")
        assertEquals(FitChoice.EXTEND, RecapFit.recommend(5_000, 6_101, 1.05f, fit), "longer: run on and shorten the text")
        assertEquals(FitChoice.FREEZE, RecapFit.recommend(5_000, 6_101, 1.0f, fit.copy(recommend = SmartFitConfig.Recommend(maxFreezeMs = 2_000))))
    }

    @Test
    fun newProjectsUseTheRecommendationAndOlderOnesKeepExtend() {
        val b = RecapBlock("b", listOf(RecapClip(0, 5_000)), "a")
        val story = RecapStory(source = RecapStory.SOURCE_MANUAL, blocks = listOf(b))
        fun take(voice: String?, ms: Long) = BlockTake(b.id, io.github.alalkipgen.autoflow.core.model.ArtifactId("va_aaaaaaaaaaaa"), TakeSource.TTS,
            voice = voice, durationMs = ms, spokenHash = SpokenText.hash(b))
        // The shipped file's limits (config/tools.json).
        val shipped = SmartFitConfig(voiceSpeedLimits = io.github.alalkipgen.autoflow.core.config.VoiceSpeedLimits.SHIPPED)
        val old = RecapV2(takes = listOf(take("Kore", 4_830)))
        val oldRow = RecapFit.rows(old, story, fit = shipped).single()
        assertEquals(FitChoice.SPEED, oldRow.recommended)
        assertNull(oldRow.choice, "an older project never changes by itself")
        assertEquals(1f, oldRow.voiceSpeed)
        val new = RecapFit.rows(old.copy(fitDefaults = FitDefaults.RECOMMENDED), story, fit = shipped).single()
        assertEquals(FitChoice.SPEED, new.choice)
        assertEquals(FitStatus.FITS, new.status)
        assertEquals(1.05f, new.voiceSpeed, 0.001f)
        // A saved choice wins over the recommendation.
        assertEquals(FitChoice.EXTEND, RecapFit.rows(old.copy(fitDefaults = FitDefaults.RECOMMENDED, fit = mapOf(b.id to "EXTEND")), story, fit = shipped).single().choice)
        // Charon may not speed up: its recommendation is Slow video, and a saved Speed up voice plays as Extend.
        val charon = old.copy(takes = listOf(take("Charon", 4_830)))
        assertEquals(FitChoice.SLOW_VIDEO, RecapFit.rows(charon, story, fit = shipped).single().recommended)
        assertEquals(1f, RecapFit.rows(charon.copy(fit = mapOf(b.id to "SPEED")), story, fit = shipped).single().voiceSpeed)
        // Thiha (Edge) at most 1.05×: 5.2 s needs 1.13×, so Speed up voice runs on at 1.05×.
        val thiha = RecapFit.rows(old.copy(takes = listOf(take("my-MM-ThihaNeural", 5_200)), fit = mapOf(b.id to "SPEED")), story, fit = shipped).single()
        assertEquals(1.05f, thiha.voiceSpeed)
        assertEquals(FitStatus.RUNS_ON, thiha.status)
        assertEquals(RecapFit.needMs(kotlin.math.ceil(5_200 / 1.05).toLong()), thiha.clipMs)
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
