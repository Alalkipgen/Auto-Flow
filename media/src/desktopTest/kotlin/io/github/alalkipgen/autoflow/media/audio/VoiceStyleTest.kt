package io.github.alalkipgen.autoflow.media.audio

import io.github.alalkipgen.autoflow.core.audio.AudioCheck
import io.github.alalkipgen.autoflow.core.audio.AudioFindingKind.*
import io.github.alalkipgen.autoflow.core.audio.AudioMetrics
import io.github.alalkipgen.autoflow.core.audio.Pitch
import io.github.alalkipgen.autoflow.media.FfmpegCapabilities
import io.github.alalkipgen.autoflow.media.render.LocalFs
import io.github.alalkipgen.autoflow.media.render.ProcessTools
import io.github.alalkipgen.autoflow.media.render.RealFfmpeg
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.math.abs
import kotlin.test.*

/**
 * N-18a (D-188, D-193): the elder voice chains' golden strings, every filter they use in this ffmpeg build (Linux and
 * Windows CI; the Android build is checked in its CI job), then real ffmpeg on a voice-like tone at 24 kHz (Gemini's
 * rate) — the measured pitch falls by the preset's ratio, the length grows by 1 ÷ its tempo, the peaks stay at the
 * limiter's ceiling — and on a take near full scale, AudioCheck finds nothing the bench would count as new.
 */
class VoiceStyleTest {
    @Test fun goldenChains() {
        assertEquals("aresample=48000,asetrate=45120,aresample=48000,atempo=0.9787,highpass=f=90,volume=-1dB,equalizer=f=200:t=q:w=1:g=2," +
            "lowpass=f=7000,alimiter=limit=0.7943:level=0:latency=1", VoiceStyle.filter(VoiceStyle.LIGHT))
        assertEquals("aresample=48000,asetrate=42720,aresample=48000,atempo=0.9551,highpass=f=90,volume=-1.5dB,equalizer=f=200:t=q:w=1:g=3," +
            "lowpass=f=5000,vibrato=f=5:d=0.06,alimiter=limit=0.7943:level=0:latency=1", VoiceStyle.filter(VoiceStyle.STRONG))
        // No warmth = no trim; the limiter is always last.
        assertEquals("aresample=48000,asetrate=45120,aresample=48000,atempo=0.9787,highpass=f=90,lowpass=f=6000,alimiter=limit=0.7943:level=0:latency=1",
            VoiceStyle.filter(VoiceStyle.Preset("x", pitch = 0.94, tempo = 0.92, lowpassHz = 6_000, warmthDb = 0.0)))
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
            // near −6 dBFS.
            RealFfmpeg.ok(listOf(ffmpeg, "-hide_banner", "-y", "-f", "lavfi", "-i", "aevalsrc='${voice(0.7)}':s=24000:d=4", "-c:a", "pcm_s16le", take.path))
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
                assertTrue(s.maxOf { abs(it) } < 0.80f, "${p.id}: peaks at the limiter's ceiling (${VoiceStyle.LIMIT_DB} dBFS)")
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    /**
     * Run 46690657352's failure (D-188): Kore's plain takes sit near full scale (−1.9 to −0.8 dBTP), and the chain
     * pushed them over — new `PEAK` and `CLIPPING` findings. The same tone at −2.5 dBTP (the D-188 chain clips it in
     * hundreds of places): each preset's take has no peak, clipping or loudness finding against the plain take (the
     * bench's rule) and stays within 1.5 LU of it. A steady tone hits its peak every cycle, so the limiter takes more
     * off it than off speech (run 46690657352's Kore takes through this chain: −0.9 to −0.1 LU).
     */
    @Test fun realFfmpegKeepsATakeNearFullScaleUnderThePeakLimit() {
        val (ffmpeg, _) = RealFfmpeg.orSkip("VoiceStyleTest") ?: return
        val dir = RealFfmpeg.tempDir("voice-style-loud")
        try {
            val take = File(dir, "take.wav")
            RealFfmpeg.ok(listOf(ffmpeg, "-hide_banner", "-y", "-f", "lavfi", "-i", "aevalsrc='${voice(1.3)}':s=24000:d=4", "-c:a", "pcm_s16le", take.path))
            val measure = AudioMeasure(ProcessTools(), ffmpeg, LocalFs())
            fun metrics(f: File): AudioMetrics =
                assertIs<AudioMeasure.Result.Measured>(runBlocking { measure.measure(f.path, dir.path, 60_000) }).metrics
            val plain = metrics(take)
            val plainLufs = assertNotNull(plain.lufs)
            for (p in VoiceStyle.PRESETS) {
                val out = File(dir, "${p.id}.wav")
                RealFfmpeg.ok(listOf(ffmpeg) + VoiceStyle.args(take.path, p, out.path))
                val m = metrics(out)
                val kinds = AudioCheck.findings(m, medianLufs = plainLufs).map { it.kind }
                assertEquals(emptyList(), kinds.filter { it in listOf(PEAK, CLIPPING, LOUDER, QUIETER) }, "${p.id}: $m")
                assertTrue(abs(assertNotNull(m.lufs) - plainLufs) <= 1.5, "${p.id}: ${m.lufs} LUFS against $plainLufs plain")
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    /** A voice-like tone: 180 Hz and three harmonics at [gain] (peak ≈ 0.72 × gain), a 0.4 s pause each second. */
    private fun voice(gain: Double) =
        "if(lt(mod(t,1),0.6),$gain*(0.25*sin(2*PI*180*t)+0.3*sin(4*PI*180*t)+0.12*sin(6*PI*180*t)+0.05*sin(8*PI*180*t)),0)"
}
