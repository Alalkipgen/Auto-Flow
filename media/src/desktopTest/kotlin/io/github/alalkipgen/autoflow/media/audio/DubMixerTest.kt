package io.github.alalkipgen.autoflow.media.audio

import io.github.alalkipgen.autoflow.core.dubbing.DubSpan
import io.github.alalkipgen.autoflow.core.recap.WatermarkAnchor
import io.github.alalkipgen.autoflow.media.render.BurnLength
import io.github.alalkipgen.autoflow.media.render.BurnLook
import io.github.alalkipgen.autoflow.media.render.DubMark
import io.github.alalkipgen.autoflow.media.render.DubPicture
import io.github.alalkipgen.autoflow.media.render.BurnSize
import io.github.alalkipgen.autoflow.media.render.FontInfo
import io.github.alalkipgen.autoflow.media.render.MediaTaskJob
import io.github.alalkipgen.autoflow.media.render.RealFfmpeg
import io.github.alalkipgen.autoflow.media.render.SubtitleBurn
import io.github.alalkipgen.autoflow.core.recap.SrtCue
import java.io.File
import kotlin.math.abs
import kotlin.test.*

/** The dub mix — cues on time, never overlapping, Lower / Mute, the picture copied. */
class DubMixerTest {
    private val cues = listOf(
        DubCue("takes/a.wav", 500, 150, 1_400),
        DubCue("takes/b.wav", 2_000, 150, 1_400),
        DubCue("takes/c.wav", 3_500, 150, 2_500, speed = 1.2),
    )

    /** A cue whose times or gain are not usable never writes `0.-500` or `volume=NaNdB` into the graph. */
    @Test fun aCueBelowZeroOrWithoutAGainNumberStaysValid() {
        val chain = DubMixer.chain(1, DubCue("a.wav", atMs = -200, leadMs = -500, maxMs = -1, gainDb = Double.NaN), "c1")
        assertTrue("atrim=start=0.000" in chain && "atrim=duration=0.001" in chain && "adelay=0:all=1" in chain, chain)
        assertFalse("NaN" in chain || ".-" in chain, chain)
    }

