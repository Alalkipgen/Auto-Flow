package io.github.alalkipgen.autoflow.ui.ondevice

/**
 * The most peak memory an on-device model may need on this platform to be listed at all: Android
 * [io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModel.ANDROID_MAX_PEAK_MB]; Desktop null (every model).
 */
internal expect val OnDeviceMaxPeakMb: Int?

/**
 * This system, for the programs the app runs ([io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModel.PROGRAM]):
 * [io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModel.OS_LINUX_X64] or
 * [io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModel.OS_WINDOWS_X64] on Desktop, another name where no program
 * is listed (Android, macOS, an arm64 Desktop).
 */
internal expect val OnDeviceOs: String

/**
 * This device may list the clone with the APK's own program: a phone that
 * [io.github.alalkipgen.autoflow.core.ondevice.PhoneClone.fits] (Android); false on Desktop, which downloads its program.
 */
internal expect val OnDevicePhoneClone: Boolean
