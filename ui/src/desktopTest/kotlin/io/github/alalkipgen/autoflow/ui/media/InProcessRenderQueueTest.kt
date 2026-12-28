package io.github.alalkipgen.autoflow.ui.media

import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.io.ProjectWrites
import io.github.alalkipgen.autoflow.core.model.ArtifactId
import io.github.alalkipgen.autoflow.core.model.Mode
import io.github.alalkipgen.autoflow.core.model.Ratio
import io.github.alalkipgen.autoflow.media.render.Clip
import io.github.alalkipgen.autoflow.media.render.RenderGraph
import io.github.alalkipgen.autoflow.media.render.RenderJob
import io.github.alalkipgen.autoflow.media.render.RenderPresets
import io.github.alalkipgen.autoflow.media.render.RenderState
import io.github.alalkipgen.autoflow.media.tool.ToolExec
import io.github.alalkipgen.autoflow.media.tool.ToolRunner
import io.github.alalkipgen.autoflow.core.store.ProjectStore
import io.github.alalkipgen.autoflow.platform.ToolLocator
import io.github.alalkipgen.autoflow.ui.settings.SettingsStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/** Desktop Export: one render at a time in order, progress, cancel queued / running, no ffmpeg → a clear failure. */
class InProcessRenderQueueTest {
    private val fs = InMemoryFileSystem().apply { createDirectories("/p/artifacts") }
    private val settings = SettingsStore(fs, "/a/settings.json")
    private val a = ArtifactId("vd_aaaaaaaaaaaa")
    private val ffmpegCalls = mutableListOf<String>()
    private var gate: CompletableDeferred<Unit>? = null
    private var ffmpegExit = 0
    private val deleted = mutableListOf<String>()
    /** ffmpeg runs that were stopped (their coroutine cancelled = the process killed, ToolRunner contract). */
    private var ffmpegStopped = 0
    /** ffmpeg's reader still passes on a progress line after the stop (it runs on its own thread). */
    private var lateProgress = false

    private class Locator(val ffmpeg: String?) : ToolLocator {
        override fun findFfmpeg(): String? = ffmpeg
        override fun findVlc(): String? = null
        override fun isVlcDir(dir: String): Boolean = false
    }

    /** ffprobe: a silent 8 s video; ffmpeg: reports half way, waits for [gate] when set, writes its output file. */
    private val runner = ToolRunner { cmd, _, _, _, onLine ->
        if (cmd[0].endsWith("ffprobe")) {
            ToolExec.Done(0, """{"streams":[{"codec_type":"video","codec_name":"h264","width":1080,"height":1920}],"format":{"duration":"8"}}""", emptyList(), 1, false)
        } else {
            ffmpegCalls += cmd.last()
            fs.createDirectories(cmd.last().substringBeforeLast('/'))
            fs.writeDurably(cmd.last(), "half".encodeToByteArray())
            onLine("out_time_us=4000000")
            onLine("progress=continue")
            try {
                gate?.await()
            } catch (e: kotlinx.coroutines.CancellationException) {
                ffmpegStopped++
                if (lateProgress) { onLine("out_time_us=6000000"); onLine("progress=continue") }
                throw e
            }
            fs.writeDurably(cmd.last(), "mp4".encodeToByteArray())
            ToolExec.Done(ffmpegExit, "", listOf("boom"), 900, false)
        }
    }

    private fun job(name: String, workDir: String = "/p", projectIdentity: String? = null) = RenderJob(
        title = name,
        graph = RenderGraph(clips = listOf(Clip(a, trimOutMs = 8_000)), output = RenderPresets.preview(Ratio.R9_16)),
        workDir = workDir,
        projectIdentity = projectIdentity,
        files = mapOf(a.value to "artifacts/vd_aaaaaaaaaaaa.mp4"),
        songPath = null,
        fontsDir = "fonts",
        outputName = "exports/$name",
    )

    @Test
    fun rendersOneAtATimeInOrder() = runTest {
        val q = InProcessRenderQueue(fs, MediaTools(settings, Locator("/bin/ffmpeg"), runner), backgroundScope)
        gate = CompletableDeferred()
        val first = q.enqueue(job("preview"))
        val second = q.enqueue(job("export"))
        runCurrent()
        assertIs<RenderState.Running>(q.observe(first).first())
        assertEquals(RenderState.Queued, q.observe(second).first(), "the second waits for the first")
        assertEquals(1, ffmpegCalls.size)

        gate!!.complete(Unit)
        runCurrent()
        val done = assertIs<RenderState.Done>(q.observe(first).first())
        assertEquals("/p/exports/preview.mp4", done.output)
        assertIs<RenderState.Done>(q.observe(second).first())
        assertEquals(listOf("/p/exports/preview.part.mp4", "/p/exports/export.part.mp4"), ffmpegCalls)
        assertEquals("mp4", fs.read("/p/exports/export.mp4").decodeToString())
    }

