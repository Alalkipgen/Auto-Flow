package io.github.alalkipgen.autoflow.ui.ondevice

internal actual val OnDeviceMaxPeakMb: Int? = io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModel.ANDROID_MAX_PEAK_MB

internal actual val OnDeviceOs: String = "android"

internal actual val OnDevicePhoneClone: Boolean by lazy {
    fun read(path: String) = runCatching { java.io.File(path).readText() }.getOrDefault("")
    io.github.alalkipgen.autoflow.core.ondevice.PhoneClone.fits(read("/proc/meminfo"), read("/proc/cpuinfo"))
}
