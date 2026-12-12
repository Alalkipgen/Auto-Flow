package io.github.alalkipgen.autoflow.ui.subtitles

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.Usage
import io.github.alalkipgen.autoflow.ai.ocr.OcrProvider
import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.ondevice.ModelFetch
import io.github.alalkipgen.autoflow.core.ondevice.ModelFile
import io.github.alalkipgen.autoflow.core.ondevice.ModelFiles
import io.github.alalkipgen.autoflow.core.ondevice.OcrLine
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceCatalog
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceEngines
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModel
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModelStore
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceOcr
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceSpeech
import io.github.alalkipgen.autoflow.core.ondevice.RgbImage
import io.github.alalkipgen.autoflow.ui.ondevice.OcrOnDevice
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.model.ArtifactId
import io.github.alalkipgen.autoflow.core.model.ArtifactKind
import io.github.alalkipgen.autoflow.core.model.CoreJson
import io.github.alalkipgen.autoflow.core.model.Mode
import io.github.alalkipgen.autoflow.core.model.SourceVideo
import io.github.alalkipgen.autoflow.core.model.SubtitlesTool
import io.github.alalkipgen.autoflow.core.recap.AiJobKind
import io.github.alalkipgen.autoflow.core.recap.AiJobState
import io.github.alalkipgen.autoflow.core.recap.AiJobStore
import io.github.alalkipgen.autoflow.core.recap.RpmPacer
import io.github.alalkipgen.autoflow.core.store.ArtifactStore
import io.github.alalkipgen.autoflow.core.store.ProjectStore
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleCue
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleDoc
import io.github.alalkipgen.autoflow.ui.jobs.DesktopAiJobRunner
import io.github.alalkipgen.autoflow.ui.jobs.RecapJobProcessor
import io.github.alalkipgen.autoflow.ui.projects.CurrentProject
import io.github.alalkipgen.autoflow.ui.projects.ProjectIndex
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

