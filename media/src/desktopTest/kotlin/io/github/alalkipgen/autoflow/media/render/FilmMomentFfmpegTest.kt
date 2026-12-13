package io.github.alalkipgen.autoflow.media.render

import io.github.alalkipgen.autoflow.core.model.Ratio
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/**
 * Film moments with a real ffmpeg, measured on the output (no listening): the film's own sound within 1 dB of the
 * source with loudness off, with the movie's voices removed or not; the music at least 6 dB lower over a film moment;
 * the first and last 20 ms of a film clip follow its fade (no step at the cut); the narrated clips the same as without
 * a film moment. The numbers are printed (`FILM …`) so a run records them.
 *
 * The movie: 10 s with a 200 Hz tone (the film's sound). Clips: 0–4 s narrated, 4–7 s the film moment, 7–10 s
 * narrated, so output time is source time. The voice: 1 kHz from 0.2 s for 1 s. The music: 300 Hz.
 */
class FilmMomentFfmpegTest {
    private fun movie(ffmpeg: String, dir: File) {
        File(dir, "source").mkdirs()
        RealFfmpeg.ok(listOf(ffmpeg, "-hide_banner", "-y", "-nostdin", "-f", "lavfi", "-i", "testsrc2=s=320x180:r=12:d=10",
            "-f", "lavfi", "-i", "sine=f=200:sample_rate=48000:d=10", "-c:v", "libx264", "-pix_fmt", "yuv420p", "-c:a", "aac", "-shortest", "source/movie.mp4"), dir)
    }

    private fun wav(ffmpeg: String, dir: File, name: String, expr: String, seconds: Int) =
        RealFfmpeg.ok(listOf(ffmpeg, "-hide_banner", "-y", "-nostdin", "-f", "lavfi", "-i", "aevalsrc='$expr':s=48000:d=$seconds", "-ac", "1", name), dir)

    /** Amplitude of the [hz] tone in [fromMs, toMs) (one DFT bin). */
    private fun tone(s: FloatArray, fromMs: Long, toMs: Long, hz: Double): Double {
        val a = (fromMs * 48).toInt(); val b = (toMs * 48).toInt().coerceAtMost(s.size)
        var re = 0.0; var im = 0.0
        for (i in a until b) { val w = 2 * PI * hz * i / 48_000.0; re += s[i] * cos(w); im += s[i] * sin(w) }
        return 2 * sqrt(re * re + im * im) / (b - a)
    }

    private fun db(x: Double, ref: Double) = 20 * log10(x / ref)

    private fun clips(film: Boolean) = listOf(
        Clip(null, trimInMs = 0, trimOutMs = 4_000, source = "source/movie.mp4"),
        Clip(null, trimInMs = 4_000, trimOutMs = 7_000, source = "source/movie.mp4", film = film),
        Clip(null, trimInMs = 7_000, trimOutMs = 10_000, source = "source/movie.mp4"),
    )

    private fun render(ffmpeg: String, ffprobe: String, dir: File, name: String, film: Boolean, track: VoiceTrack): FloatArray {
        val graph = RenderGraph(clips = clips(film), output = Output(Ratio.R16_9, 320, 180, 12, Quality.PREVIEW, "audio"), voice = track)
        val state = runBlocking { RealFfmpeg.runner(ffmpeg, ffprobe).run(RenderJob(title = name, graph = graph, workDir = dir.path,
            files = emptyMap(), fontsDir = "fonts", outputName = "exports/$name")) }
        assertIs<RenderState.Done>(state, state.toString())
        val mp4 = File(dir, "exports/$name.mp4")
        assertTrue(abs(RealFfmpeg.durationMs(ffprobe, mp4) - 10_000) <= 100)
        return RealFfmpeg.samples(ffmpeg, mp4, dir)
    }

