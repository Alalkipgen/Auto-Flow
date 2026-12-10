package io.github.alalkipgen.autoflow.android.render

import io.github.alalkipgen.autoflow.ai.fake.FakeTtsProvider
import io.github.alalkipgen.autoflow.android.ai.WorkManagerAiJobRunner
import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.getOrNull
import io.github.alalkipgen.autoflow.core.config.ToolsConfig
import io.github.alalkipgen.autoflow.core.dubbing.DubRules
import io.github.alalkipgen.autoflow.core.model.ArtifactKind
import io.github.alalkipgen.autoflow.core.model.CoreJson
import io.github.alalkipgen.autoflow.core.model.SourceVideo
import io.github.alalkipgen.autoflow.core.model.SubtitlesTool
import io.github.alalkipgen.autoflow.core.recap.AiJobExecutor
import io.github.alalkipgen.autoflow.core.recap.AiJobKind
import io.github.alalkipgen.autoflow.core.recap.AiJobStore
import io.github.alalkipgen.autoflow.core.recap.Lexicon
import io.github.alalkipgen.autoflow.core.recap.RpmPacer
import io.github.alalkipgen.autoflow.core.recap.VoiceLock
import io.github.alalkipgen.autoflow.core.store.ArtifactStore
import io.github.alalkipgen.autoflow.core.store.ProjectStore
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleCue
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleDoc
import io.github.alalkipgen.autoflow.media.audio.DubMixer
import io.github.alalkipgen.autoflow.media.probe.MediaProbe
import io.github.alalkipgen.autoflow.media.render.FfmpegRunner
import io.github.alalkipgen.autoflow.media.render.RenderJobRunner
import io.github.alalkipgen.autoflow.media.render.RenderState
import io.github.alalkipgen.autoflow.media.tool.ToolExec
import io.github.alalkipgen.autoflow.media.tool.ToolRunner
import io.github.alalkipgen.autoflow.platform.FilePicker
import io.github.alalkipgen.autoflow.platform.JvmFs
import io.github.alalkipgen.autoflow.platform.PlatformResult
import io.github.alalkipgen.autoflow.ui.dubbing.DubExportModel
import io.github.alalkipgen.autoflow.ui.dubbing.DubScriptModel
import io.github.alalkipgen.autoflow.ui.dubbing.DubSpeakJob
import io.github.alalkipgen.autoflow.ui.dubbing.DubVoiceModel
import io.github.alalkipgen.autoflow.ui.jobs.RecapJobProcessor
import io.github.alalkipgen.autoflow.ui.media.MediaTasks
import io.github.alalkipgen.autoflow.ui.projects.CurrentProject
import io.github.alalkipgen.autoflow.ui.projects.DashboardModel
import io.github.alalkipgen.autoflow.ui.projects.OpenProject
import io.github.alalkipgen.autoflow.ui.projects.ProjectIndex
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import io.github.alalkipgen.autoflow.ui.settings.SettingsStore
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/**
 * The Android run of Dubbing, on fakes — the same flow as the desktop
 * `DubbingEndToEndTest` from the translated lines on. A Dubbing project with its film and Burmese lines → Dub script →
 * Approve → Voice: Speak every line on the one "ai" chain ([WorkManagerAiJobRunner]) run by the worker's
 * [AiJobExecutor] → Export: each step a job file on the WorkManager queue, run one after another by [RenderJobRunner]
 * (what [RenderWorker] runs) with a recording ffmpeg: the voice stems read every take, the last command reads the
 * film and the voice track and writes the dubbed `.mp4` in `exports/`. WorkManager and the real Android ffmpeg need a device.
 */
class DubbingAndroidGraphTest {
    private val root = tempDir()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @AfterTest fun cleanUp() { scope.cancel(); root.deleteRecursively() }

    private val picker = object : FilePicker {
        override suspend fun pickFolder(title: String, startDir: String?): PlatformResult<String?> = PlatformResult.Ok(null)
        override suspend fun pickFiles(title: String, extensions: Set<String>, multiple: Boolean, startDir: String?): PlatformResult<List<String>> =
            PlatformResult.Ok(emptyList())
    }