    @Test
    fun busyWhileARenderIsQueuedOrRunning() = runTest {
        val q = InProcessRenderQueue(fs, MediaTools(settings, Locator("/bin/ffmpeg"), runner), backgroundScope)
        assertFalse(q.busy, "nothing to stop: the window closes at once")
        gate = CompletableDeferred()
        val first = q.enqueue(job("preview"))
        q.enqueue(job("export"))
        assertTrue(q.busy)
        runCurrent()
        assertTrue(q.busy)
        gate!!.complete(Unit)
        runCurrent()
        assertIs<RenderState.Done>(q.observe(first).first())
        assertFalse(q.busy)
    }

    @Test
    fun cancelSkipsAQueuedJobAndStopsARunningOne() = runTest {
        val q = InProcessRenderQueue(fs, MediaTools(settings, Locator("/bin/ffmpeg"), runner), backgroundScope)
        gate = CompletableDeferred()
        val running = q.enqueue(job("one"))
        val queued = q.enqueue(job("two"))
        val third = q.enqueue(job("three"))
        runCurrent()
        q.cancel(queued)
        assertEquals(RenderState.Cancelled, q.observe(queued).first())
        q.cancel(running)
        runCurrent()
        assertEquals(RenderState.Cancelled, q.observe(running).first())
        assertEquals(false, fs.exists("/p/exports/one.mp4"), "a stopped render leaves no mp4")

        gate!!.complete(Unit)
        runCurrent()
        assertIs<RenderState.Done>(q.observe(third).first(), "the job behind keeps its place")
        assertEquals(listOf("/p/exports/one.part.mp4", "/p/exports/three.part.mp4"), ffmpegCalls)
    }

    @Test
    fun aProgressLineAfterCancelAndACancelAfterDoneChangeNothing() = runTest {
        val q = InProcessRenderQueue(fs, MediaTools(settings, Locator("/bin/ffmpeg"), runner), backgroundScope)
        gate = CompletableDeferred()
        lateProgress = true
        val stopped = q.enqueue(job("one"))
        runCurrent()
        q.cancel(stopped)
        runCurrent()
        assertEquals(1, ffmpegStopped)
        assertEquals(RenderState.Cancelled, q.observe(stopped).first(), "a late progress line does not bring the render back")

        gate!!.complete(Unit)
        val done = q.enqueue(job("two"))
        runCurrent()
        assertIs<RenderState.Done>(q.observe(done).first())
        q.cancel(done)
        runCurrent()
        assertIs<RenderState.Done>(q.observe(done).first(), "a finished render stays finished")
    }

    /** A cancelled or failed job deletes only its own `.part.mp4`; a Done job and older exports keep theirs. */
    @Test
    fun cancelledOrFailedRenderDeletesOnlyItsOwnPartFile() = runTest {
        val q = InProcessRenderQueue(fs, MediaTools(settings, Locator("/bin/ffmpeg"), runner), backgroundScope, deleteFile = { deleted += it })
        fs.createDirectories("/p/exports")
        fs.writeDurably("/p/exports/one.mp4", "older good export".encodeToByteArray())

        gate = CompletableDeferred()
        val cancelled = q.enqueue(job("one"))
        runCurrent()
        q.cancel(cancelled)
        runCurrent()
        assertEquals(RenderState.Cancelled, q.observe(cancelled).first())
        assertEquals(listOf("/p/exports/one.part.mp4"), deleted, "the cancelled job's own part file")
        assertEquals("older good export", fs.read("/p/exports/one.mp4").decodeToString(), "the earlier export is kept")

        gate = null
        ffmpegExit = 1
        val failed = q.enqueue(job("two"))
        runCurrent()
        assertIs<RenderState.Failed>(q.observe(failed).first())
        assertEquals(listOf("/p/exports/one.part.mp4", "/p/exports/two.part.mp4"), deleted, "a failed job cleans up too")
        assertEquals(false, fs.exists("/p/exports/two.mp4"))

        ffmpegExit = 0
        val ok = q.enqueue(job("three"))
        runCurrent()
        assertIs<RenderState.Done>(q.observe(ok).first())
        assertEquals(2, deleted.size, "a finished job deletes nothing")
        assertEquals("mp4", fs.read("/p/exports/three.mp4").decodeToString())
    }

