package io.github.alalkipgen.autoflow.ui.voice

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.model.Mode
import io.github.alalkipgen.autoflow.core.model.SourceVideo
import io.github.alalkipgen.autoflow.core.model.VoiceTool
import io.github.alalkipgen.autoflow.core.ondevice.ModelFetch
import io.github.alalkipgen.autoflow.core.ondevice.ModelFile
import io.github.alalkipgen.autoflow.core.ondevice.ModelFiles
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceCatalog
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModel
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModelStore
import io.github.alalkipgen.autoflow.core.config.ToolsConfig
import io.github.alalkipgen.autoflow.core.store.ProjectStore
import io.github.alalkipgen.autoflow.media.audio.VoiceRemovalJob
import io.github.alalkipgen.autoflow.media.probe.MediaInfo
import io.github.alalkipgen.autoflow.media.render.InProcessTask
import io.github.alalkipgen.autoflow.media.render.MediaTaskJob
import io.github.alalkipgen.autoflow.media.render.RenderState
import io.github.alalkipgen.autoflow.media.tool.ToolExec
import io.github.alalkipgen.autoflow.platform.ToolLocator
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.media.InProcessRenderQueue
import io.github.alalkipgen.autoflow.ui.media.MediaTasks
import io.github.alalkipgen.autoflow.ui.media.MediaTools
import io.github.alalkipgen.autoflow.ui.ondevice.VoiceRemovalStatus
import io.github.alalkipgen.autoflow.ui.ondevice.VoiceRemovals
import io.github.alalkipgen.autoflow.ui.projects.CurrentProject
import io.github.alalkipgen.autoflow.ui.projects.DashboardModel
import io.github.alalkipgen.autoflow.ui.projects.OpenProject
import io.github.alalkipgen.autoflow.ui.projects.ProjectIndex
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import io.github.alalkipgen.autoflow.ui.settings.FakePicker
import io.github.alalkipgen.autoflow.ui.settings.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import kotlin.test.*

/**
 * Separate voices and music — pick → project with the file in source/ → models on request →
 * Separate as one `voice-removal` queue task → both files; the same file is not separated twice; a lone music file is
 * made again; the chooser offers it only with on-device voice removal. The task itself is a stand-in (the real one is
 * `:platform` `VoiceRemovalRunTest` / `VoiceRemovalRealTest`).
 */
@OptIn(ExperimentalTestApi::class, ExperimentalCoroutinesApi::class)
class VoiceSplitTest {
    @BeforeTest fun setupDispatcher() { Dispatchers.setMain(Dispatchers.Unconfined) }
    @AfterTest fun resetDispatcher() { Dispatchers.resetMain() }

    private val sha = "c".repeat(64)
    private val catalog = OnDeviceCatalog(models = listOf(
        OnDeviceModel("spleeter", OnDeviceModel.SEPARATION, "Spleeter 2-stem (int8)", license = "MIT",
            files = listOf(ModelFile("vocals.int8.onnx", "https://x/v", 3, sha), ModelFile("accompaniment.int8.onnx", "https://x/a", 3, sha))),
        OnDeviceModel("uvr", OnDeviceModel.SEPARATION, "UVR-MDX-Net 9482", license = "MIT (credit: Ultimate Vocal Remover)",
            files = listOf(ModelFile("UVR_MDXNET_9482.onnx", "https://x/u", 3, sha))),
        OnDeviceModel("vad", OnDeviceModel.VAD, "Silero VAD", license = "MIT", files = listOf(ModelFile("silero_vad.onnx", "https://x/s", 1, sha))),
    ))

    private class Files(val fs: FileSystem) : ModelFiles {
        override suspend fun download(url: String, to: String, bytes: Long, sha256: String, progress: (Long) -> Unit): ModelFetch {
            fs.writeDurably(to, ByteArray(bytes.toInt())); progress(bytes); return ModelFetch.Done
        }
        override fun deleteDir(dir: String) = true
    }

