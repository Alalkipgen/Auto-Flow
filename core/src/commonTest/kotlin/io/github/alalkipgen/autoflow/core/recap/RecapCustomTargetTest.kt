package io.github.alalkipgen.autoflow.core.recap

import io.github.alalkipgen.autoflow.core.model.CoreJson
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** D-129: the Custom target length — whole minutes, 1 … 999, typed with Latin or Myanmar digits. */
class RecapCustomTargetTest {
    @Test fun wholeMinutesBecomeTheTarget() {
        assertEquals(60_000L, Recap.customTargetMs("1"))
        assertEquals(1_500_000L, Recap.customTargetMs("25"))
        assertEquals(7_200_000L, Recap.customTargetMs("120"))
        assertEquals(Recap.MAX_CUSTOM_MINUTES * 60_000, Recap.customTargetMs("999"))
    }

    @Test fun emptyOrZeroKeepsTheLastTarget() {
        assertNull(Recap.customTargetMs(""))
        assertNull(Recap.customTargetMs("0"))
        assertNull(Recap.customTargetMs("000"))
        assertNull(Recap.customTargetMs("abc"))
    }

    @Test fun myanmarDigitsCountAndOtherCharactersAreDropped() {
        assertEquals("45", Recap.minutesDigits("၄၅"))
        assertEquals("90", Recap.minutesDigits(" 9-0 min"))
        assertEquals(5_400_000L, Recap.customTargetMs("၉၀"))
        // At most three digits: the field cannot go past 999.
        assertEquals("123", Recap.minutesDigits("12345"))
    }

    @Test fun aCustomTargetSurvivesTheProjectFile() {
        val recap = RecapV2(targetMs = 2_700_000)
        val back = CoreJson.decodeFromString(RecapV2.serializer(), CoreJson.encodeToString(RecapV2.serializer(), recap))
        assertEquals(2_700_000L, back.targetMs)
        assertEquals(2_700_000L, recap.toV1().targetMs)
    }

    @Test fun theAmberHeaderFollowsALongCustomTarget() {
        fun picked(minutes: Long) = Recap(targetMs = 3_600_000, scenes = listOf(RecapScene(0, minutes * 60_000, picked = true)))
        assertFalse(Scenes.offTarget(picked(55)))
        assertFalse(Scenes.offTarget(picked(70)))
        assertTrue(Scenes.offTarget(picked(40)))
        assertTrue(Scenes.offTarget(picked(80)))
    }
}