    /** WorkManager as the queue sees it: stored at once; the test finishes each work with what the worker returned. */
    private class Work : RenderWork {
        val appended = mutableListOf<UUID>()
        val states = ConcurrentHashMap<UUID, MutableStateFlow<RenderState?>>()
        override fun append(id: UUID, openActivity: String?, done: (Throwable?) -> Unit) {
            synchronized(appended) { appended += id }
            done(null)
        }
        override fun observe(id: UUID): Flow<RenderState?> = states.getOrPut(id) { MutableStateFlow(RenderState.Queued) }
        override suspend fun unfinished(): Set<String> = emptySet()
    }

    private class Tools : ToolRunner {
        val ffmpeg = mutableListOf<List<String>>()
        override suspend fun run(command: List<String>, workDir: String, timeoutMs: Long, keepOutput: Boolean, onLine: (String) -> Unit): ToolExec {
            // The Sync check's read-back of the finished video: nothing to say here.
            if (command[0] == "ffprobe") return ToolExec.Done(0, "", emptyList(), 5, false)
            ffmpeg += command
            val out = command.last()
            if (out != "-") File(out).let { if (it.isAbsolute) it else File(workDir, out) }.apply { parentFile?.mkdirs(); writeBytes(ByteArray(1_000)) }
            return ToolExec.Done(0, "", emptyList(), 5, false)
        }
    }

    private fun inDir(dir: String, path: String): String = File(path).let { if (it.isAbsolute) it else File(dir, path) }.canonicalPath

