package io.github.alalkipgen.autoflow.android.render

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.JsonSchema
import io.github.alalkipgen.autoflow.ai.TextProvider
import io.github.alalkipgen.autoflow.ai.storyboard.StoryboardGenerator
import io.github.alalkipgen.autoflow.core.lyrics.LyricLine
import io.github.alalkipgen.autoflow.core.lyrics.LyricTimings
import io.github.alalkipgen.autoflow.core.model.Ratio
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
import io.github.alalkipgen.autoflow.ui.handoff.FlowHandoffModel
import io.github.alalkipgen.autoflow.ui.input.InputModel
import io.github.alalkipgen.autoflow.ui.projects.CurrentProject
import io.github.alalkipgen.autoflow.ui.projects.DashboardModel
import io.github.alalkipgen.autoflow.ui.projects.ProjectIndex
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import io.github.alalkipgen.autoflow.ui.settings.SettingsStore
import io.github.alalkipgen.autoflow.ui.storyboard.StoryboardJobs
import io.github.alalkipgen.autoflow.ui.storyboard.StoryboardService
import java.io.File
import java.util.Base64
import java.util.UUID
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonElement

/**
 * The Android run of Music Video, on fakes — the same flow as the desktop
 * `MusicVideoEndToEndTest`. The song, the lyrics and their tapped times → ✎ Write it myself (two shots) → a clip imported
 * and accepted per shot → Export: the job file on the WorkManager queue carries both accepted clips, the song and the
 * lyrics → [RenderJobRunner] (what [RenderWorker] runs) with a recording ffmpeg/ffprobe: one command over both clips and
 * the song into the part file, then `exports/export.mp4`. WorkManager and the real Android ffmpeg need a device.
 */
class MusicVideoAndroidGraphTest {
    private val root = tempDir()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @AfterTest fun cleanUp() { scope.cancel(); root.deleteRecursively() }

    private class Picker : FilePicker {
        var files = emptyList<String>()
        override suspend fun pickFolder(title: String, startDir: String?): PlatformResult<String?> = PlatformResult.Ok(null)
        override suspend fun pickFiles(title: String, extensions: Set<String>, multiple: Boolean, startDir: String?): PlatformResult<List<String>> =
            PlatformResult.Ok(files)
    }

    /** WorkManager as the queue sees it: stored at once. */
    private class Work : RenderWork {
        val appended = mutableListOf<UUID>()
        override fun append(id: UUID, openActivity: String?, done: (Throwable?) -> Unit) { appended += id; done(null) }
        override fun observe(id: UUID): Flow<RenderState?> = MutableStateFlow(RenderState.Queued)
        override suspend fun unfinished(): Set<String> = emptySet()
    }

    /** The bundled ffprobe / ffmpeg as [RenderJobRunner] sees them: ffprobe answers for a clip or the song; ffmpeg writes its output. */
    private class Tools : ToolRunner {
        val ffmpeg = mutableListOf<List<String>>()
        override suspend fun run(command: List<String>, workDir: String, timeoutMs: Long, keepOutput: Boolean, onLine: (String) -> Unit): ToolExec {
            if (command.first() == "ffprobe") return ToolExec.Done(0, if (command.last().endsWith(".wav")) SONG else CLIP, emptyList(), 1, false)
            ffmpeg += command
            val out = command.last()
            if (out != "-") File(out).let { if (it.isAbsolute) it else File(workDir, out) }.apply { parentFile?.mkdirs(); writeBytes(ByteArray(1_000)) }
            return ToolExec.Done(0, "", emptyList(), 5, false)
        }
    }

