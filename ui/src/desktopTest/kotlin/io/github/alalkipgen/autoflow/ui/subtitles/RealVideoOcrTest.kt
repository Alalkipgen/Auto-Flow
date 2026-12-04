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

/**
 * Read burned-in subtitles with a real ffmpeg. Dedupe: a 1280×720 picture with two "lines" of outlined white strokes (1–3 s, 4–6 s) — the scan
 * sees where they start and end, one sheet (768 px wide, the strips stacked) holds just those five strips, and the cues
 * follow.
 */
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
    fun scansOnceSendsOnlyTheChangesAndMakesAVersion(): Unit = runBlocking {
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
            fun line(xs: List<Int>, from: Int, to: Int) = xs.joinToString(",") { x ->
                "drawbox=x=${x - 4}:y=600:w=12:h=48:color=black:t=fill:enable='between(t,$from,$to.99)'," +
                    "drawbox=x=$x:y=604:w=4:h=40:color=white:t=fill:enable='between(t,$from,$to.99)'"
            }
            val strokes = line(listOf(500, 524, 548, 572, 596, 620), 1, 2) + "," + line(listOf(680, 716, 752, 788), 4, 5)
            val enc = ProcessBuilder(ff, "-hide_banner", "-y", "-nostdin", "-f", "lavfi", "-i", "color=c=0x505050:s=1280x720:r=24:d=7", "-vf", strokes,
                "-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p", "source/movie.mp4").directory(File(dir)).redirectErrorStream(true).start()
            val log = enc.inputStream.readAllBytes().decodeToString()
            assertTrue(enc.waitFor(60, TimeUnit.SECONDS) && enc.exitValue() == 0, log)
            val video = SourceVideo("source/movie.mp4", File(dir, "source/movie.mp4").length(), 7_000, 1280, 720, 24.0)
            store.save(dir, p.copy(subtitles = SubtitlesTool(video = video)))
            val locator = object : ToolLocator {
                override fun findFfmpeg() = ff
                override fun findFfprobe(): String? = null
                override fun findVlc(): String? = null
                override fun isVlcDir(dir: String) = false
            }
            val sizes = mutableListOf<Pair<Int, Int>>()
            val lit = mutableListOf<Boolean>()
            val reader = object : OcrProvider {
                override suspend fun readStrips(sheet: ByteArray, mime: String, rows: Int, ask: List<Int>, note: String?): AiResult<kotlinx.serialization.json.JsonElement> {
                    val image = ImageIO.read(sheet.inputStream())
                    sizes += image.width to image.height
                    val h = (image.height - (rows - 1) * 6) / rows
                    fun white(k: Int): Boolean = (0 until h).sumOf { y -> (0 until image.width).count { x -> (image.getRGB(x, (k - 1) * (h + 6) + y) shr 8) and 0xFF > 200 } } > 20
                    lit += (1..rows).map(::white)
                    val strips = ask.joinToString(",") { """{"n":$it,"text":"${if (white(it)) "Line" else ""}"}""" }
                    return AiResult.Ok(Json.parseToJsonElement("""{"strips":[$strips]}"""), Usage("gemini-test"))
                }
            }
            val session = ProjectSession(fs, store, ProjectIndex(fs, File(root, "projects.json").path), CurrentProject())
            val t = VideoOcr(session, fs, MediaTools(SettingsStore(fs, File(root, "s.json").path), locator, tools), reader)
            val runner = DesktopAiJobRunner(AiJobStore(fs, File(root, "jobs").path), scope, RecapJobProcessor({ null }, { null }, ocr = { t }), pacer = { RpmPacer(600) })
            val id = t.enqueue(runner, dir, t.plan(video))
            withTimeout(90_000) { while (runner.jobs.value.firstOrNull { it.id == id }?.state.let { it != AiJobState.DONE && it != AiJobState.FAILED }) delay(50) }
            assertEquals(AiJobState.DONE, runner.jobs.value.first { it.id == id }.state, runner.jobs.value.first { it.id == id }.error)
            assertEquals(1, sizes.size, "one request instead of two")
            assertTrue(sizes.all { (w, h) -> w == 768 && h > w }, "768 px wide, the strips stacked: $sizes")
            assertEquals(listOf(false, true, false, true, false), lit.take(5), "blank, line 1 at 1.0 s, blank at 3.0 s, line 2 at 4.0 s, blank at 6.0 s")
            val now = (store.open(dir) as CoreResult.Ok).value.subtitles!!.current!!
            val doc = CoreJson.decodeFromString(SubtitleDoc.serializer(), (ArtifactStore(fs, dir).readBytes(now) as CoreResult.Ok).value.decodeToString())
            assertEquals(listOf(750L to 2_750L, 3_750L to 5_750L), doc.cues.map { it.startMs to it.endMs }, "each strip takes its run's reading")
        } finally {
            scope.cancel()
            root.deleteRecursively()
        }
    }
}