    @Test fun argumentsAndNames() {
        assertEquals("[0:a]aformat=sample_rates=48000:channel_layouts=stereo,atrim=start=0.150,asetpts=PTS-STARTPTS,atrim=duration=1.400," +
            "adelay=500:all=1[c0]", DubMixer.chain(0, cues[0], "c0"))
        assertTrue(",atempo=1.2,atrim=duration=2.500,adelay=3500:all=1[c2]" in DubMixer.chain(2, cues[2], "c2"), "atempo only above 1.0")
        val plan = DubMixer.voicePlan(cues, 6_000, group = 2)
        val window = plan.windows.single()
        assertEquals(0L to 6_000L, window.startMs to window.endMs, "a short video is one window")
        assertEquals(listOf(2, 1), window.stems.map { s -> s.args.count { it == "-i" } }, "stems of two cues")
        assertEquals(listOf(DubMixer.STEM, DubMixer.STEM, DubMixer.VOICE), plan.tasks.map { it.kind })
        assertEquals(window.stems.map { it.output }, window.voice.args.filterIndexed { i, _ -> i > 0 && window.voice.args[i - 1] == "-i" })
        assertEquals(plan, DubMixer.voicePlan(cues, 6_000, group = 2), "the same lines, the same files (Resume reuses them)")
        val moved = DubMixer.voicePlan(cues.take(2) + cues[2].copy(atMs = 3_600), 6_000, group = 2).windows.single()
        assertEquals(window.stems[0].output, moved.stems[0].output, "an unchanged stem keeps its file")
        assertNotEquals(window.stems[1].output, moved.stems[1].output)
        assertNotEquals(window.voice.output, moved.voice.output)
        assertTrue(plan.tasks.all { it.output.startsWith(DubMixer.PARTS_DIR + "/") && it.args.last() == MediaTaskJob.PART && it.durationMs == 6_000L })
        assertEquals("ffconcat version 1.0\nfile '${window.voice.output.substringAfterLast('/')}'\n", plan.listText)
        assertTrue(plan.list.startsWith(DubMixer.PARTS_DIR + "/voice-") && plan.list.endsWith(".ffconcat"), plan.list)
        assertEquals(plan.tasks.map { it.output }.toSet() + plan.list, plan.files)
        val windowed = DubMixer.exportArgs("source/v.mp4", plan.list, 6_000, 0.15, hasSound = true, outExt = "mp4", bitrate = "192k")
        assertEquals(listOf("-i", "source/v.mp4", "-f", "concat", "-i", plan.list, "-filter_complex"),
            windowed.subList(windowed.indexOf("-i"), windowed.indexOf("-filter_complex") + 1), "the windows are read through the concat demuxer")
        assertEquals(listOf("-f", "concat", "-i", plan.list, "-c:a", "pcm_s16le", "-rf64", "auto", "-f", "wav", MediaTaskJob.PART),
            DubMixer.wavArgs(plan.list).drop(3), "Keep .wav: the windows in one file, RF64 past 4 GiB")

        val copy = DubMixer.exportArgs("source/v.mp4", "v.wav", 6_000, 0.15, hasSound = true, outExt = "mp4", bitrate = "192k")
        assertEquals(listOf("-map", "0:v:0", "-c:v", "copy"), copy.subList(copy.indexOf("-filter_complex") + 2, copy.indexOf("-filter_complex") + 6))
        assertTrue("[0:a]aformat=sample_rates=48000:channel_layouts=stereo,volume=0.15[orig]" in copy[copy.indexOf("-filter_complex") + 1])
        val mute = DubMixer.exportArgs("source/v.mp4", "v.wav", 6_000, 0.0, hasSound = true, outExt = "mp4", bitrate = "192k")
        assertEquals("[1:a]aformat=sample_rates=48000:channel_layouts=stereo[aout]", mute[mute.indexOf("-filter_complex") + 1], "Mute = only the voice")
        assertEquals(listOf("-f", "matroska", MediaTaskJob.PART),
            DubMixer.exportArgs("v.mkv", "v.wav", 6_000, 0.15, true, "mkv", "192k").takeLast(3))
        val burn = DubMixer.exportArgs("v.mkv", "v.wav", 6_000, 0.15, true, "mkv", "192k", ass = "a.ass", fontsDir = "fonts")
        assertTrue(burn[burn.indexOf("-filter_complex") + 1].startsWith("[0:v]ass=filename=a.ass:fontsdir=fonts[vout];"))
        assertTrue("libx264" in burn && "copy" !in burn)
        assertEquals(listOf("-f", "mp4", MediaTaskJob.PART), burn.takeLast(3), "a burned export is always mp4")
    }

    private fun graph(args: List<String>) = args[args.indexOf("-filter_complex") + 1]
    private val fmt = "aformat=sample_rates=48000:channel_layouts=stereo"

