package io.github.alalkipgen.autoflow.ui.ondevice

import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModel

internal actual val OnDeviceMaxPeakMb: Int? = null

internal actual val OnDevicePhoneClone: Boolean = false

internal actual val OnDeviceOs: String = desktopOs(System.getProperty("os.name").orEmpty(), System.getProperty("os.arch").orEmpty())

/** [OnDeviceOs] from Java's `os.name` and `os.arch`. */
internal fun desktopOs(name: String, arch: String): String {
    val x64 = arch.lowercase() in setOf("amd64", "x86_64")
    return when {
        x64 && name.startsWith("Windows") -> OnDeviceModel.OS_WINDOWS_X64
        x64 && name.startsWith("Linux") -> OnDeviceModel.OS_LINUX_X64
        else -> "${name.lowercase().substringBefore(' ')}-${arch.lowercase()}"
    }
}
