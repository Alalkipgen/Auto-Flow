package io.github.alalkipgen.autoflow.media.render

import io.github.alalkipgen.autoflow.core.model.ArtifactId
import io.github.alalkipgen.autoflow.core.model.Ratio
import java.io.File
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Frame-exact cuts with a real ffmpeg: 60 clips alternate between an all-black and an all-white source, so every cut
 * is visible in the output's brightness. Each clip's first output frame must be `round(start × fps)` ±1 and the
 * output must have `round(total × fps)` ±1 frames — at the end of a 4-minute strip, not only at the start. The
 * sound is placed in ms, so a picture that slips by part of a frame per cut falls behind it by about a second.
 */
class CutDriftFfmpegTest {
    private val black = ArtifactId("vd_bbbbbbbbbbbb")
    private val white = ArtifactId("vd_wwwwwwwwwwww")

    @Test fun recapCutsFrom23976FpsStayOnTheFrameGrid() = drift("recap-23976", "24000/1001", source = true)

    @Test fun recapCutsFrom24FpsStayOnTheFrameGrid() = drift("recap-24", "24", source = true)

    @Test fun recapCutsFrom30FpsStayOnTheFrameGrid() = drift("recap-30", "30", source = true)

    @Test fun slowVideoCutsStayOnTheFrameGrid() = drift("recap-slow", "24", source = true, slow = 0.8f)

    @Test fun musicVideoCutsStayOnTheFrameGrid() = drift("music-video", "24", source = false)

    @Test fun cutsAfterCrossfadesStayOnTheFrameGrid() = drift("crossfades", "30", source = false, crossfadeEvery = 5)

    private fun drift(name: String, rate: String, source: Boolean, slow: Float = 1f, crossfadeEvery: Int = 0) {
        val (ffmpeg, _) = RealFfmpeg.orSkip("CutDriftFfmpegTest") ?: return
        val dir = RealFfmpeg.tempDir("cut-drift-$name")
        try {
            for (c in listOf("black", "white")) RealFfmpeg.ok(listOf(ffmpeg, "-hide_banner", "-y", "-nostdin", "-f", "lavfi",
                "-i", "color=c=$c:s=64x36:r=$rate:d=8", "-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p", "$c.mp4"), dir)
            val clips = (0 until 60).map { k ->
                // Lengths that are never a whole number of frames, from different points of the source.
                val inMs = (k * 131L) % 1500
                val length = 1000 + (k * 677L) % 3000 + 13
                val fade = crossfadeEvery > 0 && k > 0 && k % crossfadeEvery == 0
                Clip(
                    artifact = if (source) null else if (k % 2 == 0) black else white,
                    source = if (source) (if (k % 2 == 0) "black.mp4" else "white.mp4") else null,
                    trimInMs = inMs, trimOutMs = inMs + length, slowFactor = slow,
                    transition = if (fade) Transition.CROSSFADE else Transition.CUT, transitionMs = if (fade) 300 else 0,
                )
            }
            val out = Output(Ratio.R16_9, 64, 36, 24, Quality.PREVIEW, "drift")
            val graph = RenderGraph(clips = clips, output = out)
            val env = RenderCompiler.Env(
                resolve = { id -> RenderCompiler.ClipMedia(File(dir, if (id == black) "black.mp4" else "white.mp4").path, hasAudio = false) },
                songPath = null, assPath = File(dir, "out.ass").path, fontsDir = dir.path, outputPath = File(dir, "out.mp4").path,
                resolveSource = { f -> RenderCompiler.ClipMedia(File(dir, f).path, hasAudio = false) },
            )
            val compiled = assertIs<RenderCompiler.Compiled.Ok>(RenderCompiler.compile(graph, env))
            RealFfmpeg.ok(listOf(ffmpeg) + compiled.args, dir)
            RealFfmpeg.ok(listOf(ffmpeg, "-hide_banner", "-y", "-nostdin", "-i", "out.mp4", "-vf", "scale=4:4,format=gray",
                "-f", "rawvideo", "luma.raw"), dir)
            val bytes = File(dir, "luma.raw").readBytes()
            val frames = bytes.size / 16
            val white = BooleanArray(frames) { f -> (0 until 16).sumOf { bytes[f * 16 + it].toInt() and 255 } / 16 > 128 }
            val fps = out.fps
            val expectedFrames = RenderCompiler.frameAt(graph.durationMs, fps)
            assertTrue(abs(frames - expectedFrames) <= 1, "$name: $frames frames, expected $expectedFrames ±1")
            val starts = RenderCompiler.starts(graph)
            var worst = 0L
            for (k in 1 until clips.size) {
                if (clips[k].crossfadeMs > 0) continue
                val expected = RenderCompiler.frameAt(starts[k], fps).toInt()
                val isWhite = k % 2 == 1
                // The cut: the first frame of this clip's colour right after a frame of the previous clip's colour.
                val actual = (expected - 6..expected + 6).firstOrNull { i -> i in 1 until frames && white[i] == isWhite && white[i - 1] != isWhite }
                    ?: fail("$name: no cut into clip ${k + 1} within 6 frames of frame $expected")
                worst = maxOf(worst, abs(actual - expected).toLong())
                assertTrue(abs(actual - expected) <= 1, "$name: clip ${k + 1} starts at frame $actual, expected $expected ±1")
            }
            println("CUT_DRIFT $name frames=$frames expected=$expectedFrames worst=${worst}f")
            assertEquals(true, worst <= 1)
        } finally { dir.deleteRecursively() }
    }
}
