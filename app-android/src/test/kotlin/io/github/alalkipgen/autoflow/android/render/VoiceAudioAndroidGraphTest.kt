package io.github.alalkipgen.autoflow.android.render

import io.github.alalkipgen.autoflow.ai.fake.FakeTtsProvider
import io.github.alalkipgen.autoflow.android.ai.WorkManagerAiJobRunner
import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.config.ToolsConfig
import io.github.alalkipgen.autoflow.core.model.VoiceTool
import io.github.alalkipgen.autoflow.core.recap.AiJobExecutor
import io.github.alalkipgen.autoflow.core.recap.AiJobKind
import io.github.alalkipgen.autoflow.core.recap.AiJobStore
import io.github.alalkipgen.autoflow.core.recap.Lexicon
import io.github.alalkipgen.autoflow.core.recap.RpmPacer
import io.github.alalkipgen.autoflow.core.recap.VoiceLock
import io.github.alalkipgen.autoflow.core.store.ProjectStore
import io.github.alalkipgen.autoflow.core.voice.VoiceTakes
import io.github.alalkipgen.autoflow.media.audio.VideoSound
import io.github.alalkipgen.autoflow.media.audio.VoiceJoin
import io.github.alalkipgen.autoflow.media.probe.MediaInfo
import io.github.alalkipgen.autoflow.media.probe.MediaProbe
import io.github.alalkipgen.autoflow.media.render.FfmpegRunner
import io.github.alalkipgen.autoflow.media.render.RenderJobRunner
import io.github.alalkipgen.autoflow.media.render.RenderState
import io.github.alalkipgen.autoflow.media.tool.ToolExec
import io.github.alalkipgen.autoflow.media.tool.ToolRunner
import io.github.alalkipgen.autoflow.platform.FilePicker
import io.github.alalkipgen.autoflow.platform.JvmFs
import io.github.alalkipgen.autoflow.platform.PlatformResult
import io.github.alalkipgen.autoflow.ui.jobs.RecapJobProcessor
import io.github.alalkipgen.autoflow.ui.media.MediaTasks
import io.github.alalkipgen.autoflow.ui.projects.CurrentProject
import io.github.alalkipgen.autoflow.ui.projects.DashboardModel
import io.github.alalkipgen.autoflow.ui.projects.OpenProject
import io.github.alalkipgen.autoflow.ui.projects.ProjectIndex
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import io.github.alalkipgen.autoflow.ui.settings.SettingsStore
import io.github.alalkipgen.autoflow.ui.voice.ADD
import io.github.alalkipgen.autoflow.ui.voice.VideoSoundModel
import io.github.alalkipgen.autoflow.ui.voice.VoiceExportModel
import io.github.alalkipgen.autoflow.ui.voice.VoiceSpeakJob
import io.github.alalkipgen.autoflow.ui.voice.VoiceSpeakModel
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
 * S-2d (PLAN Track S, Phase 15 F6): the Android run of Voice & Audio, on fakes — the same flow as the desktop
 * `VoiceAudioEndToEndTest`. Text → Speak every part on the one "ai" chain ([WorkManagerAiJobRunner]) run by the
 * worker's [AiJobExecutor] → Save wav (joined in the app) → Save m4a: a job file on the WorkManager queue run by
 * [RenderJobRunner] (what [RenderWorker] runs) with a recording ffmpeg: one command from the joined voice to the `.m4a`
 * in `exports/`. Then Video sound: the film and the voice → Add on top → one command over both that copies the picture.
 */
class VoiceAudioAndroidGraphTest {
    private val root = tempDir()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @AfterTest fun cleanUp() { scope.cancel(); root.deleteRecursively() }

