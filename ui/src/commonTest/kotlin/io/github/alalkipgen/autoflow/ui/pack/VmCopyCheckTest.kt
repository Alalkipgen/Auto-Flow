package io.github.alalkipgen.autoflow.ui.pack

import io.github.alalkipgen.autoflow.core.model.SourceVideo
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class VmCopyCheckTest {
    private val phone = SourceVideo("source/movie.mp4", 50_000_000, 120_000, 1280, 720, 25.0, audioLeadMs = 40)
    private val copy = phone.copy(sizeBytes = 48_000_000, durationMs = 120_400, audioLeadMs = 0)

    private fun mix(x: Long): Long {
        var z = x + -0x61c8864680b583ebL
        z = (z xor (z ushr 30)) * -0x40a7b892e31b1a47L
        z = (z xor (z ushr 27)) * -0x6b2fb644ecceee15L
        return (z xor (z ushr 31)) and Long.MAX_VALUE
    }

    /** The package's sound is film 1; the copy is [seed]'s film, [shiftMs] later, quieter (another encode). */
    private fun read(seed: Long = 1, shiftMs: Long = 0, calls: MutableList<Long>? = null) = VmCopyCheck.Read { file, from, to, lead ->
        val copyFile = file == "copy.mkv"
        if (copyFile) calls?.add(lead)
        val s = if (copyFile) seed else 1
        val start = (from - if (copyFile) shiftMs else 0) * 16
        ShortArray(((to - from) * 16).toInt()) { j ->
            val i = start + j
            val amp = (mix(i.floorDiv(800L) * 31 + s) and 0x1FFF).toInt()
            val noise = (mix(i * 7 + s * 1_000_003L) and 0xFFFF).toInt() - 32_768
            (amp * noise / 32_768 * if (copyFile) 0.7 else 1.0).toInt().toShort()
        }
    }

    @Test
    fun theSameFilmFromAnotherCopyPassesWithItsOwnRecord() = runTest {
        val leads = mutableListOf<Long>()
        assertEquals(VmCopyCheck.Result.Ok(copy), VmCopyCheck.check(phone, "sound.flac", copy, "copy.mkv", read(shiftMs = 20, calls = leads)))
        assertEquals(List(VmCopyCheck.SPANS) { 0L }, leads, "the copy is read with its own lead")
    }

    @Test
    fun aShiftedCopyAnotherFilmAndAnotherPictureAreRefused() = runTest {
        suspend fun refused(c: SourceVideo = copy, sound: String? = "sound.flac", r: VmCopyCheck.Read = read()) =
            assertIs<VmCopyCheck.Result.Refused>(VmCopyCheck.check(phone, sound, c, "copy.mkv", r)).reason
        assertTrue("ms off" in refused(r = read(shiftMs = 500)))
        assertTrue("not the project's video's sound" in refused(r = read(seed = 2)))
        assertTrue("1920×1080" in refused(copy.copy(width = 1920, height = 1080)))
        assertTrue("2:02" in refused(copy.copy(durationMs = 122_000)))
        assertTrue("no sound" in refused(sound = null))
    }
}