    @Test fun dubbingReachesTheAndroidRenderAsStemsThenOneExportOverTheFilmAndTheVoices() = runBlocking {
        val fs = JvmFs()
        val store = ProjectStore(fs)
        val current = CurrentProject()
        val index = ProjectIndex(fs, File(root, "index.json").path)
        val settings = SettingsStore(fs, File(root, "settings.json").path)
        val dashboard = DashboardModel(fs, store, index, settings, picker, current, projectsHome = File(root, "projects").path)
        val session = ProjectSession(fs, store, index, current)
        val config = ToolsConfig()

        // Home → Dubbing: the project with its film and the translated lines (Transcribe / Translate as in the Subtitles run).
        assertTrue(dashboard.createDubbing(File(root, "projects").path, "Rain film"))
        val dir = session.open!!.dir
        File(dir, "source").mkdirs()
        File(dir, "source/movie.mp4").writeBytes(ByteArray(9_000))
        val doc = SubtitleDoc(source = "srt", nextId = 4, cues = listOf(
            SubtitleCue("c1", 1_000, 3_000, "We have to leave tonight.", textMy = "ဒီည ထွက်သွားရမယ်။"),
            SubtitleCue("c2", 4_500, 6_500, "Before the rain starts.", textMy = "မိုးမရွာခင် သွားရမယ်။"),
            SubtitleCue("c3", 8_000, 10_000, "Trust me.", textMy = "ငါ့ကို ယုံပါ")))
        val st = (ArtifactStore(fs, dir).put(CoreJson.encodeToString(SubtitleDoc.serializer(), doc).encodeToByteArray(), ArtifactKind.SUBTITLES, "json")
            as CoreResult.Ok).value.id
        val video = SourceVideo("source/movie.mp4", 9_000, 12_000, 640, 360, 25.0, true)
        current.set(OpenProject(dir, (store.save(dir, session.open!!.project.copy(subtitles = SubtitlesTool(video = video, current = st))) as CoreResult.Ok).value))

        // Dub script → Approve.
        val script = DubScriptModel(session, fs, config)
        script.open()
        assertTrue(script.approve())

        // Voice: Speak every line on the "ai" chain; the worker's executor runs the job.
        val tts = FakeTtsProvider()
        val speak = DubSpeakJob(session, fs, tts, config)
        val jobs = AiJobStore(fs, File(root, "ai-jobs").path)
        val chain = mutableListOf<String>()
        val runner = WorkManagerAiJobRunner(jobs, { chain += it }, scope)
        val voice = DubVoiceModel(session, speak, runner, scope, config, models = listOf("tts-a"))
        voice.setLock(VoiceLock("gemini", "tts-a", "Charon", "my"))
        assertNull(voice.ask())
        assertEquals(3, voice.state.value.confirm?.lines?.size, voice.state.value.notice.toString())
        voice.start()
        withTimeout(10_000) { while (chain.isEmpty()) delay(10) }
        val id = chain.single()
        assertEquals(AiJobKind.DUB_TTS, jobs.load(id)!!.kind)
        assertEquals(0, tts.calls, "nothing is spoken until the worker runs")
        assertEquals(AiJobExecutor.Outcome.Done, AiJobExecutor(jobs, RecapJobProcessor({ null }, { null }, { null }, { null }, { speak }),
            pacer = { RpmPacer(6_000) }).run(id))
        runner.refresh()
        assertEquals(3, tts.calls)
        val tool = (store.open(dir) as CoreResult.Ok).value.dubbing!!
        current.set(OpenProject(dir, (store.open(dir) as CoreResult.Ok).value))
        assertTrue(DubRules.isApproved(tool, doc) && doc.cues.all { DubRules.currentTake(tool, it, Lexicon.EMPTY) != null }, "every line has its take")

        // Export → the WorkManager queue; the worker runs each job, one after another.
        val renderJobs = RenderJobs(File(root, "render-jobs"))
        val work = Work()
        val export = DubExportModel(session, fs, MediaTasks(WorkManagerRenderQueue(renderJobs, work, "screen", scope), scope), scope, config = config)
        assertNotNull(export.start(doc), export.state.value.notice.toString())
        val tools = Tools()
        val worker = RenderJobRunner(JvmFs(), FfmpegRunner(tools, "ffmpeg"), MediaProbe(tools, "ffprobe"))
        val ran = mutableListOf<String>()
        withTimeout(30_000) {
            while (export.state.value.busy) {
                val next = synchronized(work.appended) { work.appended.firstOrNull { it.toString() !in ran } }
                if (next == null) { delay(20); continue }
                ran += next.toString()
                val job = renderJobs.read(next.toString())
                work.states.getOrPut(next) { MutableStateFlow(RenderState.Queued) }.value = worker.run(job)
            }
        }
        val kinds = ran.map { renderJobs.read(it).mediaTask!!.kind }
        assertEquals(listOf(DubMixer.AUDIO, DubMixer.EXPORT), kinds.takeLast(2), kinds.toString())
        assertTrue(kinds.dropLast(2).all { it == DubMixer.STEM || it == DubMixer.VOICE } && kinds.size >= 4, kinds.toString())
        val takes = doc.cues.map { c -> File(dir, ArtifactStore.ARTIFACTS_DIR + "/" + ArtifactStore(fs, dir).get(DubRules.currentTake(tool, c, Lexicon.EMPTY)!!.au).getOrNull()!!.file).canonicalPath }
        val inputs = tools.ffmpeg.dropLast(1).flatMap { cmd -> cmd.zipWithNext().filter { it.first == "-i" }.map { inDir(dir, it.second) } }
        assertTrue(takes.all { it in inputs }, "every take is read by the voice steps: $inputs")
        val last = tools.ffmpeg.last()
        val lastInputs = last.zipWithNext().filter { it.first == "-i" }.map { it.second }
        assertEquals(inDir(dir, "source/movie.mp4"), inDir(dir, lastInputs.first()), last.toString())
        val path = assertNotNull(export.done(), export.current()?.state.toString())
        assertTrue(File(path).isFile && File(path).parentFile?.name == "exports" && "-dub-" in File(path).name, path)
        assertTrue(File(dir, "exports").list()!!.none { ".part" in it })
        println("DubbingAndroidGraphTest: ${kinds.size} jobs $kinds, export ${File(path).name}")
    }
}
