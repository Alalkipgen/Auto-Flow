package io.github.alalkipgen.autoflow.media.audio

import io.github.alalkipgen.autoflow.core.recap.AudioChunk
import io.github.alalkipgen.autoflow.core.recap.ChunkScene
import io.github.alalkipgen.autoflow.core.config.ToolsConfig
import io.github.alalkipgen.autoflow.media.probe.MediaProbe
import io.github.alalkipgen.autoflow.media.render.DubPicture
import io.github.alalkipgen.autoflow.media.render.LocalFs
import io.github.alalkipgen.autoflow.media.render.MediaTaskJob
import io.github.alalkipgen.autoflow.media.render.ProcessTools
import io.github.alalkipgen.autoflow.media.render.RealFfmpeg
import io.github.alalkipgen.autoflow.media.render.RenderCompiler
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlinx.coroutines.runBlocking

/**
 * Source sound alignment with a real ffmpeg: two 2-second videos whose sound has a click at 0.30 s of the picture's
 * timeline — one whose sound starts 0.278 s after its picture, one whose sound starts 0.2 s before it. The probe
 * finds the lead, and the Dub mix and its export, Add on top, Save the sound only, the cleaning's Before, and the
 * transcription PCM and scene sound all put the click at 0.30 s ±10 ms (a seek moves it by exactly the seek). An
 * MPEG-TS video with late sound, rewrapped as Matroska (its sound copied, or Blu-ray PCM as FLAC), keeps the same lead.
 * Sound in package: the 16 kHz FLAC read with lead 0 gives the same click and pauses as the video read with its lead,
 * also from an MPEG-TS video (late sound rewrapped as the app does first) and a variable frame rate one.
 */
class SourceSoundFfmpegTest {
    @Test fun soundThatStartsLateIsPaddedToThePicture() = check("late", soundAfterPictureMs = 278)

    @Test fun soundThatStartsEarlyIsCutBackToThePicture() = check("early", soundAfterPictureMs = -200)

    @Test fun anMpegTsVideoRewrappedAsMatroskaKeepsItsLead() = rewrap("aac", listOf("-c:a", "aac", "-b:a", "128k"), copies = true)

    @Test fun bluRayPcmInMpegTsIsRewrappedWithFlac() =
        rewrap("bluray", listOf("-c:a", "pcm_bluray", "-ac", "2", "-mpegts_m2ts_mode", "1"), copies = false)

    @Test fun thePackageSoundOfAnMpegTsVideoKeepsItsSpeechAndPauses() = packaged("ts", container = "ts", soundAfterPictureMs = 0)

    @Test fun thePackageSoundOfARewrappedMpegTsKeepsItsSpeechAndPauses() = packaged("ts-late", container = "ts", soundAfterPictureMs = 278)

    @Test fun thePackageSoundOfAVariableFrameRateVideoKeepsItsSpeechAndPauses() =
        packaged("vfr", container = "mp4", soundAfterPictureMs = 278)