    /** Delete permanently asks [InProcessRenderQueue.hasPendingProject] first and then takes the folder's deletion lock. */
    @Test
    fun aQueuedOrRunningRenderKeepsItsProjectFromBeingDeleted() = runTest {
        val q = InProcessRenderQueue(fs, MediaTools(settings, Locator("/bin/ffmpeg"), runner), backgroundScope)
        fs.createDirectories("/q/artifacts")
        gate = CompletableDeferred()
        val running = q.enqueue(job("one"))
        val queued = q.enqueue(job("two", workDir = "/q"))
        runCurrent()
        assertTrue(q.hasPendingProject("/p", fs::canonicalPath), "the running render's project is busy")
        assertNull(ProjectWrites.deletion("/p"), "the running render holds the project, so it cannot be deleted")
        assertTrue(q.hasPendingProject("/q", fs::canonicalPath), "a queued render's project is busy too")
        assertFalse(q.hasPendingProject("/other", fs::canonicalPath))

        q.cancel(queued)
        runCurrent()
        assertFalse(q.hasPendingProject("/q", fs::canonicalPath), "a cancelled queued render frees its project")

        gate!!.complete(Unit)
        runCurrent()
        assertIs<RenderState.Done>(q.observe(running).first())
        assertFalse(q.hasPendingProject("/p", fs::canonicalPath), "a finished render frees its project")
        val delete = assertNotNull(ProjectWrites.deletion("/p"), "after the render the folder can be deleted")
        delete()
    }

    @Test
    fun aStoppedRenderFreesItsProject() = runTest {
        val q = InProcessRenderQueue(fs, MediaTools(settings, Locator("/bin/ffmpeg"), runner), backgroundScope)
        gate = CompletableDeferred()
        val id = q.enqueue(job("one"))
        runCurrent()
        assertNull(ProjectWrites.deletion("/p"))
        q.cancel(id)
        runCurrent()
        assertEquals(RenderState.Cancelled, q.observe(id).first())
        assertFalse(q.hasPendingProject("/p", fs::canonicalPath))
        val delete = assertNotNull(ProjectWrites.deletion("/p"), "ffmpeg has stopped, so the folder can be deleted")
        delete()
    }

    @Test
    fun anUnresolvableProjectFolderCountsAsBusy() = runTest {
        val q = InProcessRenderQueue(fs, MediaTools(settings, Locator("/bin/ffmpeg"), runner), backgroundScope)
        gate = CompletableDeferred()
        q.enqueue(job("one"))
        runCurrent()
        assertTrue(q.hasPendingProject("/other") { error("cannot resolve $it") })
        gate!!.complete(Unit)
        runCurrent()
    }

    /** As on Android: a render for a project that was deleted or replaced at the same path does not run. */
    @Test
    fun aDeletedOrReplacedProjectIsNotRendered() = runTest {
        val q = InProcessRenderQueue(fs, MediaTools(settings, Locator("/bin/ffmpeg"), runner), backgroundScope)
        val project = (ProjectStore(fs).create("/r", "Recap", Mode.MOVIE_RECAP) as CoreResult.Ok).value
        fs.createDirectories("/r/artifacts")

        val replaced = q.enqueue(job("old", workDir = "/r", projectIdentity = "an-earlier-project"))
        val gone = q.enqueue(job("gone", workDir = "/gone"))
        runCurrent()
        assertEquals(RenderState.Cancelled, q.observe(replaced).first())
        assertEquals(RenderState.Cancelled, q.observe(gone).first())
        assertEquals(emptyList(), ffmpegCalls, "ffmpeg never started for them")

        val same = q.enqueue(job("same", workDir = "/r", projectIdentity = project.id))
        runCurrent()
        assertIs<RenderState.Done>(q.observe(same).first())
        assertEquals(listOf("/r/exports/same.part.mp4"), ffmpegCalls)
    }

    /** Closing the app: every render stops, its ffmpeg is killed and its part file removed before the app goes. */
    @Test
    fun shutdownStopsEveryRenderAndRemovesItsPartFile() = runTest {
        val q = InProcessRenderQueue(fs, MediaTools(settings, Locator("/bin/ffmpeg"), runner), backgroundScope, deleteFile = { deleted += it })
        gate = CompletableDeferred()
        val running = q.enqueue(job("one"))
        val queued = q.enqueue(job("two"))
        val done = q.enqueue(job("three"))
        runCurrent()
        q.cancel(done) // already over: stays as it is
        q.shutdown()
        assertEquals(RenderState.Cancelled, q.observe(running).first())
        assertEquals(RenderState.Cancelled, q.observe(queued).first())
        assertEquals(1, ffmpegStopped, "the running ffmpeg was stopped")
        assertEquals(listOf("/p/exports/one.part.mp4"), deleted, "its unfinished file is removed")
        assertEquals(listOf("/p/exports/one.part.mp4"), ffmpegCalls, "the queued renders never start")
        assertFalse(q.hasPendingProject("/p", fs::canonicalPath))
    }

    @Test
    fun withoutFfmpegTheRenderSaysWhereToSetIt() = runTest {
        val q = InProcessRenderQueue(fs, MediaTools(settings, Locator(null), runner), backgroundScope)
        val id = q.enqueue(job("x"))
        runCurrent()
        assertEquals(RenderState.Failed(InProcessRenderQueue.NO_FFMPEG), q.observe(id).first())
    }
}