    /** The stand-in voice removal: music into the part file, the voices beside it; counts its runs. */
    private class Split(val fs: FileSystem) : InProcessTask {
        var runs = 0
        override suspend fun run(task: MediaTaskJob, workDir: String, part: String, onProgress: (Double) -> Unit): RenderState {
            runs++
            val job = VoiceRemovalJob.parse(task.args) ?: return RenderState.Failed("not a voice-removal task")
            onProgress(0.5)
            val voice = MediaTaskJob.absolute(workDir, job.voice)
            fs.createDirectories(voice.substringBeforeLast('/'))
            fs.writeDurably(voice, "voice".encodeToByteArray())
            fs.writeDurably(part, "music".encodeToByteArray())
            return RenderState.Done(part, 1, task.durationMs, null)
        }
    }

    private class World(val fs: InMemoryFileSystem = InMemoryFileSystem(), scope: CoroutineScope, catalog: OnDeviceCatalog, files: List<String> = emptyList()) {
        val store = ProjectStore(fs); val current = CurrentProject()
        val index = ProjectIndex(fs, "/app/projects.json")
        val session = ProjectSession(fs, store, index, current)
        val settings = SettingsStore(fs, "/app/s.json")
        val picker = FakePicker(folder = "/p", files = files)
        val dashboard = DashboardModel(fs, store, index, settings, picker, current)
        val split = Split(fs)
        private val locator = object : ToolLocator {
            override fun findFfmpeg() = "ffmpeg"
            override fun findFfprobe() = "ffprobe"
            override fun findVlc(): String? = null
            override fun isVlcDir(dir: String) = false
        }
        private val media = MediaTools(settings, locator) { _, _, _, _, _ -> ToolExec.CannotStart("not in this test") }
        val tasks = MediaTasks(InProcessRenderQueue(fs, media, scope, inProcess = { mapOf(VoiceRemovalJob.KIND to split) }), scope)
        val removals = VoiceRemovals(OnDeviceModelStore(fs, "/app/models", Files(fs)), { catalog }, null, scope)
        fun model(scope: CoroutineScope, probe: suspend (String) -> MediaInfo? = { MediaInfo(65_000, null, null, null, null, "aac") }) =
            VoiceSplitModel(session, fs, dashboard, picker, tasks, removals, null, scope, probe)
    }

    @Test fun pickDownloadSeparateAndBothFilesAreReady(): Unit = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val w = World(scope = scope, catalog = catalog, files = listOf("/in/My song.m4a"))
            w.fs.createDirectories("/in"); w.fs.writeDurably("/in/My song.m4a", ByteArray(2_000))
            val model = w.model(scope)
            assertTrue(model.offered)
            model.start()!!.join()
            val open = assertNotNull(w.session.open, model.state.value.toString())
            assertEquals(Mode.VOICE_AUDIO, open.project.mode)
            assertEquals(VoiceTool.TASK_SPLIT, open.project.voice?.task)
            val source = assertNotNull(open.project.voice?.source)
            assertTrue(source.file.startsWith("source/"), source.file)
            assertEquals(65_000, source.durationMs)

            assertIs<VoiceRemovalStatus.NeedsDownload>(w.removals.status.value)
            assertNull(model.split(), "nothing to run before the models are here")
            w.removals.download()!!.join()
            assertEquals(VoiceRemovalStatus.Ready, w.removals.status.value)

            val run = assertNotNull(model.split())
            assertEquals(VoiceRemovalJob.KIND, run.kind)
            assertTrue(run.output.startsWith("${open.dir}/${VoiceRemovalJob.DIR}/") && run.output.endsWith("-music.m4a"), run.output)
            withTimeout(10_000) { while (w.tasks.forOutput(run.output)?.state?.finished != true) delay(10) }
            assertIs<RenderState.Done>(w.tasks.forOutput(run.output)!!.state)
            val (music, voices) = assertNotNull(model.ready())
            assertEquals(run.output, music)
            assertEquals("voice", w.fs.read(voices).decodeToString())
            assertEquals(1, w.split.runs)

            val again = assertNotNull(model.split())
            assertEquals(run.id, again.id, "no new run: no Jobs row, no notification")
            withTimeout(10_000) { while (w.tasks.forOutput(again.output)?.state?.finished != true) delay(10) }
            assertEquals(1, w.split.runs, "the same file with the same models is not separated again")
            assertNotNull(model.ready())