/**
 * Read burned-in subtitles with a fake reader, a fake scan and a fake sheet cutter. Dedupe: the scan sees where the subtitle changes, so one
 * sheet holds only the first strip of each run (blank, a line, blank, …); every strip still gets its run's reading, and
 * the deduped cues become a new `st` (`ocr`) after the current version. Busy pauses and Resume sends only the strips
 * left; a subtitle the scan cannot see means every strip is read; no subtitle = no new version; a new source video is
 * refused; a job from before the dedupe asks to read again. On-device (Chinese) cuts the same picked strips as
 * RGB, reads their lines on the device (nothing sent), and [io.github.alalkipgen.autoflow.core.ondevice.SubtitleLines]
 * keeps only the film's subtitle lines before the cues.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class VideoOcrTest {
    private val fs = InMemoryFileSystem()
    private val store = ProjectStore(fs)
    private val session = ProjectSession(fs, store, ProjectIndex(fs, "/h/projects.json"), CurrentProject())
    private val jobs = AiJobStore(fs, "/files/ai-jobs")
    private val dir = "/p/Film.autoflow"
    private val video = SourceVideo("source/movie.mp4", 9, 12_300, 1280, 720, 24.0)

    /** What is burned in: "Hello there." 1.0–3.0 s, "Second line" 6.0–7.5 s. */
    private var truth: (Long) -> String = { at -> when (at) { in 1_000 until 3_000 -> "Hello there."; in 6_000 until 7_500 -> "Second line"; else -> "" } }
    private var seen: (Long) -> Boolean = { true }
    private val cuts = mutableListOf<String>()
    private val scans = mutableListOf<String>()
    private val sent = mutableListOf<Long>()
    private val answers = mutableMapOf<Int, AiResult<JsonElement>>()
    private val reader = object : OcrProvider {
        override suspend fun readStrips(sheet: ByteArray, mime: String, rows: Int, ask: List<Int>, note: String?): AiResult<JsonElement> {
            sent += OcrFakes.start(sheet)
            answers[sent.size]?.let { return it }
            val strips = ask.joinToString(",") { n -> """{"n":$n,"text":${Json.encodeToString(String.serializer(), OcrFakes.time(sheet, n)?.let(truth) ?: "")}}""" }
            return AiResult.Ok(Json.parseToJsonElement("""{"strips":[$strips]}"""), Usage("gemini-test"))
        }
    }

    private val old: ArtifactId
    init {
        val p = (store.create(dir, "Film", Mode.SUBTITLES) as CoreResult.Ok).value
        val doc = SubtitleDoc(source = SubtitleDoc.SOURCE_SRT, nextId = 2, cues = listOf(SubtitleCue("c1", 1_000, 2_000, "Old line")))
        old = (ArtifactStore(fs, dir).put(CoreJson.encodeToString(SubtitleDoc.serializer(), doc).encodeToByteArray(), ArtifactKind.SUBTITLES, "json") as CoreResult.Ok).value.id
        store.save(dir, p.copy(subtitles = SubtitlesTool(video = video, current = old)))
    }

    private fun ocr(provider: OcrProvider? = reader) =
        VideoOcr(session, fs, null, provider, cutter = OcrFakes.cutter(fs, cuts), scanner = OcrFakes.scanner(fs, { truth(it) }, { seen(it) }, scans))

    private fun TestScope.runner(t: VideoOcr): Pair<CoroutineScope, DesktopAiJobRunner> {
        val scope = CoroutineScope(coroutineContext + Job(coroutineContext[Job]))
        return scope to DesktopAiJobRunner(jobs, scope, RecapJobProcessor({ null }, { null }, ocr = { t }), pacer = { RpmPacer(1_000) })
    }

    private fun tool(): SubtitlesTool = (store.open(dir) as CoreResult.Ok).value.subtitles!!
    private fun doc(id: ArtifactId): SubtitleDoc =
        CoreJson.decodeFromString(SubtitleDoc.serializer(), (ArtifactStore(fs, dir).readBytes(id) as CoreResult.Ok).value.decodeToString())

    @Test fun planIsAtMostOneSheetPerFiveSecondsAndSendsNothing() {
        val plan = ocr().plan(video)
        assertEquals(listOf(0L, 5_000L, 10_000L), plan.starts)
        assertEquals(3, plan.requests)
        assertTrue(cuts.isEmpty() && sent.isEmpty() && scans.isEmpty())
    }

    @Test fun onlyTheStripsWhereTheSubtitleChangesAreSentAndTheCuesBecomeANewVersion() = runTest {
        val t = ocr()
        val (scope, runner) = runner(t)
        val id = t.enqueue(runner, dir, t.plan(video))
        advanceUntilIdle()
        val job = jobs.load(id)!!
        assertEquals(AiJobKind.OCR_SUBTITLES, job.kind)
        assertEquals(AiJobState.DONE, job.state, job.error)
        assertEquals(listOf("0+12300"), scans, "the whole video looked at once, no request")
        assertEquals(listOf("$dir/source/movie.mp4|0+8000|0,2,6,12,15"), cuts, "blank, Hello at 1.0 s, blank at 3.0 s, Second at 6.0 s, blank at 7.5 s")
        assertEquals(listOf(0L), sent, "one request instead of three")
        val now = tool().current!!
        val st = doc(now)
        assertEquals(old, st.derivedFrom, "after the current version (Undo-able, nothing overwritten)")
        assertEquals(SubtitleDoc.SOURCE_OCR, st.source)
        assertEquals(listOf(Triple(750L, 2_750L, "Hello there."), Triple(5_750L, 7_250L, "Second line")),
            st.cues.map { Triple(it.startMs, it.endMs, it.text) }, "every strip takes its run's reading: the same cues as reading them all")
        assertEquals(2, t.resultCues(dir, id))
        assertEquals("Old line", doc(old).cues.single().text)
        t.runItem(dir, id, VideoOcr.item(2))
        assertEquals(now, tool().current, "running the last item again makes no second version")
        assertEquals(1, sent.size)
        scope.cancel()
    }

    private val words = listOf("Morning", "Coffee", "Rain", "Window", "Garden", "Pencil", "Rocket", "Silver", "Tunnel", "Violet", "Harbor", "Meadow")

    @Test fun busyPausesAndResumeSendsOnlyTheStripsLeft() = runTest {
        truth = { at -> words.getOrNull((at / 1_000).toInt()).orEmpty() }
        answers[2] = AiResult.Failed("http_503", "overloaded")
        val t = ocr()
        val (scope, runner) = runner(t)
        val id = t.enqueue(runner, dir, t.plan(video))
        advanceUntilIdle()
        assertEquals(AiJobState.PAUSED, jobs.load(id)!!.state)
        assertTrue(t.isItemDone(dir, id, VideoOcr.item(0)))
        assertFalse(t.isItemDone(dir, id, VideoOcr.item(1)))
        assertEquals(old, tool().current, "nothing changes before every strip is in")
        assertNull(t.resultCues(dir, id))
        scope.cancel()

        val again = ocr()
        val (scope2, runner2) = runner(again)
        runner2.enqueue(jobs.load(id)!!)
        advanceUntilIdle()
        assertEquals(AiJobState.DONE, jobs.load(id)!!.state)
        assertEquals(listOf(0L, 10_000L, 10_000L), sent, "a new word every second: 13 strips, two sheets; the first is not sent again")
        assertEquals(listOf("0+12300"), scans, "the scan is kept")
        assertEquals(words, doc(tool().current!!).cues.map { it.text })
        scope2.cancel()
    }

    @Test fun aSubtitleTheScanCannotSeeMeansEveryStripIsRead() = runTest {
        truth = { at -> if (at >= 9_000) "Hello there." else "" }
        seen = { false }
        val t = ocr()
        val (scope, runner) = runner(t)
        val id = t.enqueue(runner, dir, t.plan(video))
        advanceUntilIdle()
        assertEquals(AiJobState.DONE, jobs.load(id)!!.state, jobs.load(id)!!.error)
        assertEquals(listOf("|0+10500|0,20", "|500+5000|0,1,2,3,4,5,6,7,8,9", "|5500+5500|0,1,2,3,4,5,6,7,8,10", "|11000+1500|0,1,2"),
            cuts.map { it.removePrefix("$dir/source/movie.mp4") },
            "nothing seen: a look every 10 s; text at 10 s where none was seen: every strip, the last item reads the rest")
        assertEquals(listOf(Triple(8_750L, 12_250L, "Hello there.")), doc(tool().current!!).cues.map { Triple(it.startMs, it.endMs, it.text) })
        scope.cancel()
    }

    @Test fun noSubtitleMakesNoVersionANewVideoIsRefusedAndAnOldJobReadsAgain() = runTest {
        truth = { "" }
        val t = ocr()
        val (scope, runner) = runner(t)
        val id = t.enqueue(runner, dir, t.plan(video))
        advanceUntilIdle()
        assertEquals(AiJobState.DONE, jobs.load(id)!!.state)
        assertEquals(0, t.resultCues(dir, id))
        assertEquals(old, tool().current)
        assertEquals(1, sent.size, "blank all along: one look at 0 s and one at 10 s, one sheet")

        val next = t.enqueue(runner, dir, VideoOcr.Plan(listOf(0L), video.durationMs))
        val p = (store.open(dir) as CoreResult.Ok).value
        store.save(dir, p.copy(subtitles = p.subtitles!!.copy(video = video.copy(sizeBytes = 10))))
        advanceUntilIdle()
        val failed = jobs.load(next)!!
        assertEquals(AiJobState.FAILED, failed.state)
        assertEquals(VideoOcr.VIDEO_CHANGED, failed.error)
        assertEquals(1, sent.size, "nothing is sent for the changed video")

        val request = "${VideoOcr.jobDir(dir, id)}/${VideoOcr.REQUEST}"
        fs.writeDurably(request, fs.read(request).decodeToString().replace(Regex(""",\s*"version":\s*2"""), "").encodeToByteArray())
        assertEquals(VideoOcr.OLD_JOB, assertFailsWith<IllegalStateException> { t.runItem(dir, id, VideoOcr.item(0)) }.message)
        scope.cancel()
    }
    /** Each strip's first 8 bytes say its source time; [stripCuts] = (start+length|picks, width×height) of each cut. */
    private val stripCuts = mutableListOf<String>()
    private val stripCutter = OcrStripCutter { movie, start, length, picks, w, h, out, _ ->
        stripCuts += "$movie|$start+$length|${picks.joinToString(",")}|${w}x$h"
        val bytes = ByteArray(picks.size * w * h * 3)
        picks.forEachIndexed { k, pick -> val at = start + pick * 500L; for (b in 0 until 8) bytes[k * w * h * 3 + b] = (at shr (8 * b)).toByte() }
        fs.writeDurably(out, bytes)
        null
    }
    private val readAt = mutableListOf<Long>()
    private val sha = "e".repeat(64)
    private val catalog = OnDeviceCatalog(models = listOf(OnDeviceModel("pp-ocr", OnDeviceModel.OCR, files = listOf(ModelFile("det.onnx", "https://x/det", 4, sha)), gate = mapOf("zh" to "default"))))
    private val modelStore = OnDeviceModelStore(fs, "/app/models", object : ModelFiles {
        override suspend fun download(url: String, to: String, bytes: Long, sha256: String, progress: (Long) -> Unit): ModelFetch {
            fs.writeDurably(to, ByteArray(bytes.toInt())); return ModelFetch.Done
        }
        override fun deleteDir(dir: String) = true
    })
    /** The subtitle centred at the bottom; with "Hello there." also a sign at the left (the film's own text, dropped by SubtitleLines). */
    private val engines = object : OnDeviceEngines {
        override fun speech(store: OnDeviceModelStore, catalog: OnDeviceCatalog, lang: String?, model: String?): OnDeviceSpeech? = null
        override fun ocr(store: OnDeviceModelStore, catalog: OnDeviceCatalog): OnDeviceOcr? = if (!store.ready(catalog.models)) null else object : OnDeviceOcr {
            override suspend fun lines(image: RgbImage): List<OcrLine> {
                var at = 0L
                for (b in 0 until 8) at = at or ((image.rgb[b].toLong() and 0xFF) shl (8 * b))
                readAt += at
                val sub = truth(at).takeIf { it.isNotBlank() }?.let { OcrLine(it, image.width / 2 - 200, 150, image.width / 2 + 200, 190, 36, 0.95f) }
                val sign = if (at == 1_000L) OcrLine("EXIT", 20, 20, 120, 60, 36, 0.9f) else null
                return listOfNotNull(sign, sub)
            }
            override fun close() {}
        }
    }

    private fun TestScope.onDeviceOcr(provider: OcrProvider? = null): Pair<VideoOcr, OcrOnDevice> {
        val read = OcrOnDevice(modelStore, { catalog }, engines, this)
        return VideoOcr(session, fs, null, provider, cutter = OcrFakes.cutter(fs, cuts), scanner = OcrFakes.scanner(fs, { truth(it) }, { seen(it) }, scans),
            onDevice = read, stripCutter = stripCutter) to read
    }

    @Test fun onDeviceReadsThePickedStripsSendsNothingAndKeepsOnlyTheSubtitleLines() = runTest {
        val (t, read) = onDeviceOcr()
        assertTrue(t.onDeviceOffered)
        read.download()!!.join()
        val (scope, runner) = runner(t)
        val id = t.enqueue(runner, dir, t.plan(video), VideoOcr.Request.ON_DEVICE)
        advanceUntilIdle()
        val job = jobs.load(id)!!
        assertEquals(AiJobState.DONE, job.state, job.error)
        assertEquals(VideoOcr.ON_DEVICE_RPM, job.rpm)
        assertTrue(sent.isEmpty() && cuts.isEmpty(), "no sheet, no request")
        assertEquals(listOf("0+12300"), scans, "the same scan")
        assertEquals(listOf("$dir/source/movie.mp4|0+8000|0,2,6,12,15|1280x230"), stripCuts, "the same picked strips, at the film's width")
        assertEquals(listOf(0L, 1_000L, 3_000L, 6_000L, 7_500L), readAt)
        val st = doc(tool().current!!)
        assertEquals(old, st.derivedFrom)
        assertEquals(SubtitleDoc.SOURCE_OCR, st.source)
        assertEquals(listOf(Triple(750L, 2_750L, "Hello there."), Triple(5_750L, 7_250L, "Second line")),
            st.cues.map { Triple(it.startMs, it.endMs, it.text) }, "the sign at the left is not a subtitle")
        scope.cancel()
    }

    @Test fun onDeviceWithoutItsModelFailsAndSaysWhy() = runTest {
        val (t, _) = onDeviceOcr(provider = reader)
        val (scope, runner) = runner(t)
        val id = t.enqueue(runner, dir, t.plan(video), VideoOcr.Request.ON_DEVICE)
        advanceUntilIdle()
        assertEquals(VideoOcr.NO_ON_DEVICE, jobs.load(id)!!.error)
        assertTrue(sent.isEmpty() && stripCuts.isEmpty(), "no fallback to Gemini by itself")
        assertEquals(old, tool().current)
        scope.cancel()
    }
}
