package io.github.alalkipgen.autoflow.android.render

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.JsonSchema
import io.github.alalkipgen.autoflow.ai.TextProvider
import io.github.alalkipgen.autoflow.ai.Usage
import io.github.alalkipgen.autoflow.ai.subtitles.SubtitleTranslator
import io.github.alalkipgen.autoflow.android.ai.WorkManagerAiJobRunner
import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.config.ToolsConfig
import io.github.alalkipgen.autoflow.core.model.CoreJson
import io.github.alalkipgen.autoflow.core.model.SourceVideo
import io.github.alalkipgen.autoflow.core.model.SubtitlesTool
import io.github.alalkipgen.autoflow.core.recap.AiJobExecutor
import io.github.alalkipgen.autoflow.core.recap.AiJobKind
import io.github.alalkipgen.autoflow.core.recap.AiJobStore
import io.github.alalkipgen.autoflow.core.recap.RpmPacer
import io.github.alalkipgen.autoflow.core.store.ArtifactStore
import io.github.alalkipgen.autoflow.core.store.ProjectStore
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleDoc
import io.github.alalkipgen.autoflow.core.subtitles.TextChoice
import io.github.alalkipgen.autoflow.media.probe.MediaProbe
import io.github.alalkipgen.autoflow.media.render.FfmpegRunner
import io.github.alalkipgen.autoflow.media.render.MediaTaskJob
import io.github.alalkipgen.autoflow.media.render.RenderJobRunner
import io.github.alalkipgen.autoflow.media.render.RenderState
import io.github.alalkipgen.autoflow.media.tool.ToolExec
import io.github.alalkipgen.autoflow.media.tool.ToolRunner
import io.github.alalkipgen.autoflow.platform.FilePicker
import io.github.alalkipgen.autoflow.platform.JvmFs
import io.github.alalkipgen.autoflow.platform.PlatformResult
import io.github.alalkipgen.autoflow.ui.export.RecapFrames
import io.github.alalkipgen.autoflow.ui.jobs.RecapJobProcessor
import io.github.alalkipgen.autoflow.ui.media.MediaTasks
import io.github.alalkipgen.autoflow.ui.projects.CurrentProject
import io.github.alalkipgen.autoflow.ui.projects.DashboardModel
import io.github.alalkipgen.autoflow.ui.projects.OpenProject
import io.github.alalkipgen.autoflow.ui.projects.ProjectIndex
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import io.github.alalkipgen.autoflow.ui.settings.SettingsStore
import io.github.alalkipgen.autoflow.ui.subtitles.SubtitleBurnModel
import io.github.alalkipgen.autoflow.ui.subtitles.SubtitleTranslateJob
import io.github.alalkipgen.autoflow.ui.subtitles.SubtitleTranslateModel
import io.github.alalkipgen.autoflow.ui.subtitles.SubtitlesModel
import java.io.File
import java.util.Base64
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * The Android run of Subtitles, on fakes — the same flow as the desktop
 * `SubtitlesEndToEndTest` up to the render. A Subtitles project with its film (set directly: the bundled ffprobe is
 * not on the JVM) → Source: an `.srt` file (the strict import) → Translate to Burmese on the one "ai" chain
 * ([WorkManagerAiJobRunner]) run by the worker's [AiJobExecutor] → Video with subtitles to the WorkManager queue → the
 * job file the [RenderWorker] reads → [RenderJobRunner] (what the worker runs) with a recording ffmpeg: one command
 * reads the film, burns the `.ass` with the Burmese lines and the project's font, and writes the part file, which
 * becomes the `.mp4` in `exports/`. WorkManager itself and the real Android ffmpeg need a device.
 */
class SubtitlesAndroidGraphTest {
    private val root = tempDir()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @AfterTest fun cleanUp() { scope.cancel(); root.deleteRecursively() }

    private class Picker(var files: List<String> = emptyList()) : FilePicker {
        override suspend fun pickFolder(title: String, startDir: String?): PlatformResult<String?> = PlatformResult.Ok(null)
        override suspend fun pickFiles(title: String, extensions: Set<String>, multiple: Boolean, startDir: String?): PlatformResult<List<String>> =
            PlatformResult.Ok(files)
    }

