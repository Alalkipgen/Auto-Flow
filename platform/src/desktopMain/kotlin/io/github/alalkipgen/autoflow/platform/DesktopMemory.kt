package io.github.alalkipgen.autoflow.platform

/** The machine's physical memory, for the on-device download cards (null where the JVM does not tell). */
fun desktopPhysicalMemory(): Long? = runCatching {
    (java.lang.management.ManagementFactory.getOperatingSystemMXBean() as? com.sun.management.OperatingSystemMXBean)?.totalMemorySize
}.getOrNull()
