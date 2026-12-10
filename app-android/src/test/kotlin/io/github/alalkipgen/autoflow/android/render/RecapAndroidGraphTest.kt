package io.github.alalkipgen.autoflow.android.render

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.JsonSchema
import io.github.alalkipgen.autoflow.ai.TextProvider
import io.github.alalkipgen.autoflow.ai.fake.FakeTtsProvider
import io.github.alalkipgen.autoflow.ai.recap.RecapScriptGenerator
import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.recap.RecapMovie
import io.github.alalkipgen.autoflow.core.recap.RecapScene
import io.github.alalkipgen.autoflow.core.recap.RecapStyle
import io.github.alalkipgen.autoflow.core.store.ProjectStore
import io.github.alalkipgen.autoflow.media.probe.MediaProbe
import io.github.alalkipgen.autoflow.media.render.BatteryReader
import io.github.alalkipgen.autoflow.media.render.BatteryReading
import io.github.alalkipgen.autoflow.media.render.FfmpegRunner
import io.github.alalkipgen.autoflow.media.render.Quality
import io.github.alalkipgen.autoflow.media.render.RenderJobRunner
import io.github.alalkipgen.autoflow.media.render.RenderState
import io.github.alalkipgen.autoflow.media.tool.ToolExec
import io.github.alalkipgen.autoflow.media.tool.ToolRunner
import io.github.alalkipgen.autoflow.platform.FilePicker
import io.github.alalkipgen.autoflow.platform.JvmFs
import io.github.alalkipgen.autoflow.platform.PlatformResult
import io.github.alalkipgen.autoflow.ui.export.ExportModel
import io.github.alalkipgen.autoflow.ui.export.RecapFrames
import io.github.alalkipgen.autoflow.ui.projects.CurrentProject
import io.github.alalkipgen.autoflow.ui.projects.DashboardModel
import io.github.alalkipgen.autoflow.ui.projects.OpenProject
import io.github.alalkipgen.autoflow.ui.projects.ProjectIndex
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import io.github.alalkipgen.autoflow.ui.recap.RecapModel
import io.github.alalkipgen.autoflow.ui.settings.SettingsStore
import java.io.File
import java.util.UUID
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
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

/**
 * The Android run of Movie Recap, on fakes — the same flow as the desktop `RecapEndToEndTest` up
 * to the render graph. Home → Quick Recap → the film (set directly: the bundled ffprobe is not on the JVM) → ✨ Write
 * script (fake Gemini) → Approve → Speak all (fake TTS) → Export to the WorkManager queue → the job file the
 * [RenderWorker] reads → [RenderJobRunner] (what the worker runs) with a recording ffmpeg/ffprobe: the command reads
 * the film and every take and writes the part file, then the `.mp4` and the Burmese `.srt`. WorkManager itself and the
 * real Android ffmpeg need a device and are not exercised here.
 */
class RecapAndroidGraphTest {
    private val root = tempDir()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @AfterTest fun cleanUp() { scope.cancel(); root.deleteRecursively() }

    private val picker = object : FilePicker {
        override suspend fun pickFolder(title: String, startDir: String?): PlatformResult<String?> = PlatformResult.Ok(null)
        override suspend fun pickFiles(title: String, extensions: Set<String>, multiple: Boolean, startDir: String?): PlatformResult<List<String>> =
            PlatformResult.Ok(emptyList())
    }

    private class Gemini : TextProvider {
        var calls = 0
        override suspend fun json(prompt: String, schema: JsonSchema, system: String?): AiResult<JsonElement> {
            calls++
            val scenes = Regex("""(?m)^scene (\d+):""").findAll(prompt).map { it.groupValues[1].toInt() }.toList()
            return AiResult.Ok(Json.parseToJsonElement("""{"segments":[${scenes.joinToString(",") { """{"scene":$it,"textMy":"ဇာတ်ကွက် $it"}""" }}]}"""))
        }
    }

    /** WorkManager as the queue sees it: stored at once. */
    private class Work : RenderWork {
        val appended = mutableListOf<UUID>()
        override fun append(id: UUID, openActivity: String?, done: (Throwable?) -> Unit) { appended += id; done(null) }
        override fun observe(id: UUID): Flow<RenderState?> = MutableStateFlow(RenderState.Queued)
        override suspend fun unfinished(): Set<String> = emptySet()
    }

    /** The bundled ffprobe / ffmpeg as [RenderJobRunner] sees them: ffprobe answers for the film; ffmpeg writes its output. */
    private class Tools : ToolRunner {
        val ffmpeg = mutableListOf<List<String>>()
        override suspend fun run(command: List<String>, workDir: String, timeoutMs: Long, keepOutput: Boolean, onLine: (String) -> Unit): ToolExec {
            if (command.first() == "ffprobe") return ToolExec.Done(0, if (command.last().endsWith(".wav")) TAKE else FILM, emptyList(), 1, false)
            ffmpeg += command
            val out = command.last()
            if (out != "-") File(out).let { if (it.isAbsolute) it else File(workDir, out) }.apply { parentFile?.mkdirs(); writeBytes(ByteArray(1_000)) }
            return ToolExec.Done(0, "", emptyList(), 5, false)
        }
    }

