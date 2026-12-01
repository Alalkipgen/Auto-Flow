package io.github.alalkipgen.autoflow.ui.subtitles

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.ocr.OcrProvider
import io.github.alalkipgen.autoflow.ai.ocr.SheetOcr
import io.github.alalkipgen.autoflow.ai.retry.isBusy
import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.hash.Sha256
import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.core.io.joinPath
import io.github.alalkipgen.autoflow.core.model.ArtifactKind
import io.github.alalkipgen.autoflow.core.model.CoreJson
import io.github.alalkipgen.autoflow.core.model.SourceVideo
import io.github.alalkipgen.autoflow.core.model.SubtitlesTool
import io.github.alalkipgen.autoflow.core.recap.AiItemPaused
import io.github.alalkipgen.autoflow.core.recap.AiJob
import io.github.alalkipgen.autoflow.core.recap.AiJobKind
import io.github.alalkipgen.autoflow.core.recap.AiJobRunner
import io.github.alalkipgen.autoflow.core.recap.AiTimingStage
import io.github.alalkipgen.autoflow.core.recap.timedAiStage
import io.github.alalkipgen.autoflow.core.store.ArtifactStore
import io.github.alalkipgen.autoflow.core.subtitles.OcrCues
import io.github.alalkipgen.autoflow.core.subtitles.OcrRead
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleDoc
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleOps
import io.github.alalkipgen.autoflow.media.ocr.OcrSheets
import io.github.alalkipgen.autoflow.media.tool.ToolExec
import io.github.alalkipgen.autoflow.ui.media.MediaTools
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlin.time.Clock

/** Cuts one sheet picture: [durationMs] of [movie] from [startMs] → [out] (an image2 pattern); null = done, else why not. */
fun interface OcrSheetCutter {
    suspend fun cut(movie: String, startMs: Long, durationMs: Long, out: String, workDir: String): String?
}

/**
 * Read burned-in subtitles of a Subtitles project (N-9b, D-190; D-189's pipeline at the rate that passed): a resumable
 * OCR_SUBTITLES job of the project folder, one item per sheet (`o<start ms>`: [OcrSheets.rows] frames, 5 s at 2 fps).
 * Each item cuts its sheet with ffmpeg ([OcrSheets]), reads it ([SheetOcr], one request) and saves every strip's
 * reading in source time to `.cache/jobs/<job>/o<start>.json`; a saved sheet is never sent again (Resume sends only
 * the rest); strips that stay unreadable are left out (the dedupe bridges one). When the last sheet is saved,
 * [OcrCues] makes the cues and a new `st` (`ocr`, after the current version) becomes `subtitles.current`; no cue found =
 * no new version.
 */
