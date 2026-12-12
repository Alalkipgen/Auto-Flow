package io.github.alalkipgen.autoflow.platform

import io.github.alalkipgen.autoflow.core.ondevice.DeviceInfo
import io.github.alalkipgen.autoflow.core.ondevice.DeviceReader
import java.io.File

/**
 * This device for the on-device download cards: [ramBytes] (the platform's total memory), the cores the app may use, and
 * the free space of the drive the models go to — the nearest folder of [read]'s dir that exists, as it may not yet. A
 * [phone] is judged with more memory room; [availBytes] is the memory the system could give the app now (Android).
 */
class JvmDeviceReader(
    private val phone: Boolean = false,
    private val availBytes: () -> Long? = { null },
    private val ramBytes: () -> Long?,
) : DeviceReader {
    override fun read(dir: String): DeviceInfo = DeviceInfo(
        phone = phone,
        availBytes = runCatching { availBytes() }.getOrNull()?.takeIf { it > 0 },
        ramBytes = runCatching { ramBytes() }.getOrNull()?.takeIf { it > 0 },
        cores = Runtime.getRuntime().availableProcessors().takeIf { it > 0 },
        freeBytes = runCatching { generateSequence(File(dir).absoluteFile) { it.parentFile }.firstOrNull { it.exists() }?.usableSpace }
            .getOrNull()?.takeIf { it > 0 },
    )
}