    /**
     * A 5 s video with three bursts of speech-like tone and pauses between them: the package sound (lead 0) starts its
     * speech within 1 ms of the video read with its lead, and [PauseFinder] finds the same pauses within one frame.
     * A TS with late sound is rewrapped first, as the app does before it reads one.
     */
    private fun packaged(name: String, container: String, soundAfterPictureMs: Long) {
        val (ffmpeg, ffprobe) = RealFfmpeg.orSkip("SourceSoundFfmpegTest") ?: return
        val dir = RealFfmpeg.tempDir("source-package-$name")
        try {
            val vfr = container == "mp4"
            // VFR: 30 fps for the first second, then only every 4th and 7th frame, like a phone in poor light.
            val frames = if (vfr) listOf("-vf", "select='lt(n,30)+not(mod(n,4))+not(mod(n,7))'", "-fps_mode", "vfr") else emptyList()
            RealFfmpeg.ok(listOf(ffmpeg, "-hide_banner", "-y", "-nostdin", "-f", "lavfi", "-i", "testsrc=s=64x36:r=30:d=5") +
                frames + listOf("-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p", "pic.mp4"), dir)
            RealFfmpeg.ok(listOf(ffmpeg, "-hide_banner", "-y", "-nostdin", "-f", "lavfi", "-i",
                "aevalsrc='0.5*sin(2*PI*220*t)*(between(t,0.5,1.4)+between(t,2.2,3.0)+between(t,3.9,4.6))':s=48000:d=5", "snd.wav"), dir)
            val shift = if (soundAfterPictureMs > 0) listOf("-itsoffset", RenderCompiler.sec(soundAfterPictureMs)) else emptyList()
            val file = if (vfr) "v.mp4" else "v.ts"
            RealFfmpeg.ok(listOf(ffmpeg, "-hide_banner", "-y", "-nostdin", "-i", "pic.mp4") + shift + listOf("-i", "snd.wav",
                "-map", "0:v", "-map", "1:a", "-c:v", "copy", "-c:a", "aac", "-b:a", "128k", "-t", "5") +
                (if (vfr) emptyList() else listOf("-f", "mpegts")) + file, dir)
            fun probe(path: String) = runBlocking {
                assertIs<MediaProbe.Result.Ok>(MediaProbe(ProcessTools(), ffprobe).probe(File(dir, path).path, dir.path)).info
            }
            if (vfr) {
                val rates = RealFfmpeg.run(listOf(ffprobe, "-v", "error", "-select_streams", "v:0", "-show_entries",
                    "stream=r_frame_rate,avg_frame_rate", "-of", "csv=p=0", file), dir).second.trim().split(',')
                assertTrue(rates.size == 2 && rates[0] != rates[1], "a variable frame rate video: $rates")
            }
            val video = if (!vfr && soundAfterPictureMs != 0L) {
                assertTrue(SourceSound.needsRewrap(probe(file).container))
                RealFfmpeg.ok(listOf(ffmpeg) + SourceSound.rewrapArgs(file, "movie.mkv", flac = false), dir)
                "movie.mkv"
            } else file
            val info = probe(video)
            if (video == "v.ts") assertEquals("mpegts", info.container)
            val lead = info.audioLeadMs
            assertTrue(abs(lead - soundAfterPictureMs) <= 30, "the probe's lead $lead ≈ $soundAfterPictureMs")

            RealFfmpeg.ok(listOf(ffmpeg) + SourceSound.packageArgs(video, "sound.flac", lead), dir)
            RealFfmpeg.ok(listOf(ffmpeg) + SpanPcm.args(video, "video.pcm", 0, 5_000, SpanPcm.RATE, lead), dir)
            RealFfmpeg.ok(listOf(ffmpeg) + SpanPcm.args("sound.flac", "sound.pcm", 0, 5_000, SpanPcm.RATE), dir)
            fun speechStartMs(pcm: String) = s16(File(dir, pcm).readBytes()).indexOfFirst { abs(it) > 0.25f }
                .also { assertTrue(it >= 0, "$pcm: no speech") } * 1000.0 / SpanPcm.RATE
            val fromVideo = speechStartMs("video.pcm")
            val fromSound = speechStartMs("sound.pcm")
            assertTrue(abs(fromVideo - (500 + soundAfterPictureMs)) <= 30, "the video's speech starts at $fromVideo ms")
            assertTrue(abs(fromVideo - fromSound) <= 1.0, "speech starts at $fromSound ms in the sound file, $fromVideo ms in the video")

            val finder = PauseFinder(ProcessTools(), ffmpeg, LocalFs())
            for (mode in listOf(ToolsConfig.Silence.FIXED, ToolsConfig.Silence.ADAPTIVE)) {
                fun pauses(input: String, leadMs: Long) = runBlocking {
                    finder.find(File(dir, input).path, dir.path, dir.path, 60_000, ToolsConfig.Silence(mode), -35, 400, leadMs)
                        ?: fail("$mode: no pauses read from $input")
                }.pauses
                val ofVideo = pauses(video, lead)
                val ofSound = pauses("sound.flac", 0)
                assertTrue(ofVideo.size >= 2, "$mode: both pauses between the bursts: $ofVideo")
                assertEquals(ofVideo.size, ofSound.size, "$mode: $ofVideo from the video, $ofSound from the sound file")
                ofVideo.zip(ofSound).forEach { (v, f) ->
                    val frame = 1.0 / 30
                    assertTrue(abs(v.start - f.start) <= frame && abs((v.end ?: 5.0) - (f.end ?: 5.0)) <= frame,
                        "$mode: pause $f from the sound file, $v from the video")
                }
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    /** A TS (named `.mp4`, as phones and recorders save them) whose sound starts 0.278 s after its picture. */
    private fun rewrap(name: String, sound: List<String>, copies: Boolean) {
        val (ffmpeg, ffprobe) = RealFfmpeg.orSkip("SourceSoundFfmpegTest") ?: return
        val dir = RealFfmpeg.tempDir("source-rewrap-$name")
        try {
            val clickAt = (CLICK_MS - 278) / 1000.0
            RealFfmpeg.ok(listOf(ffmpeg, "-hide_banner", "-y", "-nostdin", "-f", "lavfi", "-i", "color=c=black:s=64x36:r=24:d=2",
                "-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p", "pic.mp4"), dir)
            RealFfmpeg.ok(listOf(ffmpeg, "-hide_banner", "-y", "-nostdin", "-f", "lavfi", "-i",
                "aevalsrc='if(between(t,$clickAt,${clickAt + 0.02}),0.9*sin(2*PI*1000*t),0)':s=48000:d=2", "snd.wav"), dir)
            RealFfmpeg.ok(listOf(ffmpeg, "-hide_banner", "-y", "-nostdin", "-i", "pic.mp4", "-itsoffset", "0.278", "-i", "snd.wav",
                "-map", "0:v", "-map", "1:a", "-c:v", "copy") + sound + listOf("-t", "2", "-f", "mpegts", "ts.mp4"), dir)
            fun probe(file: String) = runBlocking {
                when (val r = MediaProbe(ProcessTools(), ffprobe).probe(File(dir, file).path, dir.path)) {
                    is MediaProbe.Result.Ok -> r.info
                    // The whole ffprobe answer, so a failure on another machine says why.
                    is MediaProbe.Result.Failed -> fail("probe $file: ${r.reason}\n" + diagnose(ffprobe, File(dir, file), dir))
                }
            }
            val ts = probe("ts.mp4")
            assertEquals("mpegts", ts.container)
            assertTrue(SourceSound.needsRewrap(ts.container))

            val copied = RealFfmpeg.run(listOf(ffmpeg) + SourceSound.rewrapArgs("ts.mp4", "movie.mkv.tmp", flac = false), dir).first == 0
            assertEquals(copies, copied, "the sound copied as it is")
            if (!copied) RealFfmpeg.ok(listOf(ffmpeg) + SourceSound.rewrapArgs("ts.mp4", "movie.mkv.tmp", flac = true), dir)
            assertTrue(File(dir, "movie.mkv.tmp").renameTo(File(dir, "movie.mkv")))
            val mkv = probe("movie.mkv")
            assertTrue(!SourceSound.needsRewrap(mkv.container), "Matroska: ${mkv.container}")
            assertTrue(abs(mkv.audioLeadMs - 278) <= 30, "the rewrap's lead ${mkv.audioLeadMs} ≈ 278")
            assertTrue(abs(mkv.audioLeadMs - ts.audioLeadMs) <= 2, "the same lead as the TS (${ts.audioLeadMs})")
            val before = File(dir, "before.wav")
            RealFfmpeg.ok(listOf(ffmpeg) + CleanAudio.beforeArgs("movie.mkv", 2_000, "before.wav", mkv.audioLeadMs).map {
                if (it == MediaTaskJob.PART) before.path else it }, dir)
            click(RealFfmpeg.samples(ffmpeg, before, dir), 48_000, CLICK_MS, "the cleaning's Before")
            RealFfmpeg.ok(listOf(ffmpeg) + SpanPcm.args("movie.mkv", "span.pcm", 0, 1_500, SpanPcm.RATE, mkv.audioLeadMs), dir)
            click(s16(File(dir, "span.pcm").readBytes()), SpanPcm.RATE, CLICK_MS, "the transcription PCM")
        } finally {
            dir.deleteRecursively()
        }
    }

    /** Why ffprobe could not read [file] on this machine: its build, its answer and the last lines of its debug log. */
    private fun diagnose(ffprobe: String, file: File, dir: File): String {
        fun tried(label: String, cmd: List<String>, tail: Int = 12) = RealFfmpeg.run(cmd, dir).let { (code, out) ->
            "--- $label: exit $code\n" + out.lines().takeLast(tail).joinToString("\n") }
        return listOf(
            tried("version", listOf(ffprobe, "-hide_banner", "-version"), 3),
            "--- ${file.name}: ${file.length()} bytes",
            tried("the probe", listOf(ffprobe) + MediaProbe.args(file.path)),
            tried("debug", listOf(ffprobe, "-v", "debug", "-hide_banner", file.path), 20),
        ).joinToString("\n")
    }

    private fun check(name: String, soundAfterPictureMs: Long) {
        val (ffmpeg, ffprobe) = RealFfmpeg.orSkip("SourceSoundFfmpegTest") ?: return
        val dir = RealFfmpeg.tempDir("source-sound-$name")
        try {
            val late = soundAfterPictureMs > 0
            // The click at 0.30 s of the picture is at 0.30 − lead in the sound's own time.
            val clickAt = (CLICK_MS - soundAfterPictureMs) / 1000.0
            RealFfmpeg.ok(listOf(ffmpeg, "-hide_banner", "-y", "-nostdin", "-f", "lavfi", "-i", "color=c=black:s=64x36:r=24:d=2",
                "-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p", "pic.mp4"), dir)
            RealFfmpeg.ok(listOf(ffmpeg, "-hide_banner", "-y", "-nostdin", "-f", "lavfi", "-i",
                "aevalsrc='if(between(t,$clickAt,${clickAt + 0.02}),0.9*sin(2*PI*1000*t),0)':s=48000:d=2", "snd.wav"), dir)
            // The later stream's file is moved by the lead when the two are put together (the picture copied as it is).
            val shift = listOf("-itsoffset", RenderCompiler.sec(abs(soundAfterPictureMs)))
            val picture = listOf("-i", "pic.mp4")
            val sound = listOf("-i", "snd.wav")
            RealFfmpeg.ok(listOf(ffmpeg, "-hide_banner", "-y", "-nostdin") + (if (late) picture + shift + sound else shift + picture + sound) +
                listOf("-map", "0:v", "-map", "1:a", "-c:v", "copy", "-c:a", "aac", "-b:a", "128k", "-t", "2", "v.mp4"), dir)
            RealFfmpeg.ok(listOf(ffmpeg, "-hide_banner", "-y", "-nostdin", "-f", "lavfi", "-i", "anullsrc=r=48000:cl=mono", "-t", "2",
                "-c:a", "pcm_s16le", "silence.wav"), dir)

            val info = runBlocking { assertIs<MediaProbe.Result.Ok>(MediaProbe(ProcessTools(), ffprobe).probe(File(dir, "v.mp4").path, dir.path)).info }
            // The encoder's own start (AAC priming) makes the read lead a few ms shorter than the real one.
            assertTrue(abs(info.audioLeadMs - soundAfterPictureMs) <= 30, "the probe's lead ${info.audioLeadMs} ≈ $soundAfterPictureMs")
            val lead = info.audioLeadMs

            fun run(args: List<String>, out: String): File = File(dir, out).also { f ->
                RealFfmpeg.ok(listOf(ffmpeg) + args.map { if (it == MediaTaskJob.PART) f.path else it }, dir)
            }

            val mix = run(DubMixer.audioArgs("v.mp4", "silence.wav", 2_000, DubSound(1.0), true, "128k", lead), "mix.m4a")
            click(RealFfmpeg.samples(ffmpeg, mix, dir), 48_000, CLICK_MS, "the Dub mix")
            val dub = run(DubMixer.pictureArgs("v.mp4", "mix.m4a", 2_000, "mp4", DubPicture(), leadMs = lead), "dub.mp4")
            assertTrue(abs(startMs(ffprobe, dub, "v:0") - startMs(ffprobe, dub, "a:0")) <= 10, "the Dub export's picture and sound start together")
            click(RealFfmpeg.samples(ffmpeg, dub, dir), 48_000, CLICK_MS, "the Dub export")

            val add = run(VideoSound.addArgs("v.mp4", "silence.wav", 2_000, 0, 1.0, false, true, "mp4", "128k", lead), "add.mp4")
            assertTrue(abs(startMs(ffprobe, add, "v:0") - startMs(ffprobe, add, "a:0")) <= 10, "Add on top: the picture and sound start together")
            click(RealFfmpeg.samples(ffmpeg, add, dir), 48_000, CLICK_MS, "Add on top")
            click(RealFfmpeg.samples(ffmpeg, run(VideoSound.soundOnlyArgs("v.mp4", "aac", "m4a", "128k", lead), "only.m4a"), dir), 48_000,
                CLICK_MS, "Save the sound only")
            click(RealFfmpeg.samples(ffmpeg, run(CleanAudio.beforeArgs("v.mp4", 2_000, "before.wav", lead), "before.wav"), dir), 48_000,
                CLICK_MS, "the cleaning's Before")

            for (from in listOf(0L, 100L)) {
                RealFfmpeg.ok(listOf(ffmpeg) + SpanPcm.args("v.mp4", "span.pcm", from, 1_500, SpanPcm.RATE, lead), dir)
                val pcm = File(dir, "span.pcm").readBytes()
                assertEquals((1_500 - from) * SpanPcm.RATE / 1000 * 2, pcm.size.toLong(), "the PCM from $from ms is exactly its length")
                click(s16(pcm), SpanPcm.RATE, CLICK_MS - from, "the transcription PCM from $from ms")
            }
            RealFfmpeg.ok(listOf(ffmpeg) + SceneAudio.args("v.mp4", AudioChunk(listOf(ChunkScene(100, 600, 0), ChunkScene(1_000, 1_500, 500))),
                "scenes.m4a", lead), dir)
            click(RealFfmpeg.samples(ffmpeg, File(dir, "scenes.m4a"), dir), 48_000, CLICK_MS - 100, "the scene sound")

            // Sound in package: the FLAC read with lead 0 hears the click where the video read with its lead does.
            RealFfmpeg.ok(listOf(ffmpeg) + SourceSound.packageArgs("v.mp4", "sound.flac", lead), dir)
            for (from in listOf(0L, 100L)) {
                RealFfmpeg.ok(listOf(ffmpeg) + SpanPcm.args("v.mp4", "video.pcm", from, 1_500, SpanPcm.RATE, lead), dir)
                RealFfmpeg.ok(listOf(ffmpeg) + SpanPcm.args("sound.flac", "sound.pcm", from, 1_500, SpanPcm.RATE), dir)
                val video = click(s16(File(dir, "video.pcm").readBytes()), SpanPcm.RATE, CLICK_MS - from, "the video's PCM from $from ms")
                val sound = click(s16(File(dir, "sound.pcm").readBytes()), SpanPcm.RATE, CLICK_MS - from, "the package sound's PCM from $from ms")
                assertTrue(abs(video - sound) <= 1.0, "the package sound's click at $sound ms, the video's at $video ms")
            }
            // Pauses: the levels and silencedetect put the click at the same time from the video (its lead) and the sound file.
            RealFfmpeg.ok(listOf(ffmpeg) + AudioMeasure.pcmArgs("v.mp4", "levels.pcm", 0, 2, PauseFinder.RATE, lead), dir)
            click(s16(File(dir, "levels.pcm").readBytes()), PauseFinder.RATE, CLICK_MS, "the pause levels")
            RealFfmpeg.ok(listOf(ffmpeg) + AudioMeasure.pcmArgs("sound.flac", "levels.pcm", 0, 2, PauseFinder.RATE), dir)
            click(s16(File(dir, "levels.pcm").readBytes()), PauseFinder.RATE, CLICK_MS, "the package sound's pause levels")
            fun silenceEndMs(args: List<String>): Double {
                val (code, log) = RealFfmpeg.run(listOf(ffmpeg) + args, dir)
                assertEquals(0, code, log)
                return (AudioFilters.parseSilences(log).first().end ?: fail("no pause end: $log")) * 1000
            }
            val fromVideo = silenceEndMs(AudioFilters.silenceDetectArgs("v.mp4", 100, -35, lead))
            val fromSound = silenceEndMs(AudioFilters.silenceDetectArgs("sound.flac", 100, -35))
            assertTrue(abs(fromVideo - CLICK_MS) <= 10, "the video's pause ends at $fromVideo ms")
            assertTrue(abs(fromVideo - fromSound) <= 1000.0 / 24, "the pause ends at $fromSound ms from the sound file, $fromVideo ms from the video")
        } finally {
            dir.deleteRecursively()
        }
    }

    /** The click (the first sample above half scale) is at [wantMs] ±10 ms of [samples] at [rate] Hz; its ms. */
    private fun click(samples: FloatArray, rate: Int, wantMs: Long, what: String): Double {
        val i = samples.indexOfFirst { abs(it) > 0.5f }
        if (i < 0) fail("$what: no click")
        val ms = i * 1000.0 / rate
        assertTrue(abs(ms - wantMs) <= 10, "$what: the click at ${"%.1f".format(ms)} ms, not $wantMs ms")
        return ms
    }

    private fun s16(bytes: ByteArray): FloatArray {
        val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        return FloatArray(b.remaining()) { b.get() / 32768f }
    }

    private fun startMs(ffprobe: String, file: File, stream: String): Double =
        RealFfmpeg.run(listOf(ffprobe, "-v", "error", "-select_streams", stream, "-show_entries", "stream=start_time", "-of", "csv=p=0", file.path))
            .second.trim().toDouble() * 1000

    private companion object {
        const val CLICK_MS = 300L
    }
}
