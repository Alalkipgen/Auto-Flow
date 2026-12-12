package io.github.alalkipgen.autoflow.android.selftest

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Self-test "My voice: 10 minutes": the figures it reports, counted as the gate counts them, and when it gives the `phone` line. */
class CloneTenMinutesTest {
    private fun run(takes: List<CloneTake>, stop: String? = null) =
        CloneRun("samsung SM-S918B", "2026-01-01 10:00 UTC", 4_500_000, emptyList(), emptyList(), takes, stop, emptyList())

    @Test fun tenMinutesWithNoFailedTakeGiveThePhoneLine() {
        val r = run(List(60) { CloneTake(80, 10.2, 75.0, 3900 + it) })
        assertEquals("PASSED", r.verdict())
        assertEquals(73.5, r.minutesPer10Min, "every take's time over the speech made, × 10")
        assertEquals(3959, r.peakMb)
        assertEquals(""""phone": { "device": "samsung SM-S918B", "minutesPer10Min": 73.5, "peakRamMb": 3959 }""", r.phoneLine())
        val md = r.markdown()
        assertTrue(md.startsWith("# Auto Flow self-test, My voice 10 minutes: PASSED") && md.contains(r.phoneLine()!!), md)
    }

    @Test fun aFailedTakeAnEarlyStopOrNoPeakGiveNoPhoneLine() {
        val good = CloneTake(80, 10.0, 70.0, 3900)
        val failed = run(List(60) { good } + CloneTake(80, 0.0, 30.0, 2000, "exit 1 | out of memory"))
        assertEquals("FAILED (1 take failed)", failed.verdict())
        assertNull(failed.phoneLine())
        assertTrue(failed.markdown().contains("| exit 1 / out of memory |"), "a problem stays in its table cell")
        assertEquals("INCOMPLETE (Cancelled after 10 takes)", run(List(10) { good }, "Cancelled after 10 takes").verdict())
        assertEquals("NOT RUN (Phone fits: MemTotal 5600 MB)", run(emptyList(), "Phone fits: MemTotal 5600 MB").verdict())
        assertNull(run(List(60) { good.copy(peakMb = null) }).phoneLine(), "no peak memory read")
    }

    @Test fun linesPeakMemoryAndTimeRead() {
        assertEquals(listOf("a", "b"), CloneTenMinutes.lines("# note\na\n\n  b \n"))
        assertEquals(3927, CloneTenMinutes.vmHwmMb("Name:\tlibllamatts.so\nVmPeak:\t 5000000 kB\nVmHWM:\t 4021340 kB\n"))
        assertNull(CloneTenMinutes.vmHwmMb("Name:\tsh\n"))
        assertEquals("1 h 15 min", CloneTenMinutes.minutes(75 * 60_000L))
        assertEquals("42 s", CloneTenMinutes.minutes(42_000L))
    }
}
