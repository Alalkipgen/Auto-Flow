package io.github.alalkipgen.autoflow.ui.pack

import io.github.alalkipgen.autoflow.media.render.BurnFit
import io.github.alalkipgen.autoflow.media.render.BurnLength
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** A package's lines and line length: one without the other keeps the project's, never drops what is there. */
class PlanFitTest {
    private val project = BurnFit(2, BurnLength.LONG)

    @Test fun eitherHalfIsKept() {
        assertEquals(BurnFit(1, BurnLength.SHORT), planFit(1, "SHORT") { project })
        assertEquals(BurnFit(1, BurnLength.LONG), planFit(1, null) { project }, "lines without a length")
        assertEquals(BurnFit(2, BurnLength.SHORT), planFit(null, "SHORT") { project }, "a length without lines")
        assertEquals(BurnFit(1, BurnLength.LONG), planFit(1, "WIDE") { project }, "an unknown length keeps the project's")
        assertEquals(BurnFit(2, BurnLength.SHORT), planFit(7, "SHORT") { project }, "lines outside 1–2 keep the project's")
        assertNull(planFit(null, null) { project })
    }
}