    @Test fun theSoundDucksAndAddsMusicOnlyWhenAsked() {
        // No ducking, no music = the command of before
        assertEquals(DubMixer.exportArgs("v.mp4", "v.wav", 6_000, 0.15, true, "mp4", "192k", DubPicture()),
            DubMixer.exportArgs("v.mp4", "v.wav", 6_000, DubSound(0.15), true, "mp4", "192k", DubPicture()))
        val spans = listOf(DubSpan(1_000, 2_000), DubSpan(200, 900))
        assertEquals("1-0.85*min(1,if(lt(t,0.700),clip(min((t+0.100)/0.300,(1.200-t)/0.300),0,1)," +
            "clip(min((t+0.100)/0.300,(1.200-t)/0.300),0,1)+clip(min((t-0.700)/0.300,(2.300-t)/0.300),0,1)))",
            DubMixer.envelope(spans, 0.15, 1.0, 300), "a line near 0 starts its fade before the video; where ramps touch both add up")
        assertEquals("1-0.85*min(1,if(lt(t,4.700),if(lt(t,2.700),clip(min((t-0.700)/0.300,(2.300-t)/0.300),0,1)," +
            "clip(min((t-2.700)/0.300,(4.300-t)/0.300),0,1)),clip(min((t-4.700)/0.300,(6.300-t)/0.300),0,1)))",
            DubMixer.envelope(listOf(DubSpan(5_000, 6_000), DubSpan(1_000, 2_000), DubSpan(3_000, 4_000)), 0.15, 1.0, 300),
            "spans apart are picked by time, not all added up")
        assertEquals("0.4", DubMixer.envelope(emptyList(), 0.1, 0.4, 300))

        val ducked = DubMixer.exportArgs("v.mp4", "v.wav", 6_000, DubSound(0.15, 1.0, spans.take(1), 300), true, "mp4", "192k", DubPicture())
        assertEquals("[0:a]$fmt,volume='1-0.85*min(1,clip(min((t-0.700)/0.300,(2.300-t)/0.300),0,1))':eval=frame[orig];[1:a]$fmt[dub];" +
            "[orig][dub]amix=inputs=2:duration=longest:normalize=0[aout]", graph(ducked))
        assertEquals(listOf("-map", "0:v:0", "-c:v", "copy"), ducked.subList(ducked.indexOf("-filter_complex") + 2, ducked.indexOf("-filter_complex") + 6))

        val bgm = DubBgm("library/music-0123456789ab.mp3", 0.18, 0.063)
        val music = DubMixer.exportArgs("v.mp4", "v.wav", 6_000, DubSound(0.15, spans = spans.take(1), music = bgm), true, "mp4", "192k", DubPicture())
        assertEquals(listOf("-i", "v.mp4", "-i", "v.wav", "-stream_loop", "-1", "-i", bgm.file, "-filter_complex"),
            music.subList(music.indexOf("-i"), music.indexOf("-filter_complex") + 1), "the music loops by the demuxer, as input 2")
        assertEquals("[0:a]$fmt,volume=0.15[orig];[1:a]$fmt[dub];[2:a]$fmt,atrim=duration=6.000,asetpts=PTS-STARTPTS," +
            "volume='0.18-0.117*min(1,clip(min((t-0.700)/0.300,(2.300-t)/0.300),0,1))':eval=frame,afade=t=in:st=0:d=1.500,afade=t=out:st=4.500:d=1.500[bgm];" +
            "[orig][dub][bgm]amix=inputs=3:duration=longest:normalize=0[aout]", graph(music))

        // with a watermark the music is input 3; Mute or a silent video leaves the voice and the music
        val mark = DubPicture(mark = DubMark("library/w.png", 64, WatermarkAnchor.BOTTOM_RIGHT))
        val both = DubMixer.exportArgs("v.mp4", "v.wav", 6_000, DubSound(0.0, music = DubBgm("m.m4a", 0.3)), true, "mp4", "192k", mark)
        assertEquals(listOf("-i", "v.mp4", "-i", "v.wav", "-i", "library/w.png", "-stream_loop", "-1", "-i", "m.m4a"),
            both.subList(both.indexOf("-i"), both.indexOf("-filter_complex")))
        assertTrue(graph(both).endsWith("[1:a]$fmt[dub];[3:a]$fmt,atrim=duration=6.000,asetpts=PTS-STARTPTS,volume=0.3," +
            "afade=t=in:st=0:d=1.500,afade=t=out:st=4.500:d=1.500[bgm];[dub][bgm]amix=inputs=2:duration=longest:normalize=0[aout]"), graph(both))
        assertTrue(graph(DubMixer.exportArgs("v.mp4", "v.wav", 6_000, DubSound(0.15, 1.0, spans, 300, DubBgm("m.m4a", 0.3)), false, "mp4", "192k", DubPicture()))
            .startsWith("[1:a]$fmt[dub];[2:a]"), "no sound in the video: no [0:a]")
        assertTrue("afade" !in graph(DubMixer.exportArgs("v.mp4", "v.wav", 0, DubSound(0.0, music = DubBgm("m.m4a", 0.3)), true, "mp4", "192k", DubPicture())))
    }