    private class Picker : FilePicker {
        var files = emptyList<String>()
        override suspend fun pickFolder(title: String, startDir: String?): PlatformResult<String?> = PlatformResult.Ok(null)
        override suspend fun pickFiles(title: String, extensions: Set<String>, multiple: Boolean, startDir: String?): PlatformResult<List<String>> =
            PlatformResult.Ok(files)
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
            ffmpeg += command
            val out = command.last()
            if (out != "-") File(out).let { if (it.isAbsolute) it else File(workDir, out) }.apply { parentFile?.mkdirs(); writeBytes(ByteArray(1_000)) }
            return ToolExec.Done(0, "", emptyList(), 5, false)
        }
    }

    private fun inDir(dir: String, path: String): String = File(path).let { if (it.isAbsolute) it else File(dir, path) }.canonicalPath
    private fun inputs(cmd: List<String>) = cmd.zipWithNext().filter { it.first == "-i" }.map { it.second }

    @Test fun voiceAndVideoSoundReachTheAndroidRenderAsOneCommandEach() = runBlocking {
        val fs = JvmFs()
        val store = ProjectStore(fs)
        val current = CurrentProject()
        val index = ProjectIndex(fs, File(root, "index.json").path)
        val settings = SettingsStore(fs, File(root, "settings.json").path)
        val picker = Picker()
        val dashboard = DashboardModel(fs, store, index, settings, picker, current, projectsHome = File(root, "projects").path)
        val session = ProjectSession(fs, store, index, current)
        val config = ToolsConfig(tts = ToolsConfig.Tts(maxCharsPerPart = 30))
        val renderJobs = RenderJobs(File(root, "render-jobs"))
        val work = Work()
        val tasks = MediaTasks(WorkManagerRenderQueue(renderJobs, work, "screen", scope), scope)
        val export = VoiceExportModel(session, fs, tasks, config, null, scope)
        val tools = Tools()
        val worker = RenderJobRunner(JvmFs(), FfmpegRunner(tools, "ffmpeg"), MediaProbe(tools, "ffprobe"))

        /** The worker: runs the one new job file and returns its command. */
        suspend fun runNext(): Pair<String, List<String>> {
            val id = withTimeout(10_000) {
                var next: UUID? = null
                while (next == null) { next = synchronized(work.appended) { work.appended.lastOrNull() }; if (next == null) delay(10) }
                next
            }
            synchronized(work.appended) { work.appended.remove(id) }
            val job = renderJobs.read(id.toString())
            val before = tools.ffmpeg.size
            work.states.getOrPut(id) { MutableStateFlow(RenderState.Queued) }.value = worker.run(job).also { assertIs<RenderState.Done>(it, it.toString()) }
            assertEquals(before + 1, tools.ffmpeg.size, "one command")
            return job.mediaTask!!.kind to tools.ffmpeg.last()
        }

        // Home → Voice & Audio → Text: the project with three parts.
        val plan = VoiceTakes.plan(VoiceTool(task = VoiceTool.TASK_TEXT, text = "The rain starts at dawn.\nWe leave before it.\nTrust me on this one.",
            lock = VoiceLock("gemini", "tts-a", "Charon", "my")), config.tts.maxCharsPerPart, Lexicon.EMPTY)
        assertTrue(dashboard.createVoice(File(root, "projects").path, "Voice", plan))
        val dir = session.open!!.dir
        assertEquals(3, session.open!!.project.voice!!.parts.size)

        // Speak every part on the "ai" chain; the worker's executor runs the job.
        val tts = FakeTtsProvider()
        val speak = VoiceSpeakJob(session, fs, tts, config)
        val jobs = AiJobStore(fs, File(root, "ai-jobs").path)
        val chain = mutableListOf<String>()
        val runner = WorkManagerAiJobRunner(jobs, { chain += it }, scope)
        val model = VoiceSpeakModel(session, speak, runner, scope)
        assertNull(model.ask())
        assertEquals(3, model.state.value.confirm?.parts?.size, model.state.value.notice.toString())
        model.start()
        withTimeout(10_000) { while (chain.isEmpty()) delay(10) }
        val id = chain.single()
        assertEquals(AiJobKind.TEXT_TTS, jobs.load(id)!!.kind)
        assertEquals(0, tts.calls, "nothing is spoken until the worker runs")
        assertEquals(AiJobExecutor.Outcome.Done, AiJobExecutor(jobs, RecapJobProcessor({ null }, { null }, { null }, { speak }),
            pacer = { RpmPacer(6_000) }).run(id))
        runner.refresh()
        assertEquals(3, tts.calls)
        current.set(OpenProject(dir, (store.open(dir) as CoreResult.Ok).value))
        assertTrue(session.open!!.project.voice!!.parts.all { it.take != null }, "every part voiced")

        // Save wav (in the app), then Save m4a: one job file → one command from the joined voice to the m4a.
        val wav = assertNotNull(export.saveWav(), export.state.value.notice.toString())
        assertTrue(File(wav).isFile && File(wav).parentFile?.name == "exports", wav)
        val run = assertNotNull(export.saveM4a(), export.state.value.notice.toString())
        assertEquals(VoiceJoin.VOICE_M4A, run.kind)
        val (kind, m4a) = runNext()
        assertEquals(VoiceJoin.VOICE_M4A, kind)
        val joined = session.open!!.project.voice!!.joined!!
        assertTrue(inputs(m4a).single().let { inDir(dir, it) }.contains(joined.value), "reads the joined voice: $m4a")
        val saved = assertNotNull(withTimeout(10_000) { var r: String? = null; while (r == null) { r = export.ready(); if (r == null) delay(20) }; r })
        assertTrue(saved.endsWith(".m4a") && File(saved).isFile && File(saved).parentFile?.name == "exports", saved)

        // Video sound: the film, then Add the voice on top at 4 s → one command over both; the picture is copied.
        val film = File(root, "Rain film.mp4").apply { writeBytes(ByteArray(9_000)) }
        val video = VideoSoundModel(session, fs, dashboard, picker, tasks, export, config, scope,
            { MediaInfo(12_000, 640, 360, 25.0, "h264", "aac") })
        picker.files = listOf(film.path)
        video.start()!!.join()
        val vdir = session.open!!.dir
        assertNotNull(session.open!!.project.voice?.source, video.state.value.notice.toString())
        picker.files = listOf(wav)
        video.setAction(ADD)
        video.pickSound()!!.join()
        video.setStart(4_000)
        video.save()!!.join()
        val (addKind, add) = runNext()
        assertEquals(VideoSound.ADD, addKind)
        val sound = assertNotNull(video.state.value.sound, video.state.value.notice.toString())
        assertEquals(listOf(session.open!!.project.voice!!.source!!.file, sound).map { inDir(vdir, it) }, inputs(add).map { inDir(vdir, it) }, add.toString())
        assertTrue(add.zipWithNext().any { it == "-c:v" to "copy" } && add.any { "adelay=4000" in it }, add.toString())
        val out = assertNotNull(withTimeout(10_000) { var r: String? = null; while (r == null) { r = export.ready()?.takeIf { "-added-" in it }; if (r == null) delay(20) }; r })
        assertTrue(out.endsWith(".mp4") && File(out).isFile, out)
        assertTrue(File(vdir, "exports").list()!!.none { ".part" in it } && File(dir, "exports").list()!!.none { ".part" in it })
        println("VoiceAudioAndroidGraphTest: ${File(saved).name}, ${File(out).name}")
    }
}
