package io.github.alalkipgen.autoflow.android.selftest

import kotlin.test.Test
import kotlin.test.assertEquals

/** The self-test report's battery line: an unknown level says so, and a cold battery reads as a minus temperature. */
class DeviceInfoTest {
    @Test fun batteryLevelAndTemperatureReadRight() {
        assertEquals("80%, charging, 31.5 °C", DeviceInfo.batteryText(80, 100, plugged = true, tenthsC = 315))
        assertEquals("level unknown, on battery", DeviceInfo.batteryText(-1, 100, plugged = false, tenthsC = null))
        assertEquals("50%, on battery, -0.5 °C", DeviceInfo.batteryText(1, 2, plugged = false, tenthsC = -5))
    }
}
