package io.github.alalkipgen.autoflow.media.render

import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.media.audio.VoiceRemovalJob
import io.github.alalkipgen.autoflow.media.probe.MediaProbe
import io.github.alalkipgen.autoflow.media.tool.FakeToolRunner
import io.github.alalkipgen.autoflow.media.tool.ToolExec
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

/** F5 U-6a (D-217): a media task of an in-process kind runs in the app, not ffmpeg, with the same part-file rename. */
class InProcessTaskTest {
    private val fs = InMemoryFileSystem().apply { createDirectories("/p/source") }
    private val ffmpegCalls = mutableListOf<List<String>>()
    private val tools = FakeToolRunner { cmd -> ffmpegCalls += cmd; ToolExec.Done(0, "", emptyList(), 1, false) }
    private val models = VoiceRemovalJob.Models("/m/s/vocals.int8.onnx", "/m/s/accompaniment.int8.onnx", "/m/u/UVR_MDXNET_9482.onnx", "/m/v/silero_vad.onnx")
    private val task = VoiceRemovalJob.task("source/film.mp4", 1234, 600_000, models, "k1", 3.0)

    private fun runner(own: InProcessTask) = RenderJobRunner(fs, FfmpegRunner(tools, "ffmpeg"), MediaProbe(tools, "ffprobe"), mapOf(VoiceRemovalJob.KIND to own))

    @Test
    fun theTaskWritesItsPartAndTheRunnerRenamesIt() = runTest {
        val seen = mutableListOf<Double>()
        val own = InProcessTask { t, dir, part, progress ->
            assertEquals("/p", dir)
            assertEquals(task, t)
            progress(0.5); fs.writeDurably(part, "m4a".encodeToByteArray()); progress(1.0)
            RenderState.Done(part, 0, t.durationMs, null)
        }
        val state = runner(own).run(task.toRenderJob("Voice removal", "/p")) { seen += it.fraction }
        val out = "/p/${task.output}"
        assertEquals(out, assertIs<RenderState.Done>(state).output)
        assertTrue(fs.exists(out))
        assertFalse(fs.exists(task.partPath("/p")))
        assertEquals(listOf(0.5, 1.0), seen)
        assertTrue(ffmpegCalls.isEmpty(), "no ffmpeg command for an in-process kind")
    }

    @Test
    fun aFailureLeavesNoOutputAndAFinishedOneIsNotRunAgain() = runTest {
        val failed = runner { _, _, part, _ -> fs.writeDurably(part, ByteArray(1)); RenderState.Failed("not enough free memory") }
            .run(task.toRenderJob("Voice removal", "/p"))
        assertEquals("not enough free memory", assertIs<RenderState.Failed>(failed).reason)
        assertFalse(fs.exists("/p/${task.output}"))

        fs.writeDurably("/p/${task.output}", ByteArray(1))
        var ran = false
        val again = runner { _, _, _, _ -> ran = true; RenderState.Failed("x") }.run(task.toRenderJob("Voice removal", "/p"))
        assertIs<RenderState.Done>(again)
        assertFalse(ran)
    }

    @Test
    fun theArgsRoundTripAndTheNamesFollowTheSourceAndModels() {
        val job = VoiceRemovalJob.parse(task.args)!!
        assertEquals("source/film.mp4", job.source)
        assertEquals(models.uvr, job.uvr)
        assertEquals(3.0, job.db)
        assertTrue(task.output.startsWith("exports/voice-removal/") && task.output.endsWith("-music.m4a"))
        assertEquals(task.output.removeSuffix("-music.m4a") + "-voice.m4a", job.voice)
        assertEquals(task, VoiceRemovalJob.task("source/film.mp4", 1234, 600_000, models, "k1", 3.0), "the same film and models, the same files")
        assertNotEquals(task.output, VoiceRemovalJob.task("source/film.mp4", 1234, 600_000, models, "k2", 3.0).output, "new models, new files")
        assertNotEquals(task.output, VoiceRemovalJob.task("source/other.mp4", 1234, 600_000, models, "k1", 3.0).output)
        assertEquals(null, VoiceRemovalJob.parse(listOf("--source")))
    }
}
