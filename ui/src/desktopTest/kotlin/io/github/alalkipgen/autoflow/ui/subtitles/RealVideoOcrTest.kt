package io.github.alalkipgen.autoflow.ui.subtitles

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.Usage
import io.github.alalkipgen.autoflow.ai.ocr.OcrProvider
import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.model.CoreJson
import io.github.alalkipgen.autoflow.core.model.Mode
import io.github.alalkipgen.autoflow.core.model.SourceVideo
import io.github.alalkipgen.autoflow.core.model.SubtitlesTool
import io.github.alalkipgen.autoflow.core.recap.AiJobState
import io.github.alalkipgen.autoflow.core.recap.AiJobStore
import io.github.alalkipgen.autoflow.core.recap.RpmPacer
import io.github.alalkipgen.autoflow.core.store.ArtifactStore
import io.github.alalkipgen.autoflow.core.store.ProjectStore
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleDoc
import io.github.alalkipgen.autoflow.media.tool.ToolExec
import io.github.alalkipgen.autoflow.media.tool.ToolRunner
import io.github.alalkipgen.autoflow.platform.JvmFs
import io.github.alalkipgen.autoflow.platform.ProcessRunner
import io.github.alalkipgen.autoflow.platform.ToolLocator
import io.github.alalkipgen.autoflow.ui.jobs.DesktopAiJobRunner
import io.github.alalkipgen.autoflow.ui.jobs.RecapJobProcessor
import io.github.alalkipgen.autoflow.ui.media.MediaTools
import io.github.alalkipgen.autoflow.ui.projects.CurrentProject
import io.github.alalkipgen.autoflow.ui.projects.ProjectIndex
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import io.github.alalkipgen.autoflow.ui.settings.SettingsStore
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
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

/** N-9b with a real ffmpeg: the job cuts each 5 s sheet from its own start (768 px wide, the strips stacked) and the cues follow. */
class RealVideoOcrTest {
    private fun works(path: String): Boolean = runCatching {
        val p = ProcessBuilder(path, "-hide_banner", "-version").redirectErrorStream(true).start()
        p.inputStream.readAllBytes(); p.waitFor(30, TimeUnit.SECONDS) && p.exitValue() == 0
    }.getOrDefault(false)

    private val ffmpeg: String? by lazy { listOfNotNull(System.getenv("AUTOFLOW_FFMPEG"), "ffmpeg").firstOrNull(::works) }

    private val tools = ToolRunner { cmd, wd, timeout, keep, onLine ->
        when (val r = ProcessRunner.run(cmd, File(wd), timeout, keep, onLine)) {
            is ProcessRunner.Exec.Done -> ToolExec.Done(r.exitCode, r.output, r.tail, r.wallMs, r.timedOut)
            is ProcessRunner.Exec.CannotStart -> ToolExec.CannotStart(r.message)
        }
    }

    @Test
    fun cutsEachSheetFromItsStartAndMakesAVersion(): Unit = runBlocking {
        val ff = ffmpeg ?: run {
            if (System.getenv("AUTOFLOW_EXPECT_FFMPEG") == "1") fail("AUTOFLOW_EXPECT_FFMPEG=1 but no ffmpeg")
            throw org.junit.AssumptionViolatedException("RealVideoOcrTest not executed: no ffmpeg")
        }
        val root = Files.createTempDirectory("ocr").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val dir = File(root, "Film.autoflow").path
            val fs = JvmFs()
            val store = ProjectStore(fs)
            val p = (store.create(dir, "Film", Mode.SUBTITLES) as CoreResult.Ok).value
            File(dir, "source").mkdirs()
            val enc = ProcessBuilder(ff, "-hide_banner", "-y", "-nostdin", "-f", "lavfi", "-i", "testsrc2=s=320x180:r=24:d=7",
                "-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p", "source/movie.mp4").directory(File(dir)).redirectErrorStream(true).start()
            val log = enc.inputStream.readAllBytes().decodeToString()
            assertTrue(enc.waitFor(60, TimeUnit.SECONDS) && enc.exitValue() == 0, log)
            val video = SourceVideo("source/movie.mp4", File(dir, "source/movie.mp4").length(), 7_000, 320, 180, 24.0)
            store.save(dir, p.copy(subtitles = SubtitlesTool(video = video)))
            val locator = object : ToolLocator {
                override fun findFfmpeg() = ff
                override fun findFfprobe(): String? = null
                override fun findVlc(): String? = null
                override fun isVlcDir(dir: String) = false
            }
            val sizes = mutableListOf<Pair<Int, Int>>()
            val reader = object : OcrProvider {
                override suspend fun readStrips(sheet: ByteArray, mime: String, rows: Int, ask: List<Int>, note: String?): AiResult<kotlinx.serialization.json.JsonElement> {
                    val image = ImageIO.read(sheet.inputStream())
                    sizes += image.width to image.height
                    return AiResult.Ok(Json.parseToJsonElement("""{"strips":[${ask.joinToString(",") { """{"n":$it,"text":"Line"}""" }}]}"""), Usage("gemini-test"))
                }
            }
            val session = ProjectSession(fs, store, ProjectIndex(fs, File(root, "projects.json").path), CurrentProject())
            val t = VideoOcr(session, fs, MediaTools(SettingsStore(fs, File(root, "s.json").path), locator, tools), reader)
            val runner = DesktopAiJobRunner(AiJobStore(fs, File(root, "jobs").path), scope, RecapJobProcessor({ null }, { null }, ocr = { t }), pacer = { RpmPacer(600) })
            val id = t.enqueue(runner, dir, t.plan(video))
            withTimeout(90_000) { while (runner.jobs.value.firstOrNull { it.id == id }?.state.let { it != AiJobState.DONE && it != AiJobState.FAILED }) delay(50) }
            assertEquals(AiJobState.DONE, runner.jobs.value.first { it.id == id }.state, runner.jobs.value.first { it.id == id }.error)
            assertEquals(2, sizes.size, "one request per 5 s sheet")
            assertTrue(sizes.all { (w, h) -> w == 768 && h > w }, "768 px wide, the strips stacked: $sizes")
            val now = (store.open(dir) as CoreResult.Ok).value.subtitles!!.current!!
            val doc = CoreJson.decodeFromString(SubtitleDoc.serializer(), (ArtifactStore(fs, dir).readBytes(now) as CoreResult.Ok).value.decodeToString())
            assertEquals(listOf(0L to 6_750L), doc.cues.map { it.startMs to it.endMs }, "every frame 0–6.5 s read the same line: one cue")
        } finally {
            scope.cancel()
            root.deleteRecursively()
        }
    }
}