    /** A saved volume that is not a number (a damaged project) plays at 1, never `volume=NaN`. */
    @Test fun aVolumeThatIsNotANumberPlaysAsItIs() {
        val g = graph(DubMixer.exportArgs("v.mp4", "v.wav", 6_000, DubSound(Double.NaN, Double.POSITIVE_INFINITY, listOf(DubSpan(1_000, 2_000)), 300,
            DubBgm("m.m4a", Double.NaN, Double.NaN)), true, "mp4", "192k", DubPicture()))
        assertTrue("NaN" !in g && "Infinity" !in g, g)
    }

    /** Remove the original voices — the original's sound read from the separated music & effects. */
    @Test fun theOriginalCanBeTheSeparatedMusicAndEffects() {
        val mark = DubPicture(mark = DubMark("library/w.png", 64, WatermarkAnchor.BOTTOM_RIGHT))
        val sound = DubSound(1.0, music = DubBgm("m.m4a", 0.3), originalFile = "exports/voice-removal/k-music.m4a")
        val args = DubMixer.exportArgs("v.mp4", "v.wav", 6_000, sound, true, "mp4", "192k", mark)
        assertEquals(listOf("-i", "v.mp4", "-i", "v.wav", "-i", "library/w.png", "-i", "exports/voice-removal/k-music.m4a", "-stream_loop", "-1", "-i", "m.m4a"),
            args.subList(args.indexOf("-i"), args.indexOf("-filter_complex")), "after the watermark, before the music")
        val g = graph(args)
        assertTrue(g.contains("[3:a]$fmt,atrim=duration=6.000,asetpts=PTS-STARTPTS,volume=1[orig];[1:a]$fmt[dub];[4:a]$fmt,"), g)
        assertTrue("[0:a]" !in g, "not the video's own sound")
        val plain = DubMixer.exportArgs("v.mp4", "v.wav", 6_000, DubSound(1.0, originalFile = "o.m4a"), false, "mp4", "192k", DubPicture())
        assertEquals("[2:a]$fmt,atrim=duration=6.000,asetpts=PTS-STARTPTS,volume=1[orig];[1:a]$fmt[dub];[orig][dub]amix=inputs=2:duration=longest:normalize=0[aout]",
            graph(plain), "its own file plays even when the probe found no sound in the video")
    }

