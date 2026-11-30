package io.github.alalkipgen.autoflow.media.audio

import io.github.alalkipgen.autoflow.core.audio.AudioCheck
import io.github.alalkipgen.autoflow.core.audio.AudioFindingKind.*
import io.github.alalkipgen.autoflow.core.audio.AudioMetrics
import io.github.alalkipgen.autoflow.media.render.LocalFs
import io.github.alalkipgen.autoflow.media.render.ProcessTools
import io.github.alalkipgen.autoflow.media.render.RealFfmpeg
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** P11-2a with a real ffmpeg on synthetic audio (next-level §6.4): what is measured and which findings follow. */
class AudioMeasureRealTest {
    private fun measure(name: String, expr: String, seconds: Int, syllables: Int? = null): AudioMetrics {
        val (ffmpeg, _) = RealFfmpeg.orSkip("AudioMeasureRealTest")!!
        val dir = Files.createTempDirectory("audio-check").toFile()
        try {
            val input = File(dir, "$name.wav")
            RealFfmpeg.ok(listOf(ffmpeg, "-hide_banner", "-y", "-f", "lavfi", "-i", "aevalsrc='$expr':s=48000:d=$seconds", "-c:a", "pcm_s16le", input.path))
            val r = runBlocking { AudioMeasure(ProcessTools(), ffmpeg, LocalFs()).measure(input.path, dir.path, 60_000, syllables = syllables) }
            return assertIs<AudioMeasure.Result.Measured>(r, r.toString()).metrics
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun toneBurstsWithGapsGiveTheLeadThePauseAndTheTail() {
        val m = measure("bursts", "if(between(t,0.8,2)+between(t,3.6,5),0.3*sin(2*PI*440*t),0)", 7, syllables = 12)
        assertEquals(7.0, m.durationSec, 0.01)
        assertTrue(abs(m.leadSec - 0.8) < 0.05 && abs(m.longestPauseSec - 1.6) < 0.05 && abs(m.tailSec - 2.0) < 0.05, m.toString())
        assertEquals(0, m.clippedRuns)
        val kinds = AudioCheck.findings(m).map { it.kind }
        assertEquals(listOf(LONG_PAUSE, LEAD, TAIL), kinds, m.toString())
    }

    @Test fun aClippedSquareWaveIsClippingAndPeak() {
        val m = measure("square", "if(lt(mod(t*100,1),0.5),1,-1)", 2)
        assertTrue(m.clippedRuns >= 100, m.toString())
        val kinds = AudioCheck.findings(m).map { it.kind }
        assertTrue(CLIPPING in kinds && PEAK in kinds, kinds.toString())
    }

    @Test fun aQuietTakeIsQuieterThanTheMedianTake() {
        val m = measure("quiet", "if(lt(t,3.5),0.025*sin(2*PI*440*t),0)", 4)
        val lufs = m.lufs!!
        assertTrue(abs(lufs - -35.0) < 2.0, "about −35 LUFS, was $lufs")
        assertEquals(listOf(QUIETER), AudioCheck.findings(m, medianLufs = AudioCheck.median(listOf(-20.0, -19.0, lufs))).map { it.kind })
    }

    @Test fun aSignalCutMidBurstIsCutOff() {
        val m = measure("cut", "if(gt(t,0.3),0.3*sin(2*PI*440*t),0)", 2)
        assertTrue(m.endsInSignal && m.tailSec < 0.06, m.toString())
        assertEquals(listOf(CUT_OFF), AudioCheck.findings(m).map { it.kind })
    }
}
