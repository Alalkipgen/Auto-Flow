package io.github.alalkipgen.autoflow.desktop

import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.model.ArtifactId
import io.github.alalkipgen.autoflow.core.model.Ratio
import io.github.alalkipgen.autoflow.media.render.Clip
import io.github.alalkipgen.autoflow.media.render.RenderGraph
import io.github.alalkipgen.autoflow.media.render.RenderJob
import io.github.alalkipgen.autoflow.media.render.RenderPresets
import io.github.alalkipgen.autoflow.media.render.RenderQueue
import io.github.alalkipgen.autoflow.media.render.RenderState
import io.github.alalkipgen.autoflow.media.tool.ToolExec
import io.github.alalkipgen.autoflow.media.tool.ToolRunner
import io.github.alalkipgen.autoflow.platform.ToolLocator
import io.github.alalkipgen.autoflow.ui.media.InProcessRenderQueue
import io.github.alalkipgen.autoflow.ui.media.MediaTools
import io.github.alalkipgen.autoflow.ui.settings.SettingsStore
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.koin.dsl.koinApplication
import org.koin.dsl.module

/** Closing the window: a render that is still running stops, so no ffmpeg is left behind after the app is gone. */
class AppShutdownTest {
    private val fs = InMemoryFileSystem().apply { createDirectories("/p/artifacts") }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val started = CompletableDeferred<Unit>()
    private val stopped = CompletableDeferred<Unit>()
    private val deleted = mutableListOf<String>()

    /** ffprobe: a silent 8 s video; ffmpeg: runs until it is stopped. */
    private val runner = ToolRunner { cmd, _, _, _, _ ->
        if (cmd[0].endsWith("ffprobe")) {
            ToolExec.Done(0, """{"streams":[{"codec_type":"video","codec_name":"h264","width":1080,"height":1920}],"format":{"duration":"8"}}""", emptyList(), 1, false)
        } else {
            started.complete(Unit)
            try { awaitCancellation() } finally { stopped.complete(Unit) }
        }
    }

    private val locator = object : ToolLocator {
        override fun findFfmpeg() = "/bin/ffmpeg"
        override fun findVlc(): String? = null
        override fun isVlcDir(dir: String) = false
    }

    private val job = RenderJob(
        title = "export",
        graph = RenderGraph(clips = listOf(Clip(ArtifactId("vd_aaaaaaaaaaaa"), trimOutMs = 8_000)), output = RenderPresets.preview(Ratio.R9_16)),
        workDir = "/p",
        files = mapOf("vd_aaaaaaaaaaaa" to "artifacts/vd_aaaaaaaaaaaa.mp4"),
        fontsDir = "fonts",
        outputName = "exports/export",
    )

    @AfterTest
    fun tearDown() = scope.cancel()

    @Test
    fun closingTheAppStopsARunningRender() {
        val queue = InProcessRenderQueue(fs, MediaTools(SettingsStore(fs, "/a/settings.json"), locator, runner), scope,
            deleteFile = { synchronized(deleted) { deleted += it } })
        val koin = koinApplication { modules(module { single<RenderQueue> { queue } }) }.koin
        val id = queue.enqueue(job)
        runBlocking { withTimeout(10_000) { started.await() } }

        stopBackgroundWork(koin)

        assertTrue(stopped.isCompleted, "ffmpeg was stopped before the app went")
        assertEquals(RenderState.Cancelled, runBlocking { queue.observe(id).first() })
        assertEquals(listOf("/p/exports/export.part.mp4"), synchronized(deleted) { deleted.toList() }, "the unfinished file is removed")
    }

    @Test
    fun closingWithNothingRunningReturnsAtOnce() {
        val koin = koinApplication { }.koin
        val start = System.nanoTime()
        stopBackgroundWork(koin)
        assertTrue((System.nanoTime() - start) / 1_000_000 < 5_000)
    }
}