    private class Gemini : TextProvider {
        var lines = 0
        override suspend fun json(prompt: String, schema: JsonSchema, system: String?): AiResult<JsonElement> {
            val input = Json.parseToJsonElement(prompt.substringBefore("\n\n")).jsonObject
            val got = input["lines"]!!.jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.content to it.jsonObject["text"]!!.jsonPrimitive.content }
            lines += got.size
            return AiResult.Ok(buildJsonObject { putJsonArray("lines") { got.forEach { (id, t) -> addJsonObject { put("id", id); put("textMy", "မြန်မာ $t") } } } }, Usage("e2e"))
        }
    }

    private class Work : RenderWork {
        val appended = mutableListOf<UUID>()
        override fun append(id: UUID, openActivity: String?, done: (Throwable?) -> Unit) { appended += id; done(null) }
        override fun observe(id: UUID): Flow<RenderState?> = MutableStateFlow(RenderState.Queued)
        override suspend fun unfinished(): Set<String> = emptySet()
    }

    /** The bundled ffmpeg as [RenderJobRunner] sees it: records the command and writes its output. */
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

    @Test fun subtitlesReachTheAndroidRenderAsOneBurnCommandWithTheBurmeseLines() = runBlocking {
        val fs = JvmFs()
        val store = ProjectStore(fs)
        val current = CurrentProject()
        val index = ProjectIndex(fs, File(root, "index.json").path)
        val settings = SettingsStore(fs, File(root, "settings.json").path)
        val font = File(root, "fonts/noto.ttf").apply {
            parentFile.mkdirs()
            writeBytes(Base64.getMimeDecoder().decode(SubtitlesAndroidGraphTest::class.java.getResourceAsStream("/fonts/NotoSansMyanmar-subset.ttf.b64")!!.readBytes()))
        }
        settings.update { it.copy(fontPaths = listOf(font.path)) }
        val picker = Picker()
        val dashboard = DashboardModel(fs, store, index, settings, picker, current, projectsHome = File(root, "projects").path)
        val session = ProjectSession(fs, store, index, current)
        val config = ToolsConfig()

        // Home → Subtitles: the project with its film.
        assertTrue(dashboard.createSubtitles(File(root, "projects").path, "Rain film"))
        val dir = session.open!!.dir
        File(dir, "source").mkdirs()
        File(dir, "source/movie.mp4").writeBytes(ByteArray(9_000))
        val video = SourceVideo("source/movie.mp4", 9_000, 12_000, 640, 360, 25.0, true)
        current.set(OpenProject(dir, (store.save(dir, session.open!!.project.copy(subtitles = SubtitlesTool(video = video))) as CoreResult.Ok).value))

        // Source: an .srt file through the strict import → the first version.
        val model = SubtitlesModel(session, fs, dashboard, picker, scope, probe = { null })
        picker.files = listOf(File(root, "en.srt").apply { writeText("1\n00:00:01,000 --> 00:00:03,000\nWe have to leave tonight.\n\n" +
            "2\n00:00:04,500 --> 00:00:06,500\nBefore the rain starts.\n") }.path)
        model.importSrt()!!.join()
        fun doc(): Pair<SubtitleDoc, io.github.alalkipgen.autoflow.core.model.ArtifactId> {
            val id = assertNotNull((store.open(dir) as CoreResult.Ok).value.subtitles?.current, model.state.value.notice.toString())
            return CoreJson.decodeFromString(SubtitleDoc.serializer(), (ArtifactStore(fs, dir).readBytes(id) as CoreResult.Ok).value.decodeToString()) to id
        }
        assertEquals(listOf("We have to leave tonight.", "Before the rain starts."), doc().first.cues.map { it.text })

        // Translate on the one "ai" chain; the worker's executor runs the job.
        val gemini = Gemini()
        val jobs = AiJobStore(fs, File(root, "ai-jobs").path)
        val chain = mutableListOf<String>()
        val runner = WorkManagerAiJobRunner(jobs, { chain += it }, scope)
        val translateJob = SubtitleTranslateJob(session, fs, SubtitleTranslator(gemini), config)
        val translate = SubtitleTranslateModel(session, translateJob, runner, config, scope)
        assertNull(translate.ask())
        assertEquals(2, translate.state.value.confirm?.lines)
        translate.start()
        withTimeout(10_000) { while (chain.isEmpty()) delay(10) }
        val id = chain.single()
        assertEquals(AiJobKind.SUB_TRANSLATE, jobs.load(id)!!.kind)
        assertEquals(0, gemini.lines, "nothing is sent until the worker runs")
        val processor = RecapJobProcessor({ null }, { null }, { translateJob })
        assertEquals(AiJobExecutor.Outcome.Done, AiJobExecutor(jobs, processor, pacer = { RpmPacer(6_000) }).run(id))
        runner.refresh()
        val (final, version) = doc()
        assertEquals(listOf("မြန်မာ We have to leave tonight.", "မြန်မာ Before the rain starts."), final.cues.map { it.textMy })
        assertEquals(2, gemini.lines)

        // Video with subtitles → the WorkManager queue saves the job file and appends the worker.
        val renderJobs = RenderJobs(File(root, "render-jobs"))
        val work = Work()
        val burner = SubtitleBurnModel(session, fs, MediaTasks(WorkManagerRenderQueue(renderJobs, work, "screen", scope), scope),
            RecapFrames(session, settings, fs), audioCodec = { _, _ -> "aac" })
        burner.start(final, version, TextChoice.BURMESE)
        assertNotNull(burner.state.value.output, burner.state.value.notice.toString())
        val job = renderJobs.read(work.appended.single().toString())
        val task = assertNotNull(job.mediaTask)
        assertEquals(MediaTaskJob.SUBTITLE_BURN, task.kind)
        assertEquals(12_000, task.durationMs)
        assertTrue(task.output.startsWith("exports/") && task.output.endsWith(".mp4"), task.output)
        val vf = task.args[task.args.indexOf("-vf") + 1]
        val ass = File(dir, vf.substringAfter("filename=").substringBefore(":fontsdir"))
        assertTrue(ass.isFile, vf)
        // One line on screen at this size (the measured Short width): every word shown once, in order, part after part.
        val events = ass.readText().substringAfter("[Events]")
        // Each Dialogue's text without its override blocks (position, and the Pyidaungsu runs for Latin in Noto Sans Myanmar).
        val shown = events.lines().filter { it.startsWith("Dialogue:") && "\\p1}" !in it }
            .map { it.split(",", limit = 10)[9].replace(Regex("\\{[^}]*\\}"), "").replace("\\N", " ") }
        assertTrue(shown.size >= 2, shown.toString())
        assertEquals("မြန်မာ We have to leave tonight. မြန်မာ Before the rain starts.".split(' '),
            shown.flatMap { it.split(' ') }.filter { it.isNotBlank() }, shown.toString())
        assertTrue(File(dir, RecapFrames.FONTS_DIR).listFiles()!!.any { it.name.endsWith(".ttf") }, "the font is in the project for the burn")

        // What RenderWorker runs with the job: the one ffmpeg command over the film, into the part file, then the rename.
        val tools = Tools()
        val state = RenderJobRunner(JvmFs(), FfmpegRunner(tools, "ffmpeg"), MediaProbe(tools, "ffprobe")).run(job)
        val done = assertIs<RenderState.Done>(state, state.toString())
        val render = tools.ffmpeg.single()
        assertEquals("source/movie.mp4", render[render.indexOf("-i") + 1])
        assertTrue(vf in render, render.toString())
        assertEquals(File(task.partPath(dir)).canonicalPath, File(render.last()).canonicalPath)
        assertEquals(File(dir, task.output).canonicalPath, File(done.output).canonicalPath)
        assertTrue(File(done.output).isFile && !File(task.partPath(dir)).exists())
        println("SubtitlesAndroidGraphTest: ${render.size} args, ${task.output}")
    }

    /**
     * Android's ffmpeg has no fontconfig: ♪, Chinese and Japanese — in neither Noto Sans Myanmar nor Pyidaungsu — are
     * drawn from the phone's own fonts, copied beside the caption font and named in the `.ass`. The phone's emoji font
     * is colour bitmaps, which libass cannot draw (naming it would drop the whole line): emoji stay in the caption font,
     * and the burn is never stopped. The phone's `/system/fonts` is a folder of tiny fonts here (only the tables Auto
     * Flow reads).
     */
    @Test fun androidBurnDrawsMusicChineseAndJapaneseFromThePhoneFontsAndNeverStops() = runBlocking {
        val fs = JvmFs()
        val store = ProjectStore(fs)
        val current = CurrentProject()
        val index = ProjectIndex(fs, File(root, "index.json").path)
        val settings = SettingsStore(fs, File(root, "settings.json").path)
        val font = File(root, "fonts/noto.ttf").apply {
            parentFile.mkdirs()
            writeBytes(Base64.getMimeDecoder().decode(SubtitlesAndroidGraphTest::class.java.getResourceAsStream("/fonts/NotoSansMyanmar-subset.ttf.b64")!!.readBytes()))
        }
        settings.update { it.copy(fontPaths = listOf(font.path)) }
        val device = File(root, "system-fonts").apply { mkdirs() }
        File(device, "NotoSansCJK-Regular.ttc").writeBytes(
            TinyFont.collection(TinyFont.bytes("Noto Sans CJK JP", listOf(0x3000..0x30FF, 0x4E00..0x9FFF, 0xFF00..0xFFEF))))
        File(device, "NotoSansSymbols-Regular-Subsetted2.ttf").writeBytes(TinyFont.bytes("Noto Sans Symbols 2", listOf(0x2600..0x27BF)))
        File(device, "NotoColorEmoji.ttf").writeBytes(TinyFont.bytes("Noto Color Emoji", listOf(0x200D..0x200D, 0xFE0F..0xFE0F, 0x1F300..0x1FAFF),
            outlines = TinyFont.Outlines.NONE))
        val picker = Picker()
        val dashboard = DashboardModel(fs, store, index, settings, picker, current, projectsHome = File(root, "projects").path)
        val session = ProjectSession(fs, store, index, current)

        assertTrue(dashboard.createSubtitles(File(root, "projects").path, "Song film"))
        val dir = session.open!!.dir
        File(dir, "source").mkdirs()
        File(dir, "source/movie.mp4").writeBytes(ByteArray(9_000))
        val video = SourceVideo("source/movie.mp4", 9_000, 12_000, 640, 360, 25.0, true)
        current.set(OpenProject(dir, (store.save(dir, session.open!!.project.copy(subtitles = SubtitlesTool(video = video))) as CoreResult.Ok).value))
        val lines = listOf("♪ ဒီည ထွက်သွားရမယ် ♪", "你好，朋友", "こんにちは 😀👍🏽")
        val model = SubtitlesModel(session, fs, dashboard, picker, scope, probe = { null })
        picker.files = listOf(File(root, "song.srt").apply {
            writeText(lines.mapIndexed { i, t -> "${i + 1}\n00:00:0${1 + 3 * i},000 --> 00:00:0${3 + 3 * i},000\n$t\n" }.joinToString("\n"))
        }.path)
        model.importSrt()!!.join()
        val version = assertNotNull((store.open(dir) as CoreResult.Ok).value.subtitles?.current, model.state.value.notice.toString())
        val doc = CoreJson.decodeFromString(SubtitleDoc.serializer(), (ArtifactStore(fs, dir).readBytes(version) as CoreResult.Ok).value.decodeToString())
        assertEquals(lines, doc.cues.map { it.text })

        val renderJobs = RenderJobs(File(root, "render-jobs"))
        val work = Work()
        val burner = SubtitleBurnModel(session, fs, MediaTasks(WorkManagerRenderQueue(renderJobs, work, "screen", scope), scope),
            RecapFrames(session, settings, fs, deviceFontDirs = listOf(device.path)), audioCodec = { _, _ -> "aac" })
        burner.start(doc, version, TextChoice.ORIGINAL)
        assertNull(burner.state.value.notice, "the burn is not stopped")
        assertNotNull(burner.state.value.output)
        val job = renderJobs.read(work.appended.single().toString())
        val task = assertNotNull(job.mediaTask)
        val vf = task.args[task.args.indexOf("-vf") + 1]
        val ass = File(dir, vf.substringAfter("filename=").substringBefore(":fontsdir")).readText()
        val copied = File(dir, RecapFrames.FONTS_DIR).list()!!.toList()
        assertTrue(listOf("fallback-NotoSansCJKJP.ttc", "fallback-NotoSansSymbols2.ttf").all { it in copied }, copied.toString())
        assertTrue(copied.none { "Emoji" in it }, copied.toString())
        for (name in listOf("Noto Sans CJK JP", "Noto Sans Symbols 2")) assertTrue("{\\fn$name\\fs" in ass, "$name: $ass")
        assertTrue("Emoji" !in ass && "😀👍🏽" in ass, ass)
        val shown = ass.substringAfter("[Events]").lines().filter { it.startsWith("Dialogue:") && "\\p1}" !in it }
            .joinToString("") { it.split(",", limit = 10)[9].replace(Regex("""\{[^}]*\}"""), "").replace("\\N", "") }
        assertEquals(lines.joinToString("").replace(" ", ""), shown.replace(" ", ""), "every character shown once, in order")

        val tools = Tools()
        val state = RenderJobRunner(JvmFs(), FfmpegRunner(tools, "ffmpeg"), MediaProbe(tools, "ffprobe")).run(job)
        assertIs<RenderState.Done>(state, state.toString())
        assertTrue(vf in tools.ffmpeg.single(), tools.ffmpeg.toString())
    }
}
