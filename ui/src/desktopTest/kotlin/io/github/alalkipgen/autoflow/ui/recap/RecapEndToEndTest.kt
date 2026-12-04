package io.github.alalkipgen.autoflow.ui.recap

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.JsonSchema
import io.github.alalkipgen.autoflow.ai.TextProvider
import io.github.alalkipgen.autoflow.ai.fake.FakeTtsProvider
import io.github.alalkipgen.autoflow.ai.recap.RecapScriptGenerator
import io.github.alalkipgen.autoflow.core.recap.RecapRulesV2
import io.github.alalkipgen.autoflow.core.recap.RecapStyle
import io.github.alalkipgen.autoflow.core.store.ProjectStore
import io.github.alalkipgen.autoflow.media.render.BatteryReader
import io.github.alalkipgen.autoflow.media.render.BatteryReading
import io.github.alalkipgen.autoflow.media.render.Quality
import io.github.alalkipgen.autoflow.media.render.RenderState
import io.github.alalkipgen.autoflow.media.tool.ToolExec
import io.github.alalkipgen.autoflow.media.tool.ToolRunner
import io.github.alalkipgen.autoflow.platform.JvmFs
import io.github.alalkipgen.autoflow.platform.ProcessRunner
import io.github.alalkipgen.autoflow.platform.ToolLocator
import io.github.alalkipgen.autoflow.ui.export.ExportModel
import io.github.alalkipgen.autoflow.ui.export.RecapFrames
import io.github.alalkipgen.autoflow.ui.e2e.RealMedia
import io.github.alalkipgen.autoflow.ui.e2e.ReferenceRender
import io.github.alalkipgen.autoflow.ui.media.InProcessRenderQueue
import io.github.alalkipgen.autoflow.ui.media.MediaTools
import io.github.alalkipgen.autoflow.ui.projects.CurrentProject
import io.github.alalkipgen.autoflow.ui.projects.DashboardModel
import io.github.alalkipgen.autoflow.ui.projects.ProjectIndex
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import io.github.alalkipgen.autoflow.ui.settings.FakePicker
import io.github.alalkipgen.autoflow.ui.settings.SettingsStore
import java.io.File
import java.nio.file.Files
import java.util.Base64
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

/**
 * S-2a (PLAN Track S): one automated end-to-end run of Movie Recap — fakes for the AI, a real ffmpeg for the media
 * (desktop; the Android run is `RecapAndroidGraphTest`). Home → Quick Recap → import the film (ffprobe) → Find scenes
 * (`scdet`) → pick all → ✨ Write script (fake Gemini) → Approve → Speak all (fake TTS, real WAV) → Export (the desktop
 * render queue) → the file is checked with ffprobe: H.264 + AAC, the export size, the length of the fit, the `.srt` in
 * Burmese. No network, no key. `AUTOFLOW_EXPECT_FFMPEG=1` (CI, Linux and Windows) turns a missing ffmpeg into a failure.
 */
class RecapEndToEndTest {
    private fun works(bin: String) = runCatching {
        val p = ProcessBuilder(bin, "-hide_banner", "-version").redirectErrorStream(true).start()
        p.inputStream.readAllBytes(); p.waitFor(30, TimeUnit.SECONDS) && p.exitValue() == 0
    }.getOrDefault(false)

    private val ffmpeg: String? by lazy { listOfNotNull(System.getenv("AUTOFLOW_FFMPEG"), "ffmpeg").firstOrNull(::works) }
    private val ffprobe: String? by lazy {
        listOfNotNull(System.getenv("AUTOFLOW_FFPROBE"), ffmpeg?.let { File(File(it).parentFile ?: File("."), "ffprobe").path }, "ffprobe")
            .firstOrNull(::works)
    }

    /** The desktop runner (app-desktop DesktopToolRunner) over [ProcessRunner]. */
    private val tools = ToolRunner { cmd, wd, timeout, keep, onLine ->
        when (val r = ProcessRunner.run(cmd, File(wd), timeout, keep, onLine)) {
            is ProcessRunner.Exec.Done -> ToolExec.Done(r.exitCode, r.output, r.tail, r.wallMs, r.timedOut)
            is ProcessRunner.Exec.CannotStart -> ToolExec.CannotStart(r.message)
        }
    }

