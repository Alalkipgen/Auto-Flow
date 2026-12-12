package io.github.alalkipgen.autoflow.ui.ondevice

/**
 * The most peak memory an on-device model may need on this platform to be listed at all: Android
 * [io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModel.ANDROID_MAX_PEAK_MB]; Desktop null (every model).
 */
internal expect val OnDeviceMaxPeakMb: Int?