            w.fs.createDirectories("/trash"); w.fs.atomicMove(voices, "/trash/voices.m4a")
            val redo = assertNotNull(model.split())
            withTimeout(10_000) { while (w.tasks.forOutput(redo.output)?.state?.finished != true) delay(10) }
            assertEquals(2, w.split.runs, "a music file without its voices is made again")
            assertNotNull(model.ready())
        } finally {
            scope.cancel()
        }
    }

    @Test fun fileWithoutSoundCreatesNothing() = runBlocking {
        val w = World(scope = MainScope(), catalog = catalog, files = listOf("/in/silent.mp4"))
        val model = w.model(MainScope()) { MediaInfo(5_000, 640, 360, 25.0, "h264", null) }
        model.start()!!.join()
        assertNull(w.session.open)
        assertEquals(UiText.VA_NO_SOUND, model.state.value.notice?.key)
    }

    @Test fun theChooserOffersItOnlyWithOnDeviceVoiceRemoval() = runDesktopComposeUiTest(width = 412, height = 1400) {
        val w = World(scope = MainScope(), catalog = catalog)
        val none = World(scope = MainScope(), catalog = OnDeviceCatalog())
        val model = VoiceAudioModel(w.session, w.dashboard, ToolsConfig(), MainScope())
        val on = w.model(MainScope())
        val off = none.model(MainScope())
        assertFalse(off.offered)
        var offered by mutableStateOf(true)
        setContent { VoiceAudioScreen(model, w.session, onBack = {}, split = if (offered) on else off) }
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("voice-task-text").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("voice-task-split").assertExists()
        offered = false
        waitForIdle()
        onNodeWithTag("voice-task-split").assertDoesNotExist()
    }

    @Test fun splitStepDownloadsThenSeparatesAndShowsBothFiles() = runDesktopComposeUiTest(width = 412, height = 1400) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val w = World(scope = scope, catalog = catalog)
            val dir = "/p/Song.autoflow"
            val created = (w.store.create(dir, "Song", Mode.VOICE_AUDIO) as CoreResult.Ok).value
            w.fs.writeDurably("$dir/source/song.m4a", ByteArray(2_000))
            w.current.set(OpenProject(dir, (w.store.save(dir, created.copy(voice = VoiceTool(task = VoiceTool.TASK_SPLIT,
                source = SourceVideo("source/song.m4a", 2_000, 65_000)))) as CoreResult.Ok).value))
            val split = w.model(MainScope())
            val model = VoiceAudioModel(w.session, w.dashboard, ToolsConfig(), MainScope())
            setContent { VoiceAudioScreen(model, w.session, onBack = {}, split = split) }
            waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("voice-split-file").fetchSemanticsNodes().isNotEmpty() }
            onNode(hasText("song.m4a", substring = true)).assertExists()
            // The models and their licences (UVR credited) sit behind the card's ⓘ.
            onNode(hasText("UVR-MDX-Net 9482 · MIT (credit: Ultimate Vocal Remover)", substring = true)).assertDoesNotExist()
            onNodeWithTag("voice-split-removal-models-info").performMouseInput { click() }
            onNode(hasText("UVR-MDX-Net 9482 · MIT (credit: Ultimate Vocal Remover)", substring = true) and hasAnyAncestor(hasTestTag("info-dialog"))).assertExists()
            onNodeWithTag("info-close").performMouseInput { click() }
            onNodeWithTag("voice-split-run").assertIsNotEnabled()
            onNodeWithTag("voice-split-removal-download").performMouseInput { click() }
            waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("voice-split-removal-ready").fetchSemanticsNodes().isNotEmpty() }
            onNodeWithTag("voice-split-run").assertIsEnabled().performMouseInput { click() }
            waitUntil(timeoutMillis = 10_000) { onAllNodesWithTag("voice-split-result").fetchSemanticsNodes().isNotEmpty() }
            onNodeWithTag("voice-split-music").assertExists()
            onNodeWithTag("voice-split-voices").assertExists()
            onNodeWithTag("voice-split-music-folder").assertExists() // no FileShare here: Open folder
            assertEquals(1, w.split.runs)
        } finally {
            scope.cancel()
        }
    }
}
