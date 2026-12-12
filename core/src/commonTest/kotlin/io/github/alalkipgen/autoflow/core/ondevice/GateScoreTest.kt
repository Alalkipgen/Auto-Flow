package io.github.alalkipgen.autoflow.core.ondevice

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GateScoreTest {
    @Test fun overTheBarIsMoreWrongThanItAllows() {
        assertTrue(GateScore("CER", 5.9, 5.8).overBar)
        assertFalse(GateScore("CER", 5.8, 5.8).overBar, "at the bar passes")
    }

    @Test fun timingIsLooseUnderNineInTenLines() {
        assertTrue(GateScore("WER", 3.2, 3.8, timed = 20, lines = 25).timingLoose)
        assertFalse(GateScore("WER", 3.2, 3.8, timed = 23, lines = 25).timingLoose, "92 % passes")
        assertFalse(GateScore("WER", 3.2, 3.8).timingLoose, "no timing measured")
        assertFalse(GateScore("WER", 3.2, 3.8, timed = 0, lines = 0).timingLoose, "no lines")
    }
}