class VideoOcr(
    private val session: ProjectSession,
    private val fs: FileSystem,
    private val media: MediaTools?,
    private val provider: OcrProvider?,
    private val sheets: OcrSheets = OcrSheets(),
    private val cutter: OcrSheetCutter? = null,
    private val clock: Clock = Clock.System,
) {
    /** What Read burned-in subtitles would send: one request per sheet, starting at [starts]. */
    data class Plan(val starts: List<Long>, val videoMs: Long) {
        val requests: Int get() = starts.size
    }

    /** What the job was asked (written once at enqueue): the video and the sheet settings, so Resume reads the same way. */
    @Serializable
    data class Request(val videoKey: String, val durationMs: Long, val fps: Double, val rows: Int, val width: Int, val bottomShare: Double,
        val starts: List<Long>) {
        fun sheets(): OcrSheets = OcrSheets(fps = fps, rows = rows, width = width, bottomShare = bottomShare)
    }

    @Serializable
    data class Read(val atMs: Long, val text: String)

    /** One saved sheet: its readings in source time; [unread] = strips that stayed unreadable. */
    @Serializable
    data class Sheet(val reads: List<Read>, val unread: Int = 0)

    val available: Boolean get() = provider != null

    private val pausing = MutableStateFlow(emptySet<String>())
    fun pause(jobId: String) = pausing.update { it + jobId }
    fun clearPause(jobId: String) = pausing.update { it - jobId }

    /** Cues of the finished job [jobId] (0 = none found, no new version), null while it is not finished. */
    fun resultCues(dir: String, jobId: String): Int? = runCatching { fs.read(joinPath(jobDir(dir, jobId), RESULT)).decodeToString() }.getOrNull()
        ?.substringAfter("\"cues\":", "")?.substringBefore('}')?.trim()?.toIntOrNull()

    /** The sheets of [video]: every [OcrSheets.rows] frames from 0 to its end. */
    fun plan(video: SourceVideo): Plan {
        val sheetMs = sheets.rows * sheets.stepMs
        return Plan((0 until sheets.sheets(video.durationMs)).map { it * sheetMs }, video.durationMs)
    }

    suspend fun enqueue(runner: AiJobRunner, dir: String, plan: Plan): String {
        val project = session.projectAt(dir) ?: error("The project in $dir cannot be read")
        val video = project.subtitles?.video ?: error("${project.name} has no video")
        val id = "oc-${project.id}-${clock.now().toEpochMilliseconds()}-${kotlin.random.Random.nextInt(0x1000000).toString(16)}"
        val s = sheets
        val request = Request(VideoTranscriber.videoKey(video), video.durationMs, s.fps, s.rows, s.width, s.bottomShare, plan.starts)
        fs.createDirectories(jobDir(dir, id))
        fs.writeDurably(joinPath(jobDir(dir, id), REQUEST), CoreJson.encodeToString(Request.serializer(), request).encodeToByteArray())
        val items = plan.starts.map(::item)
        val key = Sha256.hex((listOf(project.id, request.videoKey, s.filter()) + items).joinToString("|").encodeToByteArray())
        return runner.enqueue(AiJob(id, AiJobKind.OCR_SUBTITLES, dir, items, rpm = RPM, inputKey = key))
    }

    fun isItemDone(dir: String, jobId: String, item: String): Boolean =
        start(item)?.let { fs.exists(joinPath(jobDir(dir, jobId), item(it) + ".json")) } ?: false

    /**
     * One sheet of job [jobId]. Throws [AiItemPaused] when Gemini is only busy (Resume goes on), else an exception with
     * the reason (the job fails and keeps this sheet and the rest; saved sheets stay saved).
     */
    suspend fun runItem(dir: String, jobId: String, item: String) {
        val start = start(item) ?: error("This Read subtitles job has an unreadable item: $item")
        val request = request(dir, jobId) ?: error("This Read subtitles job's request is missing in $dir")
        if (!isItemDone(dir, jobId, item)) {
            if (jobId in pausing.value) throw AiItemPaused(PAUSED)
            val p = provider ?: error(NO_GEMINI)
            val video = video(dir, request)
            val s = request.sheets()
            val length = minOf(s.rows * s.stepMs, request.durationMs - start)
            val folder = jobDir(dir, jobId)
            val picture = timedAiStage(AiTimingStage.MEDIA_PREP) {
                val movie = joinPath(dir, video.file)
                val out = joinPath(folder, "sheet-%02d.jpg")
                val problem = if (cutter != null) cutter.cut(movie, start, length, out, dir)
                    else withContext(Dispatchers.Default) { (ffmpegCutter(s) ?: error(NO_FFMPEG)).cut(movie, start, length, out, dir) }
                problem?.let { error("Cannot cut the picture: $it") }
                runCatching { fs.read(joinPath(folder, "sheet-01.jpg")) }.getOrNull()?.takeIf { it.isNotEmpty() }
                    ?: error("Cannot cut the picture: no sheet was written")
            }
            when (val r = SheetOcr(p).read(picture, s.rows)) {
                is AiResult.Ok -> timedAiStage(AiTimingStage.SAVE) {
                    val reads = (0 until s.rows).map { it to s.atMs(start, 0, it) }.filter { (_, at) -> at < start + length }
                        .mapNotNull { (strip, at) -> r.value.texts[strip + 1]?.let { Read(at, it) } }
                    val path = joinPath(folder, item(start) + ".json")
                    fs.writeDurably("$path.tmp", CoreJson.encodeToString(Sheet.serializer(), Sheet(reads, r.value.unresolved.size)).encodeToByteArray())
                    fs.atomicMove("$path.tmp", path)
                }
                is AiResult.RateLimited -> throw AiItemPaused("Gemini is busy (${r.message.ifBlank { "rate limited" }}). Resume to go on.")
                is AiResult.Failed -> if (r.isBusy()) throw AiItemPaused("Gemini is busy (${r.msg}). Resume to go on.") else error("Gemini: ${r.msg}")
                is AiResult.Deferred -> error(r.instruction)
            }
        }
        finish(dir, jobId, request)
    }

    /** Once every sheet is saved (and not yet joined): the cues → a new `st` → `subtitles.current`; `result.json` marks it done. */
    private fun finish(dir: String, jobId: String, request: Request) {
        val folder = jobDir(dir, jobId)
        if (fs.exists(joinPath(folder, RESULT))) return
        val reads = request.starts.flatMap { start ->
            val text = runCatching { fs.read(joinPath(folder, item(start) + ".json")).decodeToString() }.getOrNull() ?: return
            CoreJson.decodeFromString(Sheet.serializer(), text).reads.map { OcrRead(it.atMs, it.text) }
        }
        val cues = OcrCues.cues(reads, request.sheets().stepMs).map { it.copy(endMs = minOf(it.endMs, request.durationMs)) }
            .filter { it.endMs > it.startMs }
        if (cues.isNotEmpty()) {
            val store = ArtifactStore(fs, dir, clock)
            val project = session.projectAt(dir) ?: error("The project in $dir cannot be read")
            var problem: String? = null
            val updated = session.update(dir, project.id) { p ->
                val tool = p.subtitles ?: SubtitlesTool()
                if (tool.video?.let(VideoTranscriber::videoKey) != request.videoKey) { problem = VIDEO_CHANGED; return@update p }
                val doc = SubtitleOps.fromCues(cues, SubtitleDoc.SOURCE_OCR).copy(derivedFrom = tool.current)
                when (val put = store.put(CoreJson.encodeToString(SubtitleDoc.serializer(), doc).encodeToByteArray(), ArtifactKind.SUBTITLES, "json")) {
                    is CoreResult.Ok -> p.copy(subtitles = tool.copy(current = put.value.id))
                    is CoreResult.Err -> { problem = put.error.message; p }
                }
            }
            problem?.let { error(it) }
            (updated as? CoreResult.Err)?.let { error(it.error.message) }
        }
        fs.writeDurably(joinPath(folder, RESULT), """{"cues":${cues.size}}""".encodeToByteArray())
    }

    private fun request(dir: String, jobId: String): Request? =
        runCatching { CoreJson.decodeFromString(Request.serializer(), fs.read(joinPath(jobDir(dir, jobId), REQUEST)).decodeToString()) }.getOrNull()

    private fun video(dir: String, request: Request): SourceVideo {
        val project = session.projectAt(dir) ?: error("The project in $dir cannot be read")
        val video = project.subtitles?.video ?: error("${project.name} has no video")
        if (VideoTranscriber.videoKey(video) != request.videoKey) error(VIDEO_CHANGED)
        return video
    }

    private fun ffmpegCutter(s: OcrSheets): OcrSheetCutter? {
        val runner = media?.runner ?: return null
        val ffmpeg = media.ffmpeg() ?: return null
        return OcrSheetCutter { movie, startMs, durationMs, out, workDir ->
            when (val r = runner.run(listOf(ffmpeg, "-hide_banner") + s.args(movie, startMs, durationMs, out), workDir, CUT_TIMEOUT_MS, keepOutput = false) {}) {
                is ToolExec.CannotStart -> "ffmpeg cannot start: ${r.message}"
                is ToolExec.Done -> when {
                    r.timedOut -> "ffmpeg took longer than ${CUT_TIMEOUT_MS / 1000} s"
                    r.exitCode != 0 -> r.tail.lastOrNull { it.isNotBlank() } ?: "ffmpeg exit ${r.exitCode}"
                    else -> null
                }
            }
        }
    }

    companion object {
        /** The pace the bench ran at (D-189): one sheet request every 7.5 s. */
        const val RPM = 8
        const val REQUEST = "request.json"
        const val RESULT = "result.json"
        const val PAUSED = "Paused. Resume sends only the pictures left."
        const val NO_GEMINI = "Gemini is not set up, so the subtitles in the picture cannot be read. Add a key in Settings."
        const val NO_FFMPEG = "ffmpeg is not available, so the video's picture cannot be cut."
        const val VIDEO_CHANGED = "The video changed since this reading started. Read the subtitles again."
        private const val CUT_TIMEOUT_MS = 120_000L

        fun item(startMs: Long): String = "o$startMs"
        fun start(item: String): Long? = item.removePrefix("o").takeIf { item.startsWith("o") }?.toLongOrNull()?.takeIf { it >= 0 }
        fun jobDir(dir: String, jobId: String): String = VideoTranscriber.jobDir(dir, jobId)
    }
}
