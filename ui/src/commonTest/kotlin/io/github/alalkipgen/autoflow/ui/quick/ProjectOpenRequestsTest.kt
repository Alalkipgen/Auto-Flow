package io.github.alalkipgen.autoflow.ui.quick

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** A notification's project to open: taken once; the latest request wins. */
class ProjectOpenRequestsTest {
    @Test fun aRequestIsTakenOnce() {
        val r = ProjectOpenRequests()
        assertNull(r.take())
        r.request("/p/A.autoflow")
        r.request("/p/B.autoflow")
        assertEquals("/p/B.autoflow", r.take())
        assertNull(r.take(), "once")
        assertNull(r.pending.value)
    }
}
