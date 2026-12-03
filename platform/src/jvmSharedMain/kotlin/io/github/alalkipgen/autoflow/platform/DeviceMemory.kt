package io.github.alalkipgen.autoflow.platform

import java.io.File
import java.lang.management.ManagementFactory

/**
 * Memory this device can give a task now (F5 U-6a: voice removal needs ≈ 3 GB while UVR runs, D-217), or null when it
 * cannot be read. Linux and Android: `MemAvailable` in `/proc/meminfo` (free plus what the kernel can reclaim); the app
 * module on Android may use `ActivityManager.MemoryInfo.availMem` instead. Windows and macOS: the JVM's operating-system
 * bean (free physical memory).
 */
object DeviceMemory {
    fun availableBytes(): Long? = meminfo() ?: bean()

    /** `MemAvailable:  12345 kB` → bytes. */
    internal fun parseMeminfo(text: String): Long? = text.lineSequence()
        .firstOrNull { it.startsWith("MemAvailable:") }
        ?.let { Regex("(\\d+)\\s*kB").find(it)?.groupValues?.get(1)?.toLongOrNull() }
        ?.let { it * 1024 }

    private fun meminfo(): Long? = runCatching { File("/proc/meminfo").takeIf { it.canRead() }?.readText()?.let(::parseMeminfo) }.getOrNull()

    private fun bean(): Long? = runCatching {
        val os = ManagementFactory.getOperatingSystemMXBean()
        val m = os.javaClass.methods.firstOrNull { it.name == "getFreeMemorySize" || it.name == "getFreePhysicalMemorySize" } ?: return null
        m.isAccessible = true
        (m.invoke(os) as? Long)?.takeIf { it > 0 }
    }.getOrNull()
}
