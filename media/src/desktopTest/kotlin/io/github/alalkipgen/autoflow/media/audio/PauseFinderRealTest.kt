package io.github.alalkipgen.autoflow.media.audio

import io.github.alalkipgen.autoflow.core.config.ToolsConfig
import io.github.alalkipgen.autoflow.media.render.LocalFs
import io.github.alalkipgen.autoflow.media.render.ProcessTools
import io.github.alalkipgen.autoflow.media.render.RealFfmpeg
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Adaptive silence with a real ffmpeg: speech over a music bed has pauses only the adaptive floor finds. */
class PauseFinderRealTest {
    @Test fun theAdaptiveFloorFindsTheGapsUnderAMusicBed() {
        val (ffmpeg, _) = RealFfmpeg.orSkip("PauseFinderRealTest")!!
        val dir = Files.createTempDirectory("pause-finder").toFile()
        try {
            val input = File(dir, "bed.wav")
            val speech = "if(between(t,1,3)+between(t,4,6.5)+between(t,7.5,9),0.3*sin(2*PI*440*t),0)"
            RealFfmpeg.ok(listOf(ffmpeg, "-hide_banner", "-y", "-f", "lavfi", "-i", "aevalsrc='0.0447*sin(2*PI*220*t)+$speech':s=48000:d=10",
                "-c:a", "pcm_s16le", input.path))
            val finder = PauseFinder(ProcessTools(), ffmpeg, LocalFs())
            val fixed = runBlocking { finder.find(input.path, dir.path, dir.path, 60_000, ToolsConfig.Silence(), -35, 400) }!!
            assertEquals(emptyList(), fixed.pauses, "−35 dB hears the −30 dB bed as sound")
            assertNull(fixed.floorDb)
            val adaptive = runBlocking {
                finder.find(input.path, dir.path, dir.path, 60_000, ToolsConfig.Silence(mode = ToolsConfig.Silence.ADAPTIVE), -35, 400)
            }!!
            val floor = adaptive.floorDb!!
            assertTrue(floor > -30.0 && floor <= -27.0, "just above the bed: $floor")
            val expected = listOf(0.0 to 1.0, 3.0 to 4.0, 6.5 to 7.5, 9.0 to 10.0)
            assertEquals(expected.size, adaptive.pauses.size, adaptive.pauses.toString())
            adaptive.pauses.zip(expected).forEach { (p, e) ->
                assertTrue(abs(p.start - e.first) <= 0.1 && abs((p.end ?: 10.0) - e.second) <= 0.1, "$p vs $e")
            }
        } finally {
            dir.deleteRecursively()
        }
    }
}
