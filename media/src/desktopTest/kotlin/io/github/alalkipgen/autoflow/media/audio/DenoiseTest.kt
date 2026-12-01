package io.github.alalkipgen.autoflow.media.audio

import io.github.alalkipgen.autoflow.core.audio.AudioMetrics
import io.github.alalkipgen.autoflow.media.FfmpegCapabilities
import io.github.alalkipgen.autoflow.media.render.LocalFs
import io.github.alalkipgen.autoflow.media.render.ProcessTools
import io.github.alalkipgen.autoflow.media.render.RealFfmpeg
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import kotlin.math.abs
import kotlin.math.log10
import kotlin.test.*

/**
 * N-11a (D-186): the denoise chain's golden string, the shipped model file, the filter in this ffmpeg build (Linux and
 * Windows CI; the Android build is checked in its CI job), then real ffmpeg on a synthetic noisy voice — the noise
 * between phrases falls, the voice keeps its level, the length and the timing stay, and AudioCheck hears the pauses again.
 */
class DenoiseTest {
    private val model = File("../config/denoise/${Denoise.MODEL}")

    @Test fun goldenFilter() {
        assertEquals("apad=pad_dur=0.01,arnndn=m=C\\\\:/Users/a b/rnnoise-std.rnnn,atrim=start=0.01,asetpts=PTS-STARTPTS",
            Denoise.filter("C:\\Users\\a b\\rnnoise-std.rnnn"))
        assertEquals("apad=pad_dur=0.01,arnndn=m=models/x.rnnn:mix=0.7,atrim=start=0.01,asetpts=PTS-STARTPTS", Denoise.filter("models/x.rnnn", mix = 0.7))
        assertFailsWith<IllegalArgumentException> { Denoise.filter("x.rnnn", mix = 0.0) }
        assertTrue(Denoise.available(FfmpegCapabilities(null, null, setOf("arnndn", "afftdn"), emptySet())))
        assertFalse(Denoise.available(FfmpegCapabilities(null, null, setOf("afftdn"), emptySet())))
    }

    @Test fun theModelIsTheShippedDataWithItsLicence() {
        val sha = MessageDigest.getInstance("SHA-256").digest(model.readBytes()).joinToString("") { "%02x".format(it) }
        assertEquals(Denoise.MODEL_SHA256, sha, "config/denoise/${Denoise.MODEL} is used unchanged")
        assertEquals("rnnoise-nu model file version 1", model.useLines { it.first() })
        val licence = File(model.parentFile, "LICENSE-rnnoise.txt").readText()
        assertTrue("Xiph.Org Foundation" in licence && Denoise.MODEL_SHA256 in licence)
    }

