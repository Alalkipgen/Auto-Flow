package io.github.alalkipgen.autoflow.ui.subtitles

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.Usage
import io.github.alalkipgen.autoflow.ai.ocr.OcrProvider
import io.github.alalkipgen.autoflow.core.CoreResult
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
 * N-9b with a fake reader and a fake sheet cutter: one OCR_SUBTITLES item per 5 s sheet (2 fps × 10), each sheet cut
 * from its own start (the last one shorter), each strip's reading in source time, and at the end the deduped cues as a
 * new `st` (`ocr`) after the current version. Busy pauses and Resume sends only the sheets left; no subtitle = no new
 * version; a new source video is refused.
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
    private val cuts = mutableListOf<String>()
    private val sent = mutableListOf<Long>()
    private val answers = mutableMapOf<Int, AiResult<JsonElement>>()
    private val cutter = OcrSheetCutter { movie, start, length, out, _ ->
        cuts += "$movie|$start+$length"; fs.writeDurably(out.replace("%02d", "01"), "$start".encodeToByteArray()); null
    }
    private val reader = object : OcrProvider {
        override suspend fun readStrips(sheet: ByteArray, mime: String, rows: Int, ask: List<Int>, note: String?): AiResult<JsonElement> {
            val start = sheet.decodeToString().toLong()
            sent += start
            answers[sent.size]?.let { return it }
            val strips = ask.joinToString(",") { n -> """{"n":$n,"text":${Json.encodeToString(String.serializer(), truth(start + (n - 1) * 500L))}}""" }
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

    private fun ocr(provider: OcrProvider? = reader) = VideoOcr(session, fs, null, provider, cutter = cutter)

    private fun TestScope.runner(t: VideoOcr): Pair<CoroutineScope, DesktopAiJobRunner> {
        val scope = CoroutineScope(coroutineContext + Job(coroutineContext[Job]))
        return scope to DesktopAiJobRunner(jobs, scope, RecapJobProcessor({ null }, { null }, ocr = { t }), pacer = { RpmPacer(1_000) })
    }

    private fun tool(): SubtitlesTool = (store.open(dir) as CoreResult.Ok).value.subtitles!!
    private fun doc(id: ArtifactId): SubtitleDoc =
        CoreJson.decodeFromString(SubtitleDoc.serializer(), (ArtifactStore(fs, dir).readBytes(id) as CoreResult.Ok).value.decodeToString())

    @Test fun planIsOneSheetPerFiveSecondsAndSendsNothing() {
        val plan = ocr().plan(video)
        assertEquals(listOf(0L, 5_000L, 10_000L), plan.starts)
        assertEquals(3, plan.requests)
        assertTrue(cuts.isEmpty() && sent.isEmpty())
    }

    @Test fun eachSheetIsSentOnceAndTheCuesBecomeANewVersionAfterTheCurrentOne() = runTest {
        val t = ocr()
        val (scope, runner) = runner(t)
        val id = t.enqueue(runner, dir, t.plan(video))
        advanceUntilIdle()
        val job = jobs.load(id)!!
        assertEquals(AiJobKind.OCR_SUBTITLES, job.kind)
        assertEquals(AiJobState.DONE, job.state, job.error)
        assertEquals(listOf("$dir/source/movie.mp4|0+5000", "$dir/source/movie.mp4|5000+5000", "$dir/source/movie.mp4|10000+2300"), cuts)
        assertEquals(listOf(0L, 5_000L, 10_000L), sent)
        val now = tool().current!!
        val st = doc(now)
        assertEquals(old, st.derivedFrom, "after the current version (Undo-able, nothing overwritten)")
        assertEquals(SubtitleDoc.SOURCE_OCR, st.source)
        assertEquals(listOf(Triple(750L, 2_750L, "Hello there."), Triple(5_750L, 7_250L, "Second line")),
            st.cues.map { Triple(it.startMs, it.endMs, it.text) }, "half a step either side of the frames that show it")
        assertEquals(2, t.resultCues(dir, id))
        assertEquals("Old line", doc(old).cues.single().text)
        t.runItem(dir, id, VideoOcr.item(10_000))
        assertEquals(now, tool().current, "running the last item again makes no second version")
        assertEquals(3, sent.size)
        scope.cancel()
    }

    @Test fun busyPausesAndResumeSendsOnlyTheSheetsLeft() = runTest {
        answers[2] = AiResult.Failed("http_503", "overloaded")
        val t = ocr()
        val (scope, runner) = runner(t)
        val id = t.enqueue(runner, dir, t.plan(video))
        advanceUntilIdle()
        assertEquals(AiJobState.PAUSED, jobs.load(id)!!.state)
        assertTrue(t.isItemDone(dir, id, VideoOcr.item(0)))
        assertFalse(t.isItemDone(dir, id, VideoOcr.item(5_000)))
        assertEquals(old, tool().current, "nothing changes before every sheet is in")
        assertNull(t.resultCues(dir, id))
        scope.cancel()

        val again = ocr()
        val (scope2, runner2) = runner(again)
        runner2.enqueue(jobs.load(id)!!)
        advanceUntilIdle()
        assertEquals(AiJobState.DONE, jobs.load(id)!!.state)
        assertEquals(listOf(0L, 5_000L, 5_000L, 10_000L), sent, "the saved first sheet is not sent again")
        assertEquals(2, doc(tool().current!!).cues.size)
        scope2.cancel()
    }

    @Test fun noSubtitleMakesNoVersionAndANewVideoIsRefused() = runTest {
        truth = { "" }
        val t = ocr()
        val (scope, runner) = runner(t)
        val id = t.enqueue(runner, dir, t.plan(video))
        advanceUntilIdle()
        assertEquals(AiJobState.DONE, jobs.load(id)!!.state)
        assertEquals(0, t.resultCues(dir, id))
        assertEquals(old, tool().current)

        val next = t.enqueue(runner, dir, VideoOcr.Plan(listOf(0L), video.durationMs))
        val p = (store.open(dir) as CoreResult.Ok).value
        store.save(dir, p.copy(subtitles = p.subtitles!!.copy(video = video.copy(sizeBytes = 10))))
        advanceUntilIdle()
        val failed = jobs.load(next)!!
        assertEquals(AiJobState.FAILED, failed.state)
        assertEquals(VideoOcr.VIDEO_CHANGED, failed.error)
        assertEquals(3, sent.size, "nothing is sent for the changed video")
        scope.cancel()
    }
}