    @Test fun musicVideoReachesTheAndroidRenderAsOneCommandOverTheClipsAndTheSong() = runBlocking {
        val fs = JvmFs()
        val store = ProjectStore(fs)
        val current = CurrentProject()
        val index = ProjectIndex(fs, File(root, "index.json").path)
        val settings = SettingsStore(fs, File(root, "settings.json").path)
        val font = File(root, "fonts/noto.ttf").apply {
            parentFile.mkdirs()
            writeBytes(Base64.getMimeDecoder().decode(MusicVideoAndroidGraphTest::class.java.getResourceAsStream("/fonts/NotoSansMyanmar-subset.ttf.b64")!!.readBytes()))
        }
        settings.update { it.copy(fontPaths = listOf(font.path)) }
        val picker = Picker()
        val dashboard = DashboardModel(fs, store, index, settings, picker, current, projectsHome = File(root, "projects").path)
        val session = ProjectSession(fs, store, index, current)
        val noAi = object : TextProvider {
            override suspend fun json(prompt: String, schema: JsonSchema, system: String?): AiResult<JsonElement> = error("no AI in Write it myself")
        }
        val lines = listOf("ရွှေရောင် နေဝင်ချိန်", "ပုဂံ မြေပေါ်မှာ")

        // Home → Music Video → Input: 16:9, 4 s clips, the song (no ffprobe in this test: its length typed), the lyrics.
        assertTrue(dashboard.createMusicVideo(File(root, "projects").path, "Bagan Sunset"))
        val dir = session.open!!.dir
        val input = InputModel(session, StoryboardJobs(StoryboardService(session, StoryboardGenerator(noAi)), scope), picker)
        input.setRatio(Ratio.R16_9)
        input.setClipMs(4_000)
        picker.files = listOf(File(root, "Bagan song.wav").apply { writeBytes(ByteArray(8_000)) }.path)
        input.importSong()
        input.setDuration("0:08")
        input.setLyrics(lines.joinToString("\n"))
        assertTrue(input.save())
        assertEquals(8_000L, session.open!!.project.settings.durationMs)
        session.saveLyricTimings(LyricTimings(lines = listOf(LyricLine(lines[0], 500, 3_500), LyricLine(lines[1], 4_500, 7_500))))

        // ✎ Write it myself → two shots; a clip imported and accepted for each.
        val wrote = CompletableDeferred<Unit>()
        assertTrue(input.writeItMyself { wrote.complete(Unit) })
        withTimeout(10_000) { wrote.await() }
        val handoff = FlowHandoffModel(session, { PlatformResult.Ok(Unit) }, { PlatformResult.Ok(Unit) }, picker, fs = fs)
        session.open!!.project.shots.forEach { s ->
            picker.files = listOf(File(root, "flow-${s.number}.mp4").apply { writeBytes(ByteArray(5_000 + s.number)) }.path)
            handoff.pickAndImportVideo(s.number) { File(it).readBytes() }
            handoff.acceptVideo(s.number)
        }
        val shots = session.open!!.project.shots
        assertEquals(2, shots.size)
        assertTrue(shots.all { it.acceptedVideo != null }, shots.toString())

        // Export → the WorkManager queue saves the job file and appends the worker.
        val jobs = RenderJobs(File(root, "render-jobs"))
        val work = Work()
        val export = ExportModel(session, settings, fs, WorkManagerRenderQueue(jobs, work, "screen", scope), null,
            BatteryReader { BatteryReading(80, charging = true) }, scope)
        export.refresh()
        assertTrue(export.state.value.canRender, export.state.value.toString())
        export.render(Quality.EXPORT)
        val job = jobs.read(work.appended.single().toString())
        assertEquals("exports/export", job.outputName)
        assertEquals(shots.map { it.acceptedVideo }, job.graph.clips.map { it.artifact }, "each shot plays its accepted clip")
        assertEquals(listOf(4_000L, 4_000L), job.graph.clips.map { it.trimOutMs })
        assertEquals("source/song.wav", job.songPath)
        assertEquals(1920 to 1080, job.graph.output.width to job.graph.output.height)
        assertEquals(listOf(500L to 3_500L, 4_500L to 7_500L), lines.map { l -> job.graph.overlays.first { l in it.text }.let { it.startMs to it.endMs } },
            "each line drawn while it is sung: ${job.graph.overlays}")
        val clipFiles = shots.map { File(dir, job.files.getValue(it.acceptedVideo!!.value)).canonicalPath }
        assertTrue(clipFiles.all { File(it).isFile }, clipFiles.toString())

        // What RenderWorker runs with the job: one ffmpeg command over both clips and the song, into the part file.
        val tools = Tools()
        val state = RenderJobRunner(JvmFs(), FfmpegRunner(tools, "ffmpeg"), MediaProbe(tools, "ffprobe")).run(job)
        val done = assertIs<RenderState.Done>(state, state.toString())
        // The render into its part file (the drift probes after it write only their own scratch files).
        val render = tools.ffmpeg.last { it.last().endsWith(".part.mp4") }
        val inputs = render.zipWithNext().filter { it.first == "-i" }.map { File(it.second).let { f -> if (f.isAbsolute) f else File(dir, it.second) }.canonicalPath }
        assertTrue(clipFiles.all { it in inputs } && File(dir, "source/song.wav").canonicalPath in inputs, "the clips and the song: $inputs")
        val graph = render[render.indexOf("-filter_complex") + 1]
        assertTrue("ass=filename=" in graph, "the lyrics drawn: $graph")
        assertTrue(File(dir, RecapFrames.FONTS_DIR).listFiles()!!.any { it.name.endsWith(".ttf") }, "the font is in the project for the burn")
        assertEquals(File(dir, "exports/export.part.mp4").canonicalPath, File(render.last()).let { if (it.isAbsolute) it else File(dir, render.last()) }.canonicalPath)
        assertEquals(File(dir, "exports/export.mp4").canonicalPath, File(done.output).canonicalPath)
        assertTrue(File(done.output).isFile && !File(dir, "exports/export.part.mp4").exists())
        println("MusicVideoAndroidGraphTest: ${tools.ffmpeg.size} ffmpeg commands, ${inputs.size} inputs → ${File(done.output).name}")
    }

    private companion object {
        const val CLIP = """{"streams":[{"index":0,"codec_type":"video","codec_name":"h264","width":640,"height":360,"avg_frame_rate":"25/1","r_frame_rate":"25/1","duration":"6.000"}],"format":{"duration":"6.000"}}"""
        const val SONG = """{"streams":[{"index":0,"codec_type":"audio","codec_name":"pcm_s16le","duration":"8.000"}],"format":{"duration":"8.000"}}"""
    }
}
