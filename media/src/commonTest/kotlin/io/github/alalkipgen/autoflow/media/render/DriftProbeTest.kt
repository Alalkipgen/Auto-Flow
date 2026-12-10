package io.github.alalkipgen.autoflow.media.render

import io.github.alalkipgen.autoflow.core.model.Ratio
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Drift probes: which cuts are probed, how a planned frame is found among the output's, and the sound's lag. */
class DriftProbeTest {
    private val n = DriftProbe.W * DriftProbe.H

    private fun strip(vararg grays: Int) = ByteArray(grays.size * n) { grays[it / n].toByte() }

    private fun frame(gray: Int) = ByteArray(n) { gray.toByte() }

    @Test fun theCutsNearestEachQuarterAreProbedNeverTheFirstClip() {
        val clips = (0 until 8).map { Clip(null, trimInMs = it * 2_000L, trimOutMs = it * 2_000L + 1_000, source = "m.mp4") }
        val graph = RenderGraph(clips = clips, output = Output(Ratio.R16_9, 160, 90, 24, Quality.PREVIEW, "p"))
        assertEquals(listOf(2, 4, 6, 7), DriftProbe.clips(graph))
        // The frame one after clip 2's cut at 2 s: frame 48 + 1.
        assertEquals(49, DriftProbe.frame(graph, 2))
        assertEquals(DriftProbe.REACH.toLong(), 49 - DriftProbe.stripFrom(49))
        // Inside the frame, so Exact Frame never lands on the one before.
        assertEquals(2_042, DriftProbe.frameMs(49, 24))
        assertEquals(emptyList(), DriftProbe.clips(graph.copy(clips = clips.take(1))))
    }

    @Test fun theCutGivesTheFrameEvenInAStillPicture() {
        // Planned frame (one after the cut) at index 6: the cut is between 4 and 5.
        assertEquals(6, DriftProbe.match(frame(200), strip(50, 50, 50, 50, 50, 200, 200, 200, 200, 200, 200, 200, 200)))
        // The picture 3 frames late.
        assertEquals(9, DriftProbe.match(frame(200), strip(50, 50, 50, 50, 50, 50, 50, 50, 200, 200, 200, 200, 200)))
        // A slight encoding difference still matches.
        assertEquals(6, DriftProbe.match(frame(203), strip(50, 50, 50, 50, 50, 200, 200, 200, 200, 200, 200, 200, 200)))
    }

    @Test fun aMovingPictureWithoutACutIsMatchedFrameByFrame() {
        assertEquals(7, DriftProbe.match(frame(70), strip(0, 10, 20, 30, 40, 50, 60, 70, 80, 90, 100, 110, 120)))
    }

    @Test fun aWeakMatchTellsNothing() {
        // All alike, nothing like the planned frame, or two cuts as large.
        assertNull(DriftProbe.match(frame(100), strip(100, 100, 100, 100, 100, 100, 100)))
        assertNull(DriftProbe.match(frame(250), strip(0, 10, 20, 30, 40, 50, 60)))
        assertNull(DriftProbe.match(frame(200), strip(50, 50, 200, 200, 50, 50, 200, 200)))
    }

    @Test fun theSoundsLagIsFoundAndAnUnlikeSoundTellsNothing() {
        val rng = Random(7)
        val src = FloatArray(8_000) { rng.nextFloat() * 2 - 1 }
        // 120 ms late at 4 kHz = 480 samples.
        val late = FloatArray(8_000) { i -> if (i >= 480) src[i - 480] else 0f }
        assertEquals(120, DriftProbe.lagMs(src, late))
        val early = FloatArray(8_000) { i -> if (i + 200 < 8_000) src[i + 200] else 0f }
        assertEquals(-50, DriftProbe.lagMs(src, early))
        assertEquals(0, DriftProbe.lagMs(src, src))
        assertNull(DriftProbe.lagMs(src, FloatArray(8_000) { rng.nextFloat() * 2 - 1 }))
        assertNull(DriftProbe.lagMs(src, FloatArray(8_000)))
        assertEquals(listOf(500L, 3_000, 5_500, 8_000), DriftProbe.windows(10_000))
        assertEquals(emptyList(), DriftProbe.windows(2_000))
        // s16le samples.
        assertEquals(listOf(0.5f, -0.5f), DriftProbe.samples(byteArrayOf(0, 0x40, 0, 0xC0.toByte())).toList())
    }

    @Test fun aDriftPastTwoFramesWarnsWhileTheEndsAreRight() {
        val ok = SyncCheck(SyncCheck.Status.PASS, 240, 240, 10_000, 10_000, 0)
        assertEquals(SyncCheck.Status.PASS, ok.withDrift(41).status)
        assertEquals(SyncCheck.Status.PASS, ok.withDrift(null).status)
        val drifted = ok.withDrift(125)
        assertEquals(SyncCheck.Status.WARN, drifted.status)
        assertTrue(drifted.endsOk && drifted.drifted)
        // A short picture warns whatever the probes say.
        val short = ok.copy(frames = 230).withDrift(0)
        assertEquals(SyncCheck.Status.WARN, short.status)
        assertFalse(short.endsOk)
    }

    @Test fun plannedArgsAreTheExportGraphShrunkToOneGrayFrame() {
        val args = listOf("-i", "a.mp4", "-filter_complex", "[0:v]null[vout];[0:a]anull[aout]", "-map", "[vout]", "out.mp4")
        val p = DriftProbe.plannedArgs(args, 1_250, "p.raw")
        assertEquals(listOf("-i", "a.mp4", "-filter_complex"), p.take(3))
        assertTrue(p[3].endsWith("[aout]anullsink;[vout]scale=64:36:flags=area,format=gray[probe]"), p[3])
        assertEquals(listOf("-map", "[probe]", "-an", "-ss", "1.250", "-frames:v", "1", "-f", "rawvideo", "-y", "p.raw"), p.drop(4))
    }
}
