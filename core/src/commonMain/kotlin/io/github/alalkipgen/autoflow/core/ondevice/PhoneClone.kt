package io.github.alalkipgen.autoflow.core.ondevice

import kotlin.math.abs
import kotlin.math.pow

/**
 * Voice cloning on a phone, the owner's guarded opt-in (docs/perf/voice-clone.md, "Android opt-in"): VoxCPM2 with the
 * short settings — the program's context [CONTEXT] and the reference clip cut to [MIN_REF_SEC] … [MAX_REF_SEC] at its
 * last pause — run by the APK's own llama-tts ([PROGRAM]), built for arm64 with dot-product instructions. Only a phone
 * with that instruction set and at least [MIN_RAM_MB] of memory lists it ([fits]), and only once the clone model has
 * [PhoneFigures] from the 10-minute run on a real phone ([OnDeviceCatalog.forPlatform]).
 */
object PhoneClone {
    const val CONTEXT = "1024"
    const val MIN_REF_SEC = 6.0
    const val MAX_REF_SEC = 10.0

    /** An 8 GB phone reports 7.2–7.7 GB: the kernel and the hardware keep the rest. */
    const val MIN_RAM_MB = 7168

    /** The program, in the APK's native library folder (the only place Android lets an app run one). */
    const val PROGRAM = "libllamatts.so"

    /** A pause is at least [PAUSE_SEC] with every sample under [PAUSE_DB] (the gate's ffmpeg `silencedetect=noise=-35dB:d=0.2`). */
    const val PAUSE_SEC = 0.2
    const val PAUSE_DB = -35.0

    /**
     * This phone may run the clone: `/proc/meminfo`'s MemTotal is at least [MIN_RAM_MB] and every core in
     * `/proc/cpuinfo` lists `asimddp` (the dot-product instructions the program is built for).
     */
    fun fits(meminfo: String, cpuinfo: String): Boolean {
        val kb = Regex("""MemTotal:\s+(\d+)\s*kB""").find(meminfo)?.groupValues?.get(1)?.toLongOrNull() ?: return false
        val features = cpuinfo.lineSequence().filter { it.trimStart().startsWith("Features") }.map { l -> l.substringAfter(':').trim().split(Regex("\\s+")) }.toList()
        return kb / 1024 >= MIN_RAM_MB && features.isNotEmpty() && features.all { "asimddp" in it }
    }

    /**
     * Where to cut a reference clip of mono [samples] at [rate], in samples: the middle of its last pause whose middle
     * falls within [MIN_REF_SEC] … [MAX_REF_SEC], else at [MAX_REF_SEC]; the whole clip when it is no longer than that.
     */
    fun cut(samples: FloatArray, rate: Int): Int {
        val hi = (MAX_REF_SEC * rate).toInt()
        if (samples.size <= hi) return samples.size
        val lo = (MIN_REF_SEC * rate).toInt()
        val quietBelow = 10.0.pow(PAUSE_DB / 20).toFloat()
        val minRun = (PAUSE_SEC * rate).toInt()
        var best = -1
        var start = -1
        for (i in 0..samples.size) {
            if (i < samples.size && abs(samples[i]) < quietBelow) {
                if (start < 0) start = i
                continue
            }
            if (start >= 0 && i - start >= minRun) {
                val mid = (start + i) / 2
                if (mid in lo..hi) best = mid
            }
            start = -1
            if (i > hi) break
        }
        return if (best > 0) best else hi
    }
}
