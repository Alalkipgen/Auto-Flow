package io.github.alalkipgen.autoflow.ai

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Two calls' usage together keeps every reported field. */
class UsagePlusTest {
    @Test fun countsAndModalitiesAddUpAndTheLaterModelAndThinkingWin() {
        val first = Usage("gemini-a", promptTokens = 100, outputTokens = 10, thinking = "low",
            promptByModality = mapOf("TEXT" to 40, "VIDEO" to 60), cachedTokens = 5)
        val second = Usage("gemini-b", attempts = 2, promptTokens = 50, thoughtTokens = 7, promptByModality = mapOf("TEXT" to 20, "AUDIO" to 30))
        val sum = first.plus(second)!!
        assertEquals("gemini-b", sum.model)
        assertEquals(3, sum.attempts)
        assertEquals(150, sum.promptTokens)
        assertEquals(10, sum.outputTokens)
        assertEquals(7, sum.thoughtTokens)
        assertEquals("low", sum.thinking, "the later call sent no thinking setting: the earlier one is kept")
        assertEquals(mapOf("TEXT" to 60, "VIDEO" to 60, "AUDIO" to 30), sum.promptByModality)
        assertEquals(5, sum.cachedTokens)
        assertEquals("high", first.plus(second.copy(thinking = "high"))!!.thinking)
        assertNull(Usage("m").plus(Usage("n"))!!.promptByModality)
        assertNull((null as Usage?).plus(null))
    }
}
