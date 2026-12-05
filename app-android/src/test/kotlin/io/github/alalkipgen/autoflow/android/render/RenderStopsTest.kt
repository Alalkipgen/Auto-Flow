package io.github.alalkipgen.autoflow.android.render

import androidx.work.WorkInfo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class RenderStopsTest {
    @Test
    fun eachStopReasonSaysWhatStoppedTheRender() {
        assertTrue("6 hours in 24" in RenderStops.reason(WorkInfo.STOP_REASON_FOREGROUND_SERVICE_TIMEOUT))
        listOf(WorkInfo.STOP_REASON_QUOTA, WorkInfo.STOP_REASON_BACKGROUND_RESTRICTION, WorkInfo.STOP_REASON_APP_STANDBY)
            .forEach { assertTrue("battery saver" in RenderStops.reason(it)) }
        assertTrue("task manager" in RenderStops.reason(WorkInfo.STOP_REASON_USER))
        assertEquals(RenderStops.reason(null), RenderStops.reason(WorkInfo.STOP_REASON_UNKNOWN))
        assertTrue("stop reason ${WorkInfo.STOP_REASON_CONSTRAINT_CONNECTIVITY}" in RenderStops.reason(WorkInfo.STOP_REASON_CONSTRAINT_CONNECTIVITY))
    }

    @Test
    fun aServiceListedLateIsFoundByALaterCheck() = runTest {
        val waits = mutableListOf<Long>()
        var calls = 0
        val result = ForegroundCheck.run({ ++calls >= 3 }, wait = { waits += it })
        assertEquals(ForegroundCheck.Result(true, 3), result)
        assertEquals(listOf(ForegroundCheck.FIRST_MS, ForegroundCheck.EVERY_MS, ForegroundCheck.EVERY_MS), waits)
        assertEquals("yes (at check 3)", result.note)
    }

    @Test
    fun aServiceThatNeverRunsFailsAfterTheLastCheck() = runTest {
        var calls = 0
        val result = ForegroundCheck.run({ calls++; false }, wait = {})
        assertFalse(result.running)
        assertEquals(ForegroundCheck.RETRIES + 1, calls)
        assertEquals("NO (after ${ForegroundCheck.RETRIES + 1} checks)", result.note)
        assertEquals("yes", ForegroundCheck.run({ true }, wait = {}).note)
    }
}
