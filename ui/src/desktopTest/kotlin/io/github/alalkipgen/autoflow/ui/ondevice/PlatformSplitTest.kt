package io.github.alalkipgen.autoflow.ui.ondevice

import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Desktop lists every model, and of the programs the app runs only this system's (Linux or Windows on x64). */
class PlatformSplitTest {
    @Test fun desktopNamesItsSystemForThePrograms() {
        assertNull(OnDeviceMaxPeakMb)
        assertEquals(false, OnDevicePhoneClone, "Desktop downloads its program")
        assertEquals(OnDeviceModel.OS_WINDOWS_X64, desktopOs("Windows 11", "amd64"))
        assertEquals(OnDeviceModel.OS_LINUX_X64, desktopOs("Linux", "amd64"))
        assertEquals(OnDeviceModel.OS_LINUX_X64, desktopOs("Linux", "x86_64"))
        assertEquals("linux-aarch64", desktopOs("Linux", "aarch64"))
        assertEquals("mac-aarch64", desktopOs("Mac OS X", "aarch64"))
        assertEquals("windows-aarch64", desktopOs("Windows 11", "aarch64"))
    }
}