    @Test fun theFilmsSoundPlaysAsItIsAndTheMusicGoesDownUnderIt() {
        val (ffmpeg, ffprobe) = RealFfmpeg.orSkip("FilmMomentFfmpegTest") ?: return
        val dir = RealFfmpeg.tempDir("film")
        try {
            movie(ffmpeg, dir)
            wav(ffmpeg, dir, "voice.wav", "0.25*sin(2*PI*1000*t)", 1)
            wav(ffmpeg, dir, "music.wav", "0.2*sin(2*PI*300*t)", 2)
            // The movie's music & effects without its voices: 500 Hz (what "Remove the movie's voices" plays).
            wav(ffmpeg, dir, "mne.wav", "0.2*sin(2*PI*500*t)", 10)
            val source = RealFfmpeg.samples(ffmpeg, File(dir, "source/movie.mp4"), dir)
            val src = tone(source, 4_300, 6_700, 200.0)
            for (removeVoices in listOf(false, true)) {
                val track = VoiceTrack(listOf(VoiceCue("voice.wav", 200)), clipsVolume = 0.3, music = MusicBed("music.wav", 0.5, duck = true),
                    clipsSound = if (removeVoices) "mne.wav" else null)
                val tag = if (removeVoices) "removed" else "kept"
                val s = render(ffmpeg, ffprobe, dir, "film-$tag", film = true, track)
                val plain = render(ffmpeg, ffprobe, dir, "plain-$tag", film = false, track)
                val film = tone(s, 4_300, 6_700, 200.0)
                val filmBed = tone(s, 4_300, 6_700, 500.0)
                val musicIn = tone(s, 4_300, 6_700, 300.0)
                val musicOut = (tone(s, 2_200, 3_600, 300.0) + tone(s, 7_400, 8_400, 300.0)) / 2
                println("FILM $tag: 200 Hz source ${"%.4f".format(src)} / film moment ${"%.4f".format(film)} (${"%.2f".format(db(film, src))} dB); " +
                    "500 Hz in it ${"%.4f".format(filmBed)}; music outside ${"%.4f".format(musicOut)} / over it ${"%.4f".format(musicIn)} " +
                    "(${"%.1f".format(db(musicIn, musicOut))} dB)")
                assertTrue(abs(db(film, src)) <= 1.0, "$tag: the film moment's sound ${db(film, src)} dB from the source")
                assertTrue(filmBed < 0.005, "$tag: the film moment plays the movie's own track, not the music & effects: 500 Hz $filmBed")
                assertTrue(db(musicIn, musicOut) <= -6.0, "$tag: the music over the film moment only ${db(musicIn, musicOut)} dB lower")
                // Narrated clips: the same as without the film moment (the clip sound, the voice, the music).
                for ((from, to) in listOf(2_200L to 3_600L, 7_400L to 8_400L)) for (hz in listOf(200.0, 300.0, 500.0)) {
                    val with = tone(s, from, to, hz); val without = tone(plain, from, to, hz)
                    assertTrue(abs(with - without) <= maxOf(0.002, without * 0.06), "$tag: $hz Hz at $from–$to ms: $with with the film moment, $without without")
                }
                val voice = tone(s, 300, 1_100, 1_000.0); val voicePlain = tone(plain, 300, 1_100, 1_000.0)
                assertTrue(abs(voice - voicePlain) <= voicePlain * 0.06, "$tag: the voice $voice / $voicePlain")
                // The narrated clips' sound: the movie's at 0.3, or the music & effects at 0.3 with the voices removed.
                val narrated = tone(s, 2_200, 3_600, if (removeVoices) 500.0 else 200.0)
                val expected = (if (removeVoices) 0.2 else src) * 0.3
                assertTrue(abs(db(narrated, expected)) <= 1.0, "$tag: the narrated clips' sound $narrated, expected $expected")
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun aFilmClipFadesInAndOutWithNoStepAtTheCut() {
        val (ffmpeg, ffprobe) = RealFfmpeg.orSkip("FilmMomentFfmpegTest") ?: return
        val dir = RealFfmpeg.tempDir("film-edges")
        try {
            movie(ffmpeg, dir)
            // The movie at zero: the narrated clips are silent, the film moment still plays (the runner probes its sound).
            val s = render(ffmpeg, ffprobe, dir, "edges", film = true, VoiceTrack(emptyList(), clipsVolume = 0.0))
            val steady = RealFfmpeg.rms(s, 5_000, 6_000)
            val first = RealFfmpeg.rms(s, 4_000, 4_020)
            val last = RealFfmpeg.rms(s, 6_980, 7_000)
            val before = RealFfmpeg.rms(s, 3_500, 3_950)
            val after = RealFfmpeg.rms(s, 7_050, 7_500)
            val ramp = (0 until 8).map { RealFfmpeg.rms(s, 4_000L + it * 20, 4_020L + it * 20) }
            val down = (0 until 8).map { RealFfmpeg.rms(s, 6_840L + it * 20, 6_860L + it * 20) }
            println("FILM edges: steady RMS ${"%.4f".format(steady)}, first 20 ms ${"%.4f".format(first)}, last 20 ms ${"%.4f".format(last)}, " +
                "before ${"%.4f".format(before)}, after ${"%.4f".format(after)}; fade in ${ramp.joinToString(" ") { "%.3f".format(it) }}; " +
                "fade out ${down.joinToString(" ") { "%.3f".format(it) }}")
            assertTrue(steady > 0.05, "the film moment plays with the movie at zero: RMS $steady")
            assertTrue(before < 0.005 && after < 0.005, "narrated clips at the movie volume 0: $before / $after")
            // A linear 150 ms fade: the first and last 20 ms average about 7 % of the level; a step would be 100 %.
            assertTrue(first < steady * 0.25 && last < steady * 0.25, "a step at the cut: first $first, last $last, steady $steady")
            assertTrue(ramp.zipWithNext().all { (x, y) -> y >= x * 0.9 }, "the fade in rises: $ramp")
            assertTrue(down.zipWithNext().all { (x, y) -> y <= x * 1.1 + 0.002 }, "the fade out falls: $down")
            assertTrue(ramp.last() > steady * 0.75, "the fade is over by 150 ms: ${ramp.last()} / $steady")
        } finally {
            dir.deleteRecursively()
        }
    }
}
