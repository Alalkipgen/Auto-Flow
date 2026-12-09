package io.github.alalkipgen.autoflow.media.audio

import io.github.alalkipgen.autoflow.media.render.DubPicture
import io.github.alalkipgen.autoflow.media.render.MediaTaskJob
import io.github.alalkipgen.autoflow.media.render.RealFfmpeg
import java.io.File
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The export in two stages with real ffmpeg on a two-hour source (25 fps, a white flash and a beep together at
 * 7 190 s): the sound mixed once into `.m4a` is exactly the video's length to the sample, and the copied picture with
 * that sound is still in step at the end — within one frame, in mp4 and in mkv.
 */
class DubExportStagesFfmpegTest {
    private val totalMs = 7_200_000L
    private val atSec = 7_190.0
    private val frameSec = 1 / 25.0

    @Test fun twoHoursStayInStepToTheEnd() {
        val (ffmpeg, ffprobe) = RealFfmpeg.orSkip("DubExportStagesFfmpegTest") ?: return
        val dir = RealFfmpeg.tempDir("dub-stages")
        try {
            File(dir, "source").mkdirs(); File(dir, "parts").mkdirs()
            RealFfmpeg.ok(listOf(ffmpeg, "-hide_banner", "-y", "-nostdin", "-f", "lavfi", "-i",
                "color=c=black:s=64x36:r=25:d=7200,drawbox=color=white:t=fill:enable='between(t,$atSec,${atSec + 0.19})'",
                "-f", "lavfi", "-i", "aevalsrc='if(between(t,$atSec,${atSec + 0.2}),0.5*sin(2*PI*1000*t),0)':s=8000:d=7200",
                "-c:v", "libx264", "-preset", "ultrafast", "-g", "250", "-pix_fmt", "yuv420p", "-c:a", "aac", "-b:a", "32k", "source/v.mp4"), dir)
            // the voice as twelve silent 10-minute windows read through the concat demuxer, as the export reads them
            RealFfmpeg.ok(listOf(ffmpeg, "-hide_banner", "-y", "-nostdin", "-f", "lavfi", "-i", "anullsrc=r=8000:cl=mono", "-t", "600",
                "-c:a", "pcm_s16le", "parts/silence.wav"), dir)
            File(dir, "parts/voice.ffconcat").writeText("ffconcat version 1.0\n" + "file 'silence.wav'\n".repeat(12))

            val sound = File(dir, "parts/audio.m4a")
            val mix = DubMixer.audioArgs("source/v.mp4", "parts/voice.ffconcat", totalMs, DubSound(1.0), true, "64k")
            RealFfmpeg.ok(listOf(ffmpeg) + mix.map { if (it == MediaTaskJob.PART) sound.path else it }, dir)
            assertEquals("audio,48000,345600000", probe(ffprobe, sound, "codec_type,sample_rate,duration_ts"), "the sound is 7 200 s to the sample")

            for (ext in listOf("mp4", "mkv")) {
                val out = File(dir, "dub.$ext")
                val args = DubMixer.pictureArgs("source/v.mp4", "parts/audio.m4a", totalMs, ext, DubPicture())
                RealFfmpeg.ok(listOf(ffmpeg) + args.map { if (it == MediaTaskJob.PART) out.path else it }, dir)
                assertTrue(abs(RealFfmpeg.durationMs(ffprobe, out) - totalMs) <= 40, "$ext: the video's length")
                if (ext == "mp4") assertEquals("audio,48000,345600000", probe(ffprobe, out, "codec_type,sample_rate,duration_ts", "a:0"), "copied, not encoded again")
                val heard = onset(ffmpeg, out, "0:a", "silencedetect=n=-30dB:d=0.05", Regex("silence_end: ([0-9.]+)"))
                val seen = onset(ffmpeg, out, "0:v", "signalstats,metadata=print:key=lavfi.signalstats.YAVG",
                    Regex("pts_time:([0-9.]+)\\s+(?:\\[[^\\]]*]\\s*)?lavfi\\.signalstats\\.YAVG=(1[5-9][0-9]|2[0-9][0-9])"))
                assertTrue(abs(heard - seen) <= frameSec, "$ext: the beep at $heard s and the flash at $seen s are within one frame")
                assertTrue(abs(seen - atSec) <= frameSec, "$ext: the flash stays at $atSec s ($seen)")
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun probe(ffprobe: String, file: File, entries: String, stream: String? = null): String =
        RealFfmpeg.run(listOfNotNull(ffprobe, "-v", "error", stream?.let { "-select_streams" }, stream, "-show_entries", "stream=$entries",
            "-of", "csv=p=0", file.path)).second.trim()

    /** The first time (s) [pattern] matches in what [filter] prints for [map] of [file], read from 5 s before the marks. */
    private fun onset(ffmpeg: String, file: File, map: String, filter: String, pattern: Regex): Double {
        val trim = if (map.endsWith(":a")) "atrim" else "trim"
        val log = RealFfmpeg.run(listOf(ffmpeg, "-hide_banner", "-nostdin", "-copyts", "-ss", "${atSec - 5}", "-i", file.path, "-map", map,
            "-filter:${map.last()}", "$trim=end=${atSec + 5},$filter", "-f", "null", "-")).second
        return assertNotNull(pattern.find(log), log.takeLast(2_000)).groupValues[1].toDouble()
    }
}
