package io.github.alalkipgen.autoflow.core.ondevice

/** What this device has, read when a download card opens; null = could not be read, and that check is skipped. */
data class DeviceInfo(val ramBytes: Long? = null, val cores: Int? = null, val freeBytes: Long? = null)

/** Reads [DeviceInfo] for downloads into [dir] (free space is that folder's drive). */
fun interface DeviceReader {
    fun read(dir: String): DeviceInfo
}

/** How a set of on-device models fits this device, before it is downloaded (Final Plan G6). */
enum class Fit {
    /** RAM at least 1.5 × the models' peak, 4 cores or more, room for the files. */
    FITS,

    /** RAM 1–1.5 × the peak, or fewer than 4 cores: it runs, slowly. */
    SLOW,

    /** RAM below the peak: the download is off. */
    NO_MEMORY,

    /** Free space below the files + 20 %: the download is off. */
    NO_STORAGE,
    ;

    val downloadOff: Boolean get() = this == NO_MEMORY || this == NO_STORAGE
}

/** A set's [fit] on [device], with the memory it needs ([needRamBytes], null = not measured) and the bytes [left] to fetch. */
data class DeviceCheck(val fit: Fit, val device: DeviceInfo, val needRamBytes: Long?, val left: Long)

object DeviceFit {
    const val FITS_RAM = 1.5
    const val SPARE_STORAGE = 1.2
    const val FEW_CORES = 4
    private const val MB = 1024L * 1024

    /** The memory a set needs: the highest peak any of its models measured (they work together), or null. */
    fun needRamBytes(models: List<OnDeviceModel>): Long? = models.mapNotNull { it.peakRamMb }.maxOrNull()?.let { it * MB }

    /** [device] against [needRamBytes] (null = not measured: memory is not judged) and [downloadBytes] still to fetch. */
    fun of(device: DeviceInfo, needRamBytes: Long?, downloadBytes: Long): Fit {
        val free = device.freeBytes
        if (free != null && downloadBytes > 0 && free < downloadBytes * SPARE_STORAGE) return Fit.NO_STORAGE
        val ram = device.ramBytes
        if (ram != null && needRamBytes != null && ram < needRamBytes) return Fit.NO_MEMORY
        if (ram != null && needRamBytes != null && ram < needRamBytes * FITS_RAM) return Fit.SLOW
        if (device.cores != null && device.cores < FEW_CORES) return Fit.SLOW
        return Fit.FITS
    }

    /** [of] for [models], with [left] bytes still to download. */
    fun check(device: DeviceInfo, models: List<OnDeviceModel>, left: Long): DeviceCheck =
        needRamBytes(models).let { need -> DeviceCheck(of(device, need, left), device, need, left) }
}