    @Test fun realFfmpegLowersTheNoiseAndKeepsTheVoice() {
        val (ffmpeg, _) = RealFfmpeg.orSkip("DenoiseTest") ?: return
        val caps = FfmpegCapabilities.parse("", RealFfmpeg.run(listOf(ffmpeg, "-hide_banner", "-filters")).second, "")
        assertTrue(Denoise.available(caps), "this ffmpeg build has no ${Denoise.FILTER}")
        // A folder name the filtergraph must escape (and, off Windows, a colon like a drive letter's).
        val root = Files.createTempDirectory("denoise").toFile()
        val dir = File(root, if (File.separatorChar == '\\') "model dir, [x]'s" else "model:dir, [x]'s").also { it.mkdirs() }
        try {
            val m = File(dir, Denoise.MODEL).also { model.copyTo(it) }
            val noisy = File(dir, "noisy.wav")
            val clean = File(dir, "clean.wav")
            RealFfmpeg.ok(listOf(ffmpeg, "-hide_banner", "-y", "-f", "lavfi", "-i", "aevalsrc='$VOICE':s=48000:d=10", "-c:a", "pcm_s16le", clean.path))
            RealFfmpeg.ok(listOf(ffmpeg, "-hide_banner", "-y", "-f", "lavfi", "-i", "aevalsrc='$VOICE':s=48000:d=10", "-f", "lavfi", "-i",
                "anoisesrc=c=white:r=48000:a=0.034:d=10:s=1", "-filter_complex", "[0][1]amix=inputs=2:normalize=0", "-ac", "1", "-c:a", "pcm_s16le", noisy.path))
            val out = File(dir, "denoised.wav")
            RealFfmpeg.ok(listOf(ffmpeg, "-hide_banner", "-y", "-nostdin", "-i", noisy.path, "-af", Denoise.filter(m.absolutePath), "-c:a", "pcm_s16le", out.path))

            val before = RealFfmpeg.samples(ffmpeg, noisy, root)
            val after = RealFfmpeg.samples(ffmpeg, out, root)
            val ref = RealFfmpeg.samples(ffmpeg, clean, root)
            assertTrue(abs(after.size - before.size) <= 48, "the length stays: ${before.size} → ${after.size} samples")
            val gapBefore = level(before, gap = true); val gapAfter = level(after, gap = true)
            val voiceBefore = level(before, gap = false); val voiceAfter = level(after, gap = false)
            assertTrue(gapBefore - gapAfter >= 15, "the noise between phrases falls ≥ 15 dB: $gapBefore → $gapAfter dB")
            assertTrue(abs(voiceAfter - voiceBefore) <= 1.5, "the voice keeps its level: $voiceBefore → $voiceAfter dB")
            assertEquals(0, lag(ref, after), "no delay: the filter's 10 ms is taken back")

            val measure = AudioMeasure(ProcessTools(), ffmpeg, LocalFs())
            fun check(f: File): AudioMetrics = runBlocking {
                (measure.measure(f.absolutePath, root.absolutePath, 60_000) as AudioMeasure.Result.Measured).metrics
            }
            val a = check(noisy); val b = check(out)
            assertTrue(a.silenceSec < 0.5, "AudioCheck hears no pause in the noise: ${a.silenceSec} s")
            assertTrue(b.silenceSec >= 2.5, "AudioCheck hears the pauses again: ${b.silenceSec} s")
            assertTrue(abs(b.lufs!! - a.lufs!!) <= 1.5, "loudness ${a.lufs} → ${b.lufs} LUFS")
        } finally {
            root.deleteRecursively()
        }
    }

    /** RMS in dBFS of the gaps between phrases ([gap]) or of the syllables' loud middles. */
    private fun level(s: FloatArray, gap: Boolean): Double {
        var sum = 0.0; var n = 0
        for (i in s.indices) {
            val t = i / 48_000.0; val p = t % 2.5
            val pick = if (gap) p < 0.25 || p > 1.95 else p > 0.3 && p < 1.9 && Math.pow(Math.sin(Math.PI * ((t - 0.3) % 0.25) / 0.25), 2.0) > 0.5
            if (pick) { sum += s[i] * s[i]; n++ }
        }
        return 10 * log10(sum / n + 1e-24)
    }

    /** The shift (samples, −480…480 in steps of 8) that lines [b] up best with [a] over the second phrase. */
    private fun lag(a: FloatArray, b: FloatArray): Int = (-60..60).map { it * 8 }.maxBy { d ->
        var c = 0.0
        for (i in 2_500 * 48 until 4_400 * 48) { val j = i + d; if (j in b.indices) c += a[i] * b[j] }
        c
    }

    private companion object {
        /** Five harmonics of a 140 Hz voice with a slow vibrato, in 0.25 s syllables, 1.6 s phrases every 2.5 s. */
        private const val F = "(140*t+4*sin(2*PI*0.7*t))"
        const val VOICE = "0.25*(sin(2*PI*$F)+0.8*sin(4*PI*$F)+0.6*sin(6*PI*$F)+0.5*sin(10*PI*$F)+0.3*sin(16*PI*$F))" +
            "*gt(mod(t,2.5),0.3)*lt(mod(t,2.5),1.9)*pow(sin(PI*mod(t-0.3,0.25)/0.25),2)"
    }
}
