package io.github.alalkipgen.autoflow.core.ondevice

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DeviceFitTest {
    private val gb = 1024L * 1024 * 1024
    private val mb = 1024L * 1024
    private fun model(peak: Int?, bytes: Long = 100 * mb) =
        OnDeviceModel("m$peak", OnDeviceModel.ASR, files = listOf(ModelFile("f", "u", bytes, "0")), peakRamMb = peak)

    @Test fun ramAgainstThePeakDecidesFitsSlowOrOff() {
        val need = 1400 * mb
        assertEquals(Fit.FITS, DeviceFit.of(DeviceInfo(6 * gb, 8, 50 * gb), need, 700 * mb))
        assertEquals(Fit.SLOW, DeviceFit.of(DeviceInfo(2 * gb, 8, 50 * gb), need, 700 * mb)) // 1.46 ×
        assertEquals(Fit.NO_MEMORY, DeviceFit.of(DeviceInfo(1 * gb, 8, 50 * gb), need, 700 * mb))
        assertEquals(Fit.FITS, DeviceFit.of(DeviceInfo((1400 * mb * 1.5).toLong(), 4, null), need, 700 * mb))
    }

    @Test fun aPhoneNeedsTwiceThePeakToFitAndOneAndAHalfToRun() {
        val need = 2700 * mb
        fun phone(ram: Long) = DeviceInfo(ram, 8, 50 * gb, phone = true)
        assertEquals(Fit.FITS, DeviceFit.of(phone(6 * gb), need, 900 * mb)) // 2.28 ×
        assertEquals(Fit.SLOW, DeviceFit.of(phone(5 * gb), need, 900 * mb)) // 1.9 ×
        assertEquals(Fit.SLOW, DeviceFit.of(phone(4 * gb), need, 900 * mb)) // 1.52 ×
        assertEquals(Fit.NO_MEMORY, DeviceFit.of(phone(3584 * mb), need, 900 * mb), "Android keeps too much of 3.5 GB for itself") // 1.33 ×
        assertEquals(Fit.SLOW, DeviceFit.of(DeviceInfo(3584 * mb, 8, 50 * gb), need, 900 * mb), "the same RAM on a computer runs, slowly")
        assertEquals(Fit.FITS, DeviceFit.of(DeviceInfo(5 * gb, 8, 50 * gb), need, 900 * mb), "a computer fits at 1.5 ×")
    }

    @Test fun lowMemoryNowOnlyWarnsWhenTheFreeMemoryIsKnown() {
        val m = listOf(model(2700))
        assertTrue(DeviceFit.lowNow(DeviceInfo(8 * gb, 8, 50 * gb, phone = true, availBytes = 2 * gb), m))
        assertFalse(DeviceFit.lowNow(DeviceInfo(8 * gb, 8, 50 * gb, phone = true, availBytes = 3 * gb), m))
        assertFalse(DeviceFit.lowNow(DeviceInfo(8 * gb, 8, 50 * gb), m), "a computer reports no free memory: no warning")
        assertFalse(DeviceFit.lowNow(DeviceInfo(8 * gb, 8, 50 * gb, availBytes = 1 * gb), listOf(model(null))), "no measured peak: no warning")
    }

    @Test fun fewerThanFourCoresIsSlowEvenWithRamToSpare() {
        assertEquals(Fit.SLOW, DeviceFit.of(DeviceInfo(4 * gb, 2, 50 * gb), 1400 * mb, 700 * mb))
        assertEquals(Fit.SLOW, DeviceFit.of(DeviceInfo(null, 3, null), null, 700 * mb))
    }

    @Test fun storageNeedsTheFilesPlusTwentyPercent() {
        assertEquals(Fit.NO_STORAGE, DeviceFit.of(DeviceInfo(8 * gb, 8, 800 * mb), 700 * mb, 700 * mb))
        assertEquals(Fit.FITS, DeviceFit.of(DeviceInfo(8 * gb, 8, 841 * mb), 700 * mb, 700 * mb))
        // Nothing left to fetch: free space is not judged.
        assertEquals(Fit.FITS, DeviceFit.of(DeviceInfo(8 * gb, 8, 0), 700 * mb, 0))
        assertTrue(Fit.NO_STORAGE.downloadOff); assertTrue(Fit.NO_MEMORY.downloadOff)
        assertFalse(Fit.SLOW.downloadOff); assertFalse(Fit.FITS.downloadOff)
    }

    @Test fun unknownValuesSkipTheirCheck() {
        assertEquals(Fit.FITS, DeviceFit.of(DeviceInfo(), null, 700 * mb))
        assertEquals(Fit.FITS, DeviceFit.of(DeviceInfo(ramBytes = 512 * mb, cores = 8), null, 700 * mb))
    }

    @Test fun aSetNeedsItsHighestMeasuredPeak() {
        assertEquals(1400 * mb, DeviceFit.needRamBytes(listOf(model(1400), model(null), model(300))))
        assertNull(DeviceFit.needRamBytes(listOf(model(null))))
        val c = DeviceFit.check(DeviceInfo(1 * gb, 8, 50 * gb), listOf(model(1400), model(null)), 200 * mb)
        assertEquals(Fit.NO_MEMORY, c.fit); assertEquals(1400 * mb, c.needRamBytes); assertEquals(200 * mb, c.left)
    }
}
