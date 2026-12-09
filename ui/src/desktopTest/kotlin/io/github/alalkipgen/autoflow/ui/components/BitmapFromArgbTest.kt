package io.github.alalkipgen.autoflow.ui.components

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** A raw picture whose size its pixels do not fill, or too large to hold, fails with a plain message on every system. */
class BitmapFromArgbTest {
    @Test fun aSizeThePixelsDoNotFillFailsPlainly() {
        assertFailsWith<IllegalArgumentException> { bitmapFromArgb(4, 4, IntArray(15)) }
        assertFailsWith<IllegalArgumentException> { bitmapFromArgb(0, 4, IntArray(0)) }
        assertFailsWith<IllegalArgumentException> { bitmapFromArgb(-1, 4, IntArray(4)) }
        assertFailsWith<IllegalArgumentException>("width × height × 4 would wrap") { bitmapFromArgb(50_000, 50_000, IntArray(16)) }
        val ok = bitmapFromArgb(2, 3, IntArray(6) { -1 })
        assertEquals(2 to 3, ok.width to ok.height)
    }
}
