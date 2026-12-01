package io.github.alalkipgen.autoflow.media.audio

import io.github.alalkipgen.autoflow.core.audio.Pitch
import io.github.alalkipgen.autoflow.media.FfmpegCapabilities
import io.github.alalkipgen.autoflow.media.render.RealFfmpeg
import java.io.File
import kotlin.math.abs
import kotlin.test.*

/**
 * N-18a (D-188): the elder voice chains' golden strings, every filter they use in this ffmpeg build (Linux and Windows
 * CI; the Android build is checked in its CI job), then real ffmpeg on a voice-like tone at 24 kHz (Gemini's rate) —
 * the measured pitch falls by the preset's ratio, the length grows by 1 ÷ its tempo, nothing clips.
 */
class VoiceStyleTest {
    @Test fun goldenChains() {
        assertEquals("aresample=48000,asetrate=45120,aresample=48000,atempo=0.9787,highpass=f=90,equalizer=f=200:t=q:w=1:g=2,lowpass=f=7000",
            VoiceStyle.filter(VoiceStyle.LIGHT))
        assertEquals("aresample=48000,asetrate=42720,aresample=48000,atempo=0.9551,highpass=f=90,equalizer=f=200:t=q:w=1:g=3,lowpass=f=5000," +
            "vibrato=f=5:d=0.06", VoiceStyle.filter(VoiceStyle.STRONG))
        assertEquals(listOf("-hide_banner", "-y", "-nostdin", "-i", "takes/a.wav", "-vn", "-af", VoiceStyle.filter(VoiceStyle.LIGHT), "-ac", "1",
            "-c:a", "pcm_s16le", "-f", "wav", "takes/a-elder.wav"), VoiceStyle.args("takes/a.wav", VoiceStyle.LIGHT, "takes/a-elder.wav"))
        assertFailsWith<IllegalArgumentException> { VoiceStyle.Preset("x", pitch = 1.2, tempo = 0.9, lowpassHz = 6_000, warmthDb = 0.0) }
        assertEquals(listOf("elder-light", "elder-strong"), VoiceStyle.PRESETS.map { it.id })
    }

    @Test fun realFfmpegLowersThePitchAndSlowsTheSpeech() {
        val (ffmpeg, ffprobe) = RealFfmpeg.orSkip("VoiceStyleTest") ?: return
        val caps = FfmpegCapabilities.parse("", RealFfmpeg.run(listOf(ffmpeg, "-hide_banner", "-filters")).second, "")
        assertEquals(emptyList(), VoiceStyle.FILTERS.filter { it !in caps.filters }, "filters missing from this ffmpeg build")
        val dir = RealFfmpeg.tempDir("voice-style")
        try {
            val take = File(dir, "take.wav")
            // 180 Hz with three harmonics, 4 s at 24 kHz, a 0.4 s pause each second: a stand-in for a TTS take, peaking
            // near −6 dBFS. The chain adds up to ≈ +3 dB around the fundamental (the warmth), so a take already near full
            // scale can reach it: at −3 dBFS the strong preset touched 0.99 on the Windows runner only, and the live run
            // found the same on Kore (new PEAK / CLIPPING findings, D-188).
            RealFfmpeg.ok(listOf(ffmpeg, "-hide_banner", "-y", "-f", "lavfi", "-i",
                "aevalsrc='if(lt(mod(t,1),0.6),0.7*(0.25*sin(2*PI*180*t)+0.3*sin(4*PI*180*t)+0.12*sin(6*PI*180*t)+0.05*sin(8*PI*180*t)),0)':s=24000:d=4",
                "-c:a", "pcm_s16le", take.path))
            val plain = RealFfmpeg.samples(ffmpeg, take, dir)
            val f0 = assertNotNull(Pitch.medianF0(plain, 48_000))
            assertTrue(abs(f0 - 180) < 3, "the plain take: $f0 Hz")
            val ms = RealFfmpeg.durationMs(ffprobe, take)
            for (p in VoiceStyle.PRESETS) {
                val out = File(dir, "${p.id}.wav")
                RealFfmpeg.ok(listOf(ffmpeg) + VoiceStyle.args(take.path, p, out.path))
                val s = RealFfmpeg.samples(ffmpeg, out, dir)
                val ratio = assertNotNull(Pitch.medianF0(s, 48_000), p.id) / f0
                assertTrue(abs(ratio - p.pitch) < 0.02, "${p.id}: pitch ×$ratio, wanted ×${p.pitch}")
                val length = RealFfmpeg.durationMs(ffprobe, out) / ms.toDouble()
                assertTrue(abs(length - 1 / p.tempo) < 0.02, "${p.id}: length ×$length, wanted ×${1 / p.tempo}")
                assertTrue(s.maxOf { abs(it) } < 0.99f, "${p.id}: no clipping")
            }
        } finally {
            dir.deleteRecursively()
        }
    }
}
