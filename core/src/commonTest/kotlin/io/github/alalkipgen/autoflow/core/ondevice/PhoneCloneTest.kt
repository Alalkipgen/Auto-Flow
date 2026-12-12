package io.github.alalkipgen.autoflow.core.ondevice

import kotlin.math.PI
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The clone on a phone (the owner's guarded opt-in): listed only on a phone with 8 GB and dot-product instructions, and
 * only once a phone run gave its figures, which then stand for its peak and speed; the reference is cut at a pause.
 */
class PhoneCloneTest {
    private val sha = "a".repeat(64)
    private val vad = OnDeviceModel("vad", OnDeviceModel.VAD, files = listOf(ModelFile("silero_vad.onnx", "https://x/v", 1, sha)))
    private val clone = OnDeviceModel("voxcpm2", OnDeviceModel.CLONE, kind = OnDeviceModel.VOXCPM2, gate = mapOf("my" to "below"),
        peakRamMb = 5139, minutesPer10Min = 105.5, files = listOf(ModelFile("v.gguf", "https://x/v", 1, sha)))
    private val program = OnDeviceModel("llama-tts-linux-x64", OnDeviceModel.PROGRAM, os = OnDeviceModel.OS_LINUX_X64,
        files = listOf(ModelFile("p.zip", "https://x/p", 1, sha)))
    private val tested = clone.copy(phone = PhoneFigures("Pixel 8", minutesPer10Min = 80.0, peakRamMb = 4100))

    private fun android(vararg models: OnDeviceModel, fits: Boolean) =
        OnDeviceCatalog(models = models.toList()).forPlatform(OnDeviceModel.ANDROID_MAX_PEAK_MB, "android", phoneClone = fits)

    @Test
    fun aPhoneThatFitsListsTheCloneOnlyOnceAPhoneRunGaveItsFigures() {
        assertEquals(emptyList(), android(vad, clone, program, fits = true).clonePair, "not run on a phone yet")
        assertEquals(emptyList(), android(vad, tested, program, fits = false).clonePair, "this phone does not fit")
        assertEquals(emptyList(), android(vad, clone.copy(phone = PhoneFigures("Pixel 8", peakRamMb = 4100)), fits = true).clonePair, "no speed measured")
        val c = android(vad, tested, program, fits = true)
        assertTrue(c.bundledProgram)
        assertEquals(listOf("voxcpm2"), c.clonePair.map { it.id }, "the program is the app's own, not a download")
        assertEquals(listOf("vad", "voxcpm2"), c.models.map { it.id })
        assertEquals(4100, c.clonePair[0].peakRamMb)
        assertEquals(80.0, c.clonePair[0].minutesPer10Min)
        val desktop = OnDeviceCatalog(models = listOf(vad, tested, program)).forPlatform(null, OnDeviceModel.OS_LINUX_X64)
        assertFalse(desktop.bundledProgram)
        assertEquals(listOf("voxcpm2", "llama-tts-linux-x64"), desktop.clonePair.map { it.id })
        assertEquals(5139, desktop.clonePair[0].peakRamMb, "Desktop keeps its own figures")
        assertFalse(android(vad, fits = true).bundledProgram, "no clone listed")
    }

    @Test
    fun aPhoneFitsWithEightGigabytesAndDotProductOnEveryCore() {
        val dot = "processor\t: 0\nFeatures\t: fp asimd evtstrm aes pmull sha1 sha2 crc32 atomics fphp asimdhp cpuid asimdrdm lrcpc dcpop asimddp\n" +
            "processor\t: 1\nFeatures\t: fp asimd asimddp atomics\n"
        val plain = "processor\t: 0\nFeatures\t: fp asimd evtstrm aes pmull sha1 sha2 crc32\n"
        val mixed = dot + "processor\t: 2\nFeatures\t: fp asimd evtstrm\n"
        val eight = "MemTotal:        7654321 kB\nMemFree:  1000 kB\n"
        val six = "MemTotal:        5701234 kB\n"
        assertTrue(PhoneClone.fits(eight, dot))
        assertFalse(PhoneClone.fits(six, dot), "a 6 GB phone")
        assertFalse(PhoneClone.fits(eight, plain), "no dot-product instructions")
        assertFalse(PhoneClone.fits(eight, mixed), "one core without them")
        assertFalse(PhoneClone.fits("", dot), "memory not read")
        assertFalse(PhoneClone.fits(eight, ""), "CPU not read")
    }

    @Test
    fun theReferenceIsCutAtItsLastPauseBetweenSixAndTenSeconds() {
        val rate = 16_000
        fun voice(vararg pauses: ClosedFloatingPointRange<Double>, seconds: Double = 14.0) = FloatArray((seconds * rate).toInt()) { i ->
            val t = i.toDouble() / rate
            if (pauses.any { t in it }) 0.001f else (0.3 * sin(2 * PI * 220 * t)).toFloat()
        }
        assertEquals(7.75 * rate, PhoneClone.cut(voice(7.5..8.0), rate).toDouble(), 3.0)
        assertEquals(9.2 * rate, PhoneClone.cut(voice(3.0..3.5, 6.8..7.2, 9.0..9.4, 11.0..11.5), rate).toDouble(), 3.0, "the last one inside 6–10 s")
        assertEquals(10 * rate, PhoneClone.cut(voice(7.0..7.1), rate), "too short a pause: cut at 10 s")
        assertEquals(10 * rate, PhoneClone.cut(voice(), rate), "no pause: cut at 10 s")
        assertEquals(10 * rate, PhoneClone.cut(voice(5.0..5.6, 10.6..11.0), rate), "pauses outside 6–10 s")
        assertEquals(9.95 * rate, PhoneClone.cut(voice(9.8..10.1), rate).toDouble(), 3.0, "a pause across 10 s counts by its middle")
        assertEquals(8 * rate, PhoneClone.cut(voice(seconds = 8.0), rate), "a clip of 10 s or less stays whole")
    }
}