    private fun run(vararg cmd: String): String {
        val p = ProcessBuilder(*cmd).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        assertTrue(p.waitFor(120, TimeUnit.SECONDS), "timed out: ${cmd.joinToString(" ")}")
        assertEquals(0, p.exitValue(), "${cmd.joinToString(" ")}\n$out")
        return out
    }

    /** Gemini as the script step sees it: one short Burmese line for every scene it is asked for. */
    private class Gemini : TextProvider {
        var calls = 0
        override suspend fun json(prompt: String, schema: JsonSchema, system: String?): AiResult<JsonElement> {
            calls++
            val scenes = Regex("""(?m)^scene (\d+):""").findAll(prompt).map { it.groupValues[1].toInt() }.toList()
            return AiResult.Ok(Json.parseToJsonElement("""{"segments":[${scenes.joinToString(",") { """{"scene":$it,"textMy":"ဇာတ်ကွက် $it"}""" }}]}"""))
        }
    }

    @Test fun quickRecapFromTheFilmToTheExportedVideo() = runBlocking {
        val ff = ffmpeg; val fp = ffprobe
        if (ff == null || fp == null) {
            if (System.getenv("AUTOFLOW_EXPECT_FFMPEG") == "1") fail("AUTOFLOW_EXPECT_FFMPEG=1 but no ffmpeg / ffprobe")
            println("SKIP RecapEndToEndTest: no ffmpeg / ffprobe binary"); return@runBlocking
        }
        val root = Files.createTempDirectory("af-recap-e2e").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val fs = JvmFs()
            val store = ProjectStore(fs)
            val current = CurrentProject()
            val index = ProjectIndex(fs, File(root, "projects.json").path)
            val settings = SettingsStore(fs, File(root, "settings.json").path)
            val font = File(root, "noto.ttf").apply {
                writeBytes(Base64.getMimeDecoder().decode(RecapEndToEndTest::class.java.getResourceAsStream("/fonts/NotoSansMyanmar-subset.ttf.b64")!!.readBytes()))
            }
            settings.update { it.copy(fontPaths = listOf(font.path)) }
            val picker = FakePicker()
            val dashboard = DashboardModel(fs, store, index, settings, picker, current, projectsHome = File(root, "projects").path)
            val session = ProjectSession(fs, store, index, current)
            val locator = object : ToolLocator {
                override fun findFfmpeg(): String = ff
                override fun findFfprobe(): String = fp
                override fun findVlc(): String? = null
                override fun isVlcDir(dir: String): Boolean = false
            }
            val media = MediaTools(settings, locator, tools)
            fun recap() = session.open!!.project.recap!!

            // The film: three 4 s shots with hard cuts, and sound.
            val film = File(root, "film.mp4")
            run(ff, "-hide_banner", "-loglevel", "error", "-y", "-nostdin",
                "-f", "lavfi", "-i", "testsrc2=s=640x360:r=25:d=4", "-f", "lavfi", "-i", "smptebars=s=640x360:r=25:d=4",
                "-f", "lavfi", "-i", "testsrc=s=640x360:r=25:d=4", "-f", "lavfi", "-i", "sine=frequency=330:sample_rate=48000:d=12",
                "-filter_complex", "[0:v][1:v][2:v]concat=n=3:v=1:a=0,format=yuv420p[v]", "-map", "[v]", "-map", "3:a",
                "-c:v", "libx264", "-preset", "ultrafast", "-c:a", "aac", "-b:a", "96k", "-shortest", film.path)

            // Home → Quick Recap → 1 min · Plain → Start.
            assertTrue(dashboard.createQuickRecap(60_000, RecapStyle.PLAIN))
            val dir = session.open!!.dir
            val gemini = Gemini()
            val tts = FakeTtsProvider()
            val m = RecapModel(session, fs, media, picker, scope, RecapScriptGenerator(gemini), tts = tts)
            m.refresh()

            // 1 · Movie: copied into the project and read with ffprobe.
            picker.files = listOf(film.path)
            m.importMovie()!!.join()
            val movie = assertNotNull(recap().movie, m.state.value.message)
            assertEquals(640 to 360, movie.width to movie.height)
            assertTrue(abs(movie.durationMs - 12_000) <= 100, "duration ${movie.durationMs}")
            assertTrue(movie.hasAudio)
            assertTrue(File(dir, movie.file).isFile)

            // 2 · Scenes: scdet finds the two cuts.
            m.findScenes()!!.join()
            val scenes = recap().scenes
            assertEquals(3, scenes.size, scenes.toString())
            assertTrue(scenes.zip(listOf(0L, 4_000L, 8_000L)).all { (s, at) -> abs(s.startMs - at) <= 100 }, scenes.toString())
            m.pickAll()
            assertEquals(3, RecapRulesV2.pickedScenes(recap()).size)

            // 3 · Script: written by (fake) Gemini, then approved.
            assertEquals(0, gemini.calls, "nothing is sent before Write script")
            m.setSummary("စက်ရုပ်သုံးကောင် ရန်ဖြစ်တယ်")
            m.writeScript()!!.join()
            val story = assertNotNull(m.state.value.story, m.state.value.message)
            assertEquals(3, story.blocks.size)
            assertTrue(story.blocks.all { it.textMy.startsWith("ဇာတ်ကွက်") })
            assertTrue(m.approveScript())

            // 4 · Voice: Speak all, one take per block.
            m.speakAll(confirmed = true)!!.join()
            assertEquals(3, tts.calls)
            assertEquals(3, recap().takes.size)

            // 5 · Export: the real render queue and ffmpeg.
            val export = ExportModel(session, settings, fs, InProcessRenderQueue(fs, media, scope), null, BatteryReader { BatteryReading(80, charging = true) },
                scope, frames = RecapFrames(session, settings, fs, media))
            export.refresh()
            val ready = assertNotNull(export.state.value.recap)
            assertNull(ready.blocker, ready.blocker)
            assertEquals(3, ready.voiced)
            assertTrue(export.state.value.canRender)
            export.render(Quality.EXPORT)
            withTimeout(300_000) { while (export.state.value.run?.state?.finished != true) delay(100) }
            val done = assertIs<RenderState.Done>(export.state.value.run!!.state, export.state.value.run!!.state.toString())
            val out = File(done.output)
            assertTrue(out.isFile && out.length() > 0, done.output)
            assertEquals(File(dir, "exports/export.mp4").canonicalPath, out.canonicalPath)

            val streams = run(fp, "-v", "error", "-show_entries", "stream=codec_type,codec_name,width,height", "-of", "csv=p=0", out.path)
                .lines().filter { it.isNotBlank() }
            val size = assertNotNull(RecapFrames(session, settings, fs, media).job(session.open!!, Quality.EXPORT, null, "exports/e", "e")).graph.output
            assertTrue(streams.any { it == "h264,video,${size.width},${size.height}" }, "$streams, export ${size.width}x${size.height}")
            assertTrue(streams.any { it.startsWith("aac,audio") }, streams.toString())
            val seconds = run(fp, "-v", "error", "-show_entries", "format=duration", "-of", "default=nw=1:nk=1", out.path).trim().toDouble()
            assertTrue(abs(seconds * 1000 - ready.durationMs) <= 300, "exported ${seconds}s, fit ${ready.durationMs} ms")
            val srt = File(dir, "exports/export.srt")
            assertTrue(srt.isFile, "the captions are written next to the video")
            assertTrue((1..3).all { "ဇာတ်ကွက် $it" in srt.readText() }, srt.readText())
            assertEquals(emptyList(), File(dir, "exports").list()!!.filter { it.endsWith(".tmp") || ".part." in it })
            // S-3: the reference render and its AudioCheck report — at the render's loudness target, every take heard.
            val cues = assertNotNull(RecapFrames(session, settings, fs, media).job(session.open!!, Quality.EXPORT, null, "exports/e", "e")).graph.voice!!.cues
            ReferenceRender.check("recap", out, done.loudness?.targetLufs, cues.mapIndexed { i, c ->
                val ms = (RealMedia.seconds(File(c.file).let { f -> if (f.isAbsolute) f else File(dir, c.file) }) * 1000 / c.speedFactor).toLong()
                ReferenceRender.Span("take ${i + 1}", c.startMs, c.startMs + ms)
            })
            println("RecapEndToEndTest: ${seconds}s, ${out.length()} bytes, streams $streams, render ${done.wallMs} ms")
        } finally {
            scope.cancel()
            root.deleteRecursively()
        }
    }
}
