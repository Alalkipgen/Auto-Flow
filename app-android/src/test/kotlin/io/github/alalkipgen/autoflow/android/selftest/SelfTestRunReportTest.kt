package io.github.alalkipgen.autoflow.android.selftest

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/** A self-test torn down with its service is not reported as crashed; a real error still is. */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class SelfTestRunReportTest {
    @Test fun aCancelledRunHasNoReportAndSaysSo() = runTest {
        var ended: Pair<String?, Boolean>? = null
        val job = launch { reportRun("Self-test", { awaitCancellation() }) { report, cancelled -> ended = report to cancelled } }
        runCurrent()
        job.cancelAndJoin()
        val (report, cancelled) = ended!!
        assertNull(report)
        assertTrue(cancelled)
    }

    @Test fun anErrorIsReportedAsCrashed() = runTest {
        var ended: Pair<String?, Boolean>? = null
        reportRun("Auto Flow self-test", { error("boom") }) { report, cancelled -> ended = report to cancelled }
        val (report, cancelled) = ended!!
        assertTrue(report!!.startsWith("# Auto Flow self-test: CRASHED"), report)
        assertTrue("boom" in report)
        assertEquals(false, cancelled)
    }
}
