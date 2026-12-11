package io.github.alalkipgen.autoflow.platform

import io.github.alalkipgen.autoflow.core.ondevice.DeviceInfo
import io.github.alalkipgen.autoflow.core.ondevice.DeviceReader
import java.io.File

/**
 * This device for the on-device download cards: [ramBytes] (the platform's total memory), the cores the app may use, and
 * the free space of the drive the models go to — the nearest folder of [read]'s dir that exists, as it may not yet.
 */
class JvmDeviceReader(private val ramBytes: () -> Long?) : DeviceReader {
    override fun read(dir: String): DeviceInfo = DeviceInfo(
        ramBytes = runCatching { ramBytes() }.getOrNull()?.takeIf { it > 0 },
        cores = Runtime.getRuntime().availableProcessors().takeIf { it > 0 },
        freeBytes = runCatching { generateSequence(File(dir).absoluteFile) { it.parentFile }.firstOrNull { it.exists() }?.usableSpace }
            .getOrNull()?.takeIf { it > 0 },
    )
}
