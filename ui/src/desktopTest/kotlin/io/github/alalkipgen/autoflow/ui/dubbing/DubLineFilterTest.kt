package io.github.alalkipgen.autoflow.ui.dubbing

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The Voice step's No voice filter counts only lines that have words to speak. */
class DubLineFilterTest {
    private fun row(spoken: String) = DubVoiceRow(1, "c1", 0, 1_000, 1_000, spoken, take = null, old = false, fit = null)

    @Test fun aLineWithNothingToSayIsNotCountedAsNoVoice() {
        assertTrue(DubLineFilter.NONE.has(row("ဟုတ်ကဲ့")))
        assertFalse(DubLineFilter.NONE.has(row("")))
        assertFalse(DubLineFilter.NONE.has(row("  ")))
        assertTrue(DubLineFilter.ALL.has(row("")))
        assertFalse(DubLineFilter.DONE.has(row("")))
    }
}
