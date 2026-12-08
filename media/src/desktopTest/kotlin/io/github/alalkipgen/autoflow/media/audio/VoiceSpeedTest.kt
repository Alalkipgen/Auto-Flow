package io.github.alalkipgen.autoflow.media.audio

import io.github.alalkipgen.autoflow.core.audio.Pitch
import io.github.alalkipgen.autoflow.media.render.RealFfmpeg
import java.io.File
import kotlin.math.abs
import kotlin.test.*

/**
 * A voice card's speed — the golden args, then real ffmpeg on a voice-like 24 kHz tone: at each of the
 * card speeds the take's length is 1 ÷ the speed, the pitch stays, and the take is 16-bit mono wav.
 */
class VoiceSpeedTest {
    @Test fun goldenArgs() {
        assertEquals(listOf("-hide_banner", "-y", "-nostdin", "-i", "a.wav", "-vn", "-af", "atempo=0.9", "-ac", "1", "-c:a", "pcm_s16le", "-f", "wav",
            "a.speed.wav"), VoiceSpeed.args("a.wav", 0.9, "a.speed.wav"))
        assertEquals("atempo=1.1", VoiceSpeed.args("a", 1.1, "b")[7])
    }

    /** A speed ffmpeg's one atempo cannot take never reaches it: not a number plays at 1, the rest is kept in 0.5–2. */
    @Test fun aSpeedOutsideTheRangeOrNotANumberIsKeptSafe() {
        assertEquals("atempo=1.0", VoiceSpeed.args("a", Double.NaN, "b")[7])
        assertEquals("atempo=1.0", VoiceSpeed.args("a", Double.POSITIVE_INFINITY, "b")[7])
        assertEquals("atempo=2.0", VoiceSpeed.args("a", 5.0, "b")[7])
        assertEquals("atempo=0.5", VoiceSpeed.args("a", 0.1, "b")[7])
        assertEquals("atempo=0.5", VoiceSpeed.args("a", -1.0, "b")[7])
    }

    @Test fun realFfmpegChangesTheLengthNotThePitch() {
        val (ffmpeg, ffprobe) = RealFfmpeg.orSkip("VoiceSpeedTest") ?: return
        val dir = RealFfmpeg.tempDir("voice-speed")
        try {
            val take = File(dir, "take.wav")
            RealFfmpeg.ok(listOf(ffmpeg, "-hide_banner", "-y", "-f", "lavfi", "-i",
                "aevalsrc='if(lt(mod(t,1),0.6),0.7*(0.25*sin(2*PI*180*t)+0.3*sin(4*PI*180*t)+0.12*sin(6*PI*180*t)),0)':s=24000:d=4",
                "-c:a", "pcm_s16le", take.path))
            val ms = RealFfmpeg.durationMs(ffprobe, take)
            val f0 = assertNotNull(Pitch.medianF0(RealFfmpeg.samples(ffmpeg, take, dir), 48_000))
            for (speed in listOf(0.9, 1.1)) {
                val out = File(dir, "s$speed.wav")
                RealFfmpeg.ok(listOf(ffmpeg) + VoiceSpeed.args(take.path, speed, out.path))
                val length = RealFfmpeg.durationMs(ffprobe, out) / ms.toDouble()
                assertTrue(abs(length - 1 / speed) < 0.02, "×$speed: length ×$length, wanted ×${1 / speed}")
                val ratio = assertNotNull(Pitch.medianF0(RealFfmpeg.samples(ffmpeg, out, dir), 48_000)) / f0
                assertTrue(abs(ratio - 1) < 0.02, "×$speed: the pitch moved ×$ratio")
                val bytes = out.readBytes()
                assertNotNull(PcmWav.parse(bytes), "16-bit PCM wav")
                assertEquals(1, (bytes[22].toInt() and 0xff) or ((bytes[23].toInt() and 0xff) shl 8), "mono")
            }
        } finally {
            dir.deleteRecursively()
        }
    }
}
