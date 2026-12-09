package io.github.alalkipgen.autoflow.ui.ondevice

import kotlin.test.Test
import kotlin.test.assertEquals

/** Download and memory sizes round into the unit they are shown in: never "1000 MB" or "0 MB". */
class SizeTextTest {
    @Test fun sizesRoundIntoTheUnitTheyShowIn() {
        assertEquals("83 MB", sizeText(82_777_325))
        assertEquals("2.5 GB", sizeText(2_451_000_000))
        assertEquals("1.0 GB", sizeText(999_600_000))
        assertEquals("1 MB", sizeText(999_600))
        assertEquals("999 KB", sizeText(999_499))
        assertEquals("420 KB", sizeText(420_000))
        assertEquals("0 KB", sizeText(0))
    }
}
