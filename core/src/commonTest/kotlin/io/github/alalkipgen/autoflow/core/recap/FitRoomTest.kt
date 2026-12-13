package io.github.alalkipgen.autoflow.core.recap

import io.github.alalkipgen.autoflow.core.text.ShortenTarget
import kotlin.test.Test
import kotlin.test.assertEquals

/** ✨ Shorten's room ([RecapFit.roomMs]) and its shared ratio rule ([ShortenTarget]). */
class FitRoomTest {
    @Test fun aTakeLongerThanTheRoomIsExactlyOneRecommendedFitCallsExtend() {
        val fits = listOf(SmartFitConfig(), SmartFitConfig(recommend = SmartFitConfig.Recommend(minVideoSlow = 0.9f, maxFreezeMs = 0)),
            SmartFitConfig(recommend = SmartFitConfig.Recommend(minVideoSlow = 0.7f, maxFreezeMs = 3_000)))
        for (fit in fits) for (scene in listOf(0L, 300L, 600L, 1_000L, 2_400L, 5_000L, 9_000L))
            for (limit in listOf(1f, 1.05f, 1.2f, 1.5f)) for (lead in listOf(0L, 200L, 1_000L)) {
                val room = RecapFit.roomMs(scene, limit, fit, lead)
                for (take in (0L..14_000L step 37) + listOf(room - 1, room, room + 1)) {
                    val extend = RecapFit.recommend(scene, take, limit, fit, lead) == FitChoice.EXTEND
                    assertEquals(extend, take > room, "scene $scene, take $take, limit $limit, lead $lead, $fit: room $room")
                }
            }
    }

    @Test fun theRoomIsTheLongestFitSmartFitAllows() {
        val fit = SmartFitConfig() // slow to 0.8×, freeze up to 1.5 s
        // Scene 5 s at the default lead: budget 4.6 s; 1.2× → 5.52 s; slowed → 5 000 ÷ 0.8 − 0.4 s = 5.85 s; freeze → 6.1 s.
        assertEquals(6_100, RecapFit.roomMs(5_000, 1.2f, fit))
        // A fast voice can hold more than the freeze: 1.5× of 4.6 s = 6.9 s.
        assertEquals(6_900, RecapFit.roomMs(5_000, 1.5f, fit))
        // A picture that may slow without end holds any take.
        assertEquals(Long.MAX_VALUE, RecapFit.roomMs(5_000, 1f, SmartFitConfig(recommend = SmartFitConfig.Recommend(minVideoSlow = 0f))))
    }

    @Test fun theRatioRuleWorksInAnyUnit() {
        assertEquals(19, ShortenTarget.max(30, 2_000, 3_000), "30 × 2/3 × 0.95 = 19")
        assertEquals(42, ShortenTarget.max(60, 6_100, 8_200), "60 × 6.1/8.2 × 0.95 = 42.4 → 42")
        assertEquals(1, ShortenTarget.max(10, 0, 3_000), "never below one")
        assertEquals(30, ShortenTarget.max(30, 2_000, 0), "no take: no limit from it")
    }
}