    @Test fun quickRecapReachesTheAndroidRenderAsOneCommandOverTheFilmAndEveryTake() = runBlocking {
        val fs = JvmFs()
        val store = ProjectStore(fs)
        val current = CurrentProject()
        val index = ProjectIndex(fs, File(root, "index.json").path)
        val settings = SettingsStore(fs, File(root, "settings.json").path)
        val dashboard = DashboardModel(fs, store, index, settings, picker, current, projectsHome = File(root, "projects").path)
        val session = ProjectSession(fs, store, index, current)
        fun recap() = session.open!!.project.recap!!

        // Home → Quick Recap → 1 min · Plain; the film is in (three 4 s scenes, all picked).
        assertTrue(dashboard.createQuickRecap(60_000, RecapStyle.PLAIN))
        val dir = session.open!!.dir
        File(dir, "source").mkdirs()
        File(dir, "source/movie.mp4").writeBytes(ByteArray(9_000))
        val scenes = listOf(RecapScene(0, 4_000, picked = true), RecapScene(4_000, 8_000, picked = true), RecapScene(8_000, 12_000, picked = true))
        val withMovie = recap().copy(movie = RecapMovie("source/movie.mp4", 9_000, 12_000, 640, 360, hasAudio = true), scenes = scenes)
        current.set(OpenProject(dir, (store.save(dir, session.open!!.project.copy(recap = withMovie)) as CoreResult.Ok).value))

        val gemini = Gemini()
        val tts = FakeTtsProvider()
        val m = RecapModel(session, fs, null, null, scope, RecapScriptGenerator(gemini), tts = tts)
        m.refresh()
        m.setSummary("စက်ရုပ်သုံးကောင် ရန်ဖြစ်တယ်")
        m.writeScript()!!.join()
        val story = assertNotNull(m.state.value.story, m.state.value.message)
        assertEquals(3, story.blocks.size)
        assertTrue(m.approveScript())
        m.speakAll(confirmed = true)!!.join()
        assertEquals(3, tts.calls)

        // Export → the WorkManager queue saves the job file and appends the worker.
        val jobs = RenderJobs(File(root, "render-jobs"))
        val work = Work()
        val export = ExportModel(session, settings, fs, WorkManagerRenderQueue(jobs, work, "screen", scope), null,
            BatteryReader { BatteryReading(80, charging = true) }, scope)
        export.refresh()
        val ready = assertNotNull(export.state.value.recap)
        assertNull(ready.blocker, ready.blocker)
        assertEquals(3, ready.voiced)
        export.render(Quality.EXPORT)
        val id = work.appended.single().toString()
        val job = jobs.read(id)
        assertEquals("exports/export", job.outputName)
        val desktop = assertNotNull(RecapFrames(session, settings, fs).job(session.open!!, Quality.EXPORT, null, "exports/export", job.title))
        assertEquals(desktop.graph, job.graph, "the Android job carries the same graph the desktop renders")
        assertEquals(listOf("source/movie.mp4"), job.graph.clips.map { it.source }.distinct())
        val cues = assertNotNull(job.graph.voice).cues
        assertEquals(3, cues.size)
        assertTrue(cues.all { File(dir, it.file).isFile }, cues.toString())
        assertTrue((1..3).all { "ဇာတ်ကွက် $it" in job.srt.orEmpty() }, job.srt)

        // What RenderWorker runs with the job: one ffmpeg command over the film and every take, into the part file.
        val tools = Tools()
        val state = RenderJobRunner(JvmFs(), FfmpegRunner(tools, "ffmpeg"), MediaProbe(tools, "ffprobe")).run(job)
        val done = assertIs<RenderState.Done>(state, state.toString())
        // The render into its part file (the drift probes after it write only their own scratch files).
        val render = tools.ffmpeg.last { it.last().endsWith(".part.mp4") }
        val inputs = render.zipWithNext().filter { it.first == "-i" }.map { File(it.second).canonicalPath }
        assertTrue(File(dir, "source/movie.mp4").canonicalPath in inputs, inputs.toString())
        assertTrue(cues.all { File(dir, it.file).canonicalPath in inputs }, "every take is an input: $inputs")
        assertTrue("-filter_complex" in render || "-filter_complex_script" in render, render.toString())
        assertEquals(File(dir, "exports/export.part.mp4").canonicalPath, File(render.last()).canonicalPath)
        assertEquals(File(dir, "exports/export.mp4").canonicalPath, File(done.output).canonicalPath)
        assertTrue(File(done.output).isFile && !File(dir, "exports/export.part.mp4").exists())
        assertTrue((1..3).all { "ဇာတ်ကွက် $it" in File(dir, "exports/export.srt").readText() })
        println("RecapAndroidGraphTest: ${render.size} args, inputs $inputs")
    }

    private companion object {
        const val FILM = """{"streams":[{"index":0,"codec_type":"video","codec_name":"h264","width":640,"height":360,"avg_frame_rate":"25/1","r_frame_rate":"25/1","duration":"12.000"},{"index":1,"codec_type":"audio","codec_name":"aac","duration":"12.000"}],"format":{"duration":"12.000"}}"""
        const val TAKE = """{"streams":[{"index":0,"codec_type":"audio","codec_name":"pcm_s16le","duration":"0.600"}],"format":{"duration":"0.600"}}"""
    }
}