    @Test fun realFfmpegPlaysTheSeparatedMusicInsteadOfTheVideosSound() {
        val (ffmpeg, ffprobe) = RealFfmpeg.orSkip("DubMixerTest") ?: return
        val dir = RealFfmpeg.tempDir("dub-remove")
        try {
            File(dir, "source").mkdirs(); File(dir, "exports").mkdirs()
            RealFfmpeg.ok(listOf(ffmpeg, "-hide_banner", "-y", "-nostdin", "-f", "lavfi", "-i", "testsrc2=s=320x180:r=25:d=4", "-f", "lavfi",
                "-i", "sine=f=300:d=4", "-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p", "-c:a", "aac", "-shortest", "source/v.mp4"), dir)
            RealFfmpeg.ok(listOf(ffmpeg, "-hide_banner", "-y", "-nostdin", "-f", "lavfi", "-i", "anullsrc=r=48000:cl=stereo", "-t", "4", "-c:a", "pcm_s16le", "voice.wav"), dir)
            RealFfmpeg.ok(listOf(ffmpeg, "-hide_banner", "-y", "-nostdin", "-f", "lavfi", "-i", "sine=f=700:d=4", "-c:a", "aac", "exports/music.m4a"), dir)
            val out = File(dir, "exports/dub.mp4")
            val args = DubMixer.exportArgs("source/v.mp4", "voice.wav", 4_000, DubSound(1.0, originalFile = "exports/music.m4a"), true, "mp4", "192k", DubPicture())
            RealFfmpeg.ok(listOf(ffmpeg) + args.map { if (it == MediaTaskJob.PART) out.path else it }, dir)
            assertTrue(abs(RealFfmpeg.durationMs(ffprobe, out) - 4_000) <= 100)
            val heard = RealFfmpeg.samples(ffmpeg, out, dir)
            assertTrue(abs(RealFfmpeg.hz(heard, 1_000, 3_000) - 700) < 40, "the separated music, not the video's 300 Hz")
            val ref = RealFfmpeg.rms(RealFfmpeg.samples(ffmpeg, File(dir, "exports/music.m4a"), dir), 1_000, 3_000)
            assertTrue(abs(RealFfmpeg.rms(heard, 1_000, 3_000) / ref - 1.0) <= 0.05, "at full volume")
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun realFfmpegDucksTheOriginalAndLoopsTheMusicUnderTheVoice() {
        val (ffmpeg, ffprobe) = RealFfmpeg.orSkip("DubMixerTest") ?: return
        val dir = RealFfmpeg.tempDir("dub-duck")
        try {
            File(dir, "source").mkdirs(); File(dir, "library").mkdirs()
            RealFfmpeg.ok(listOf(ffmpeg, "-hide_banner", "-y", "-nostdin", "-f", "lavfi", "-i", "testsrc2=s=320x180:r=25:d=10", "-f", "lavfi",
                "-i", "sine=f=300:d=10", "-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p", "-c:a", "aac", "-shortest", "source/v.mp4"), dir)
            // a silent voice track, so what is heard is only the original or the music
            RealFfmpeg.ok(listOf(ffmpeg, "-hide_banner", "-y", "-nostdin", "-f", "lavfi", "-i", "anullsrc=r=48000:cl=stereo", "-t", "10", "-c:a", "pcm_s16le", "voice.wav"), dir)
            // 2 s of music: it must loop to the video's end
            RealFfmpeg.ok(listOf(ffmpeg, "-hide_banner", "-y", "-nostdin", "-f", "lavfi", "-i", "sine=f=500:d=2", "-c:a", "aac", "library/music-0123456789ab.m4a"), dir)
            RealFfmpeg.ok(listOf(ffmpeg, "-hide_banner", "-y", "-nostdin", "-f", "lavfi", "-i", "color=c=red:s=32x32", "-frames:v", "1", "library/w.png"), dir)
            fun export(name: String, sound: DubSound, picture: DubPicture = DubPicture()): FloatArray {
                val out = File(dir, "exports/$name.mp4").also { it.parentFile.mkdirs() }
                val args = DubMixer.exportArgs("source/v.mp4", "voice.wav", 10_000, sound, true, "mp4", "192k", picture, x264Preset = "ultrafast")
                RealFfmpeg.ok(listOf(ffmpeg) + args.map { if (it == MediaTaskJob.PART) out.path else it }, dir)
                assertTrue(abs(RealFfmpeg.durationMs(ffprobe, out) - 10_000) <= 100, name)
                return RealFfmpeg.samples(ffmpeg, out, dir)
            }
            val spans = listOf(DubSpan(3_000, 4_000), DubSpan(6_000, 7_000))
            val source = RealFfmpeg.samples(ffmpeg, File(dir, "source/v.mp4"), dir)
            val full = RealFfmpeg.rms(source, 2_000, 2_800)
            val orig = export("duck", DubSound(0.15, 1.0, spans, 100))
            assertTrue(abs(RealFfmpeg.rms(orig, 2_000, 2_800) / full - 1.0) <= 0.05, "between lines the original is back up")
            assertTrue(abs(RealFfmpeg.rms(orig, 3_200, 3_800) / full - 0.15) <= 0.03, "under the voice it is at 15 %")
            assertTrue(abs(RealFfmpeg.rms(orig, 6_200, 6_800) / full - 0.15) <= 0.03)
            assertTrue(abs(RealFfmpeg.rms(orig, 4_300, 5_700) / full - 1.0) <= 0.05)

            val ref = RealFfmpeg.rms(RealFfmpeg.samples(ffmpeg, File(dir, "library/music-0123456789ab.m4a"), dir), 200, 1_800)
            val mark = DubPicture(mark = DubMark("library/w.png", 32, WatermarkAnchor.BOTTOM_RIGHT))
            val music = export("music", DubSound(0.0, spans = spans, rampMs = 100, music = DubBgm("library/music-0123456789ab.m4a", 0.5, 0.5 * 0.35)), mark)
            assertTrue(abs(RealFfmpeg.rms(music, 2_000, 2_800) / ref - 0.5) <= 0.05, "the music at its volume: ${RealFfmpeg.rms(music, 2_000, 2_800) / ref}")
            assertTrue(abs(RealFfmpeg.rms(music, 3_200, 3_800) / ref - 0.175) <= 0.03, "lower under the voice")
            assertTrue(abs(RealFfmpeg.rms(music, 4_300, 5_700) / ref - 0.5) <= 0.05, "looped past its 2 s, back up between lines")
            assertTrue(abs(RealFfmpeg.hz(music, 4_300, 5_700) - 500) < 40, "Mute: only the music between lines")
            assertTrue(RealFfmpeg.rms(music, 0, 100) < RealFfmpeg.rms(music, 2_000, 2_100) / 4, "it fades in")
            assertTrue(RealFfmpeg.rms(music, 9_900, 10_000) < RealFfmpeg.rms(music, 2_000, 2_100) / 4, "and out")
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun realFfmpegPutsEveryCueOnItsLineAndLowersOrMutesTheOriginal() {
        val (ffmpeg, ffprobe) = RealFfmpeg.orSkip("DubMixerTest") ?: return
        val dir = RealFfmpeg.tempDir("dub-mix")
        try {
            File(dir, "source").mkdirs(); File(dir, "takes").mkdirs()
            RealFfmpeg.ok(listOf(ffmpeg, "-hide_banner", "-y", "-nostdin", "-f", "lavfi", "-i", "testsrc2=s=320x180:r=25:d=6", "-f", "lavfi",
                "-i", "sine=f=300:d=6", "-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p", "-c:a", "aac", "-shortest", "source/v.mp4"), dir)
            // each take: 150 ms of silence, 700 ms of an 800 Hz voice, 900 ms of silence (24 kHz mono, as TTS gives)
            for (n in listOf("a", "b", "c")) RealFfmpeg.ok(listOf(ffmpeg, "-hide_banner", "-y", "-nostdin", "-f", "lavfi", "-i",
                "sine=f=800:d=0.7:sample_rate=24000", "-af", "adelay=150:all=1,apad=pad_dur=0.9", "-ac", "1", "-c:a", "pcm_s16le", "takes/$n.wav"), dir)
            fun run(task: MediaTaskJob): File {
                val out = File(dir, task.output).also { it.parentFile.mkdirs() }
                if (!out.exists()) RealFfmpeg.ok(listOf(ffmpeg) + task.args.map { if (it == MediaTaskJob.PART) out.path else it }, dir)
                return out
            }
            val plan = DubMixer.voicePlan(cues.map { it.copy(speed = 1.0) }, 6_000, group = 2)
            val voice = plan.tasks.map(::run).last()
            File(dir, plan.list).writeText(plan.listText)
            assertTrue(abs(RealFfmpeg.durationMs(ffprobe, voice) - 6_000) <= 40, "the voice track is the video's length")
            val log = RealFfmpeg.run(listOf(ffmpeg, "-hide_banner", "-nostdin", "-i", voice.path, "-af", "silencedetect=n=-40dB:d=0.1", "-f", "null", "-")).second
            val silences = AudioFilters.parseSilences(log)
            val onsets = silences.mapNotNull { it.end }.map { (it * 1000).toLong() }.filter { it < 5_900 }
            assertEquals(cues.size, onsets.size, "one sound per cue, none merged: $silences")
            onsets.zip(cues).forEach { (got, c) -> assertTrue(abs(got - c.atMs) <= 40, "cue at ${c.atMs} ms started at $got ms") }
            val ends = silences.drop(1).map { (it.start * 1000).toLong() }
            ends.zip(cues).forEach { (end, c) -> assertTrue(end <= c.atMs + c.maxMs, "the cue at ${c.atMs} ends by its slot (${c.atMs + c.maxMs}), ended $end") }

            fun picture(f: File) = RealFfmpeg.run(listOf(ffmpeg, "-hide_banner", "-nostdin", "-i", f.path, "-map", "0:v:0", "-c", "copy", "-f", "md5", "-"))
                .second.lines().first { it.startsWith("MD5=") }
            val source = RealFfmpeg.samples(ffmpeg, File(dir, "source/v.mp4"), dir)
            val quiet = RealFfmpeg.rms(source, 1_300, 1_900) // between two lines: only the original plays
            for ((name, volume) in listOf("lower" to 0.15, "mute" to 0.0)) {
                val out = run(MediaTaskJob(DubMixer.EXPORT, DubMixer.exportArgs("source/v.mp4", plan.list, 6_000, volume, true, "mp4", "192k"),
                    "exports/$name.mp4", 6_000))
                assertEquals(picture(File(dir, "source/v.mp4")), picture(out), "$name: the picture is copied")
                assertTrue(abs(RealFfmpeg.durationMs(ffprobe, out) - 6_000) <= 100, name)
                val s = RealFfmpeg.samples(ffmpeg, out, dir)
                val gap = RealFfmpeg.rms(s, 1_300, 1_900)
                if (volume > 0) assertTrue(abs(gap / quiet - 0.15) <= 0.03, "Lower keeps the original at 15 %: ${gap / quiet}")
                else assertTrue(gap < 0.002, "Mute removes the original: $gap")
                assertTrue(RealFfmpeg.rms(s, 600, 1_100) > 0.05, "$name: the dub voice plays on its line")
                if (volume == 0.0) assertTrue(abs(RealFfmpeg.hz(s, 600, 1_100) - 800) < 60, "mute: only the take is heard")
            }

            val font = RealFfmpeg.anyFont() ?: error("no TrueType font for the burned text")
            val info = FontInfo.parse(font.readBytes())!!
            File(dir, "fonts").mkdirs(); font.copyTo(File(dir, "fonts/${font.name}"))
            File(dir, "a.ass").writeText(SubtitleBurn.ass(listOf(SrtCue(500, 1_500, "One")), 320, 180, info.family, BurnLook.BOXED, BurnSize.LARGE, BurnLength.LONG, info.assScale))
            val burned = run(MediaTaskJob(DubMixer.EXPORT, DubMixer.exportArgs("source/v.mp4", plan.list, 6_000, 0.15, true, "mp4", "192k",
                ass = "a.ass", fontsDir = "fonts", x264Preset = "ultrafast"), "exports/burned.mp4", 6_000))
            val streams = RealFfmpeg.run(listOf(ffprobe, "-v", "error", "-show_entries", "stream=codec_name,codec_type,width,height", "-of", "csv=p=0", burned.path)).second
            assertTrue(streams.lines().any { it.startsWith("h264,video,320,180") } && streams.lines().any { it.startsWith("aac,audio") }, streams)
            assertNotEquals(picture(File(dir, "source/v.mp4")), picture(burned), "burning re-encodes the picture")
            assertTrue(abs(RealFfmpeg.durationMs(ffprobe, burned) - 6_000) <= 100)
        } finally {
            dir.deleteRecursively()
        }
    }
}
