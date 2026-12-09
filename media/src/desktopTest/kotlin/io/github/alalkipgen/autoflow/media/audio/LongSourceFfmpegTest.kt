package io.github.alalkipgen.autoflow.media.audio

import io.github.alalkipgen.autoflow.core.dubbing.DubSpan
import io.github.alalkipgen.autoflow.media.render.DubPicture
import io.github.alalkipgen.autoflow.media.render.FfmpegRunner
import io.github.alalkipgen.autoflow.media.render.FilterGraphFile
import io.github.alalkipgen.autoflow.media.render.LocalFs
import io.github.alalkipgen.autoflow.media.render.MediaTaskJob
import io.github.alalkipgen.autoflow.media.render.ProcessTools
import io.github.alalkipgen.autoflow.media.render.RealFfmpeg
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A three-hour dub made the way the export makes it, with real ffmpeg on a small synthetic source (160×90, 10 fps,
 * a white flash at 10 790 s): the voice in 18 windows of beeps (one every 30 s and one with the flash), the sound
 * stage with a ducking long enough for a graph file, the picture drawn (made smaller) in 18 pieces and joined. The
 * result is three hours to the audio sample, and the beep and the flash at its end are within one frame.
 */
class LongSourceFfmpegTest {
    private val totalMs = 10_800_000L
    private val atSec = 10_790.0
    private val frameSec = 0.1

    @Test fun threeHoursStayInStepThroughWindowsAndPieces() = runBlocking {
        val (ffmpeg, ffprobe) = RealFfmpeg.orSkip("LongSourceFfmpegTest") ?: return@runBlocking
        val dir = RealFfmpeg.tempDir("long-source")
        try {
            File(dir, "source").mkdirs()
            make(ffmpeg, dir, "-f", "lavfi", "-i",
                "color=c=black:s=160x90:r=10:d=10800,drawbox=color=white:t=fill:enable='between(t,$atSec,${atSec + 0.29})'",
                "-f", "lavfi", "-i", "anullsrc=r=8000:cl=mono", "-t", "10800",
                "-c:v", "libx264", "-preset", "ultrafast", "-g", "100", "-pix_fmt", "yuv420p", "-c:a", "aac", "-b:a", "24k", "source/v.mp4")
            make(ffmpeg, dir, "-f", "lavfi", "-i", "sine=f=1000:r=24000:d=1,volume=0.5", "-c:a", "pcm_s16le", "source/beep.wav")
            val runner = FfmpegRunner(ProcessTools(), ffmpeg, LocalFs())
            val cues = (0 until 360).map { DubCue("source/beep.wav", it * 30_000L, 0, 1_000) } +
                DubCue("source/beep.wav", (atSec * 1000).toLong(), 0, 1_000)

            val voice = DubMixer.voicePlan(cues.sortedBy { it.atMs }, totalMs, 50)
            assertEquals(18, voice.windows.size)
            for (w in voice.windows) {
                w.tasks.forEach { render(runner, dir, it) }
                w.stems.forEach { File(dir, it.output).delete() }
            }
            File(dir, voice.list).writeText(voice.listText)

            val spans = cues.map { DubSpan(it.atMs, it.atMs + 1_000) }.sortedBy { it.startMs }
            val audio = MediaTaskJob(DubMixer.AUDIO, DubMixer.audioArgs("source/v.mp4", voice.list, totalMs, DubSound(0.15, 1.0, spans, 300),
                true, "64k"), "${DubMixer.PARTS_DIR}/audio.m4a", totalMs)
            assertTrue(FilterGraphFile.longGraphs(audio.args).isNotEmpty(), "the ducking goes through a graph file")
            render(runner, dir, audio)
            assertEquals(emptyList<String>(), File(dir, FilterGraphFile.DIR).list()?.toList().orEmpty(), "no graph file left")
            voice.windows.forEach { File(dir, it.voice.output).delete() }

            val picture = assertNotNull(DubMixer.picturePlan("source/v.mp4", totalMs, DubPicture(size = 128 to 72)))
            assertEquals(18, picture.pieces.size)
            picture.pieces.forEach { render(runner, dir, it) }
            File(dir, picture.list).writeText(picture.listText)
            val export = MediaTaskJob(DubMixer.EXPORT, DubMixer.joinArgs(picture.list, audio.output, totalMs), "exports/dub.mp4", totalMs)
            render(runner, dir, export)

            val out = File(dir, export.output)
            assertTrue(abs(RealFfmpeg.durationMs(ffprobe, out) - totalMs) <= 100, "three hours (${RealFfmpeg.durationMs(ffprobe, out)} ms)")
            assertEquals("audio,48000,518400000", probe(ffprobe, out, "codec_type,sample_rate,duration_ts", "a:0"), "the sound is 10 800 s to the sample")
            assertEquals("video,128,72", probe(ffprobe, out, "codec_type,width,height", "v:0"), "drawn smaller in every piece")
            val heard = onset(ffmpeg, out, "0:a", "silencedetect=n=-30dB:d=0.05", Regex("silence_end: ([0-9.]+)"))
            val seen = onset(ffmpeg, out, "0:v", "signalstats,metadata=print:key=lavfi.signalstats.YAVG",
                Regex("pts_time:([0-9.]+)\\s+(?:\\[[^\\]]*]\\s*)?lavfi\\.signalstats\\.YAVG=(1[5-9][0-9]|2[0-9][0-9])"))
            assertTrue(abs(heard - seen) <= frameSec, "the beep at $heard s and the flash at $seen s are within one frame")
            assertTrue(abs(seen - atSec) <= frameSec, "the flash stays at $atSec s ($seen)")
        } finally {
            dir.deleteRecursively()
        }
    }

    /** A fixture file made by ffmpeg in [dir] (a three-hour source takes a minute or two). */
    private fun make(ffmpeg: String, dir: File, vararg args: String) {
        val (code, log) = RealFfmpeg.run(listOf(ffmpeg, "-hide_banner", "-y", "-nostdin") + args, dir, timeoutSec = 900)
        assertEquals(0, code, log.takeLast(2_000))
    }

    /** One queue task as the render queue runs it: the output written in place of [MediaTaskJob.PART]. */
    private suspend fun render(runner: FfmpegRunner, dir: File, job: MediaTaskJob) {
        val out = File(dir, job.output).also { it.parentFile.mkdirs() }
        val r = runner.render(job.args.map { if (it == MediaTaskJob.PART) out.path else it }, dir.path, job.durationMs)
        assertIs<FfmpegRunner.Outcome.Rendered>(r, "${job.kind} ${job.output}: $r")
    }

    private fun probe(ffprobe: String, file: File, entries: String, stream: String): String =
        RealFfmpeg.run(listOf(ffprobe, "-v", "error", "-select_streams", stream, "-show_entries", "stream=$entries",
            "-of", "csv=p=0", file.path)).second.trim()

    /** The first time (s) [pattern] matches in what [filter] prints for [map] of [file], read from 5 s before the marks. */
    private fun onset(ffmpeg: String, file: File, map: String, filter: String, pattern: Regex): Double {
        val trim = if (map.endsWith(":a")) "atrim" else "trim"
        val log = RealFfmpeg.run(listOf(ffmpeg, "-hide_banner", "-nostdin", "-copyts", "-ss", "${atSec - 5}", "-i", file.path, "-map", map,
            "-filter:${map.last()}", "$trim=end=${atSec + 5},$filter", "-f", "null", "-")).second
        return assertNotNull(pattern.find(log), log.takeLast(2_000)).groupValues[1].toDouble()
    }
}
