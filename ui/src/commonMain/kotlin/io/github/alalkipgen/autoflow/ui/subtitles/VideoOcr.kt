package io.github.alalkipgen.autoflow.ui.subtitles

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.ocr.OcrProvider
import io.github.alalkipgen.autoflow.ai.ocr.SheetOcr
import io.github.alalkipgen.autoflow.ai.retry.isBusy
import io.github.alalkipgen.autoflow.ui.jobs.pauseText
import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.hash.Sha256
import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.core.io.joinPath
import io.github.alalkipgen.autoflow.core.model.ArtifactKind
import io.github.alalkipgen.autoflow.core.model.CoreJson
import io.github.alalkipgen.autoflow.core.model.SourceVideo
import io.github.alalkipgen.autoflow.core.model.SubtitlesTool
import io.github.alalkipgen.autoflow.core.ondevice.OcrLine
import io.github.alalkipgen.autoflow.core.ondevice.PpOcr
import io.github.alalkipgen.autoflow.core.ondevice.RgbImage
import io.github.alalkipgen.autoflow.core.ondevice.SubtitleLines
import io.github.alalkipgen.autoflow.core.recap.AiItemPaused
import io.github.alalkipgen.autoflow.core.recap.AiJob
import io.github.alalkipgen.autoflow.core.recap.AiJobKind
import io.github.alalkipgen.autoflow.core.recap.withBudget
import io.github.alalkipgen.autoflow.core.recap.AiJobRunner
import io.github.alalkipgen.autoflow.core.recap.AiTimingStage
import io.github.alalkipgen.autoflow.core.recap.timedAiStage
import io.github.alalkipgen.autoflow.core.store.ArtifactStore
import io.github.alalkipgen.autoflow.core.subtitles.OcrCues
import io.github.alalkipgen.autoflow.core.subtitles.OcrDedupe
import io.github.alalkipgen.autoflow.core.subtitles.OcrRead
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleDoc
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleOps
import io.github.alalkipgen.autoflow.media.ocr.OcrSheets
import io.github.alalkipgen.autoflow.media.tool.ToolExec
import io.github.alalkipgen.autoflow.ui.media.MediaTools
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceFailure
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceOffer
import io.github.alalkipgen.autoflow.ui.ondevice.OcrOnDevice
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlin.time.Clock

/** Cuts one sheet picture of the frames [picks] (0 = the frame at [startMs]) of [durationMs] of [movie] → [out] (an image2 pattern); null = done, else why not. */
fun interface OcrSheetCutter {
    suspend fun cut(movie: String, startMs: Long, durationMs: Long, picks: List<Int>, out: String, workDir: String): String?
}

/** The band of the frames [picks] (0 = the frame at [startMs]) as raw RGB [width] × [height] each → [out]; null = done, else why not. */
fun interface OcrStripCutter {
    suspend fun cut(movie: String, startMs: Long, durationMs: Long, picks: List<Int>, width: Int, height: Int, out: String, workDir: String): String?
}

/** [durationMs] of [movie] from [startMs] → [out], the subtitle band of each frame as raw gray strips [width] × [height]; null = done. */
fun interface OcrStripScanner {
    suspend fun scan(movie: String, startMs: Long, durationMs: Long, width: Int, height: Int, out: String, workDir: String): String?
}

/**
 * Read burned-in subtitles of a Subtitles project (the Gemini OCR pipeline at the rate that passed): a resumable
 * OCR_SUBTITLES job of the project folder. The changed-strips dedupe: the first item scans the whole video once with ffmpeg — no
 * request — and [OcrDedupe] keeps only the strips (2 fps) whose subtitle changed (`scan.json`); each item `g<n>` then
 * cuts the next [OcrSheets.rows] of those strips as one sheet, reads it ([SheetOcr], one request) and adds every
 * strip's reading in source time to `.cache/jobs/<job>/reads.json`; a read strip is never sent again (Resume sends only
 * the rest). The items are the sheets without the dedupe — the most it can send; the ones not needed finish at once.
 * When a strip the dedupe saw no subtitle on is read with text, every strip is read instead (the last item reads all
 * that is left). When every strip is read, each unsent strip takes its run's reading, [OcrCues] makes the cues and a new
 * `st` (`ocr`, after the current version) becomes `subtitles.current`; no cue found = no new version. Strips that stay
 * unreadable are left out (the cues bridge one).
 *
 * A job asked [Request.ON_DEVICE] reads the same strips on the device instead — Chinese only, no
 * request: each item cuts its strips' band at the film's width (at most 1280) as RGB, [OcrOnDevice]'s PP-OCRv5 reads
 * their lines (`lines.json`), and when every strip is read [SubtitleLines] keeps the film's subtitle lines (as
 * the OCR gate ran them) before [OcrCues] makes the cues.
 */
class VideoOcr(
    private val session: ProjectSession,
    private val fs: FileSystem,
    private val media: MediaTools?,
    private val provider: OcrProvider?,
    private val sheets: OcrSheets = OcrSheets(),
    private val cutter: OcrSheetCutter? = null,
    private val scanner: OcrStripScanner? = null,
    private val clock: Clock = Clock.System,
    private val onDevice: OcrOnDevice? = null,
    private val stripCutter: OcrStripCutter? = null,
) {
    /** What Read burned-in subtitles would send: one request per sheet, starting at [starts]. */
    data class Plan(val starts: List<Long>, val videoMs: Long) {
        val requests: Int get() = starts.size
    }

    /** What the job was asked (written once at enqueue): the video and the sheet settings, so Resume reads the same way. */
    @Serializable
    data class Request(val videoKey: String, val durationMs: Long, val fps: Double, val rows: Int, val width: Int, val bottomShare: Double,
        val starts: List<Long>, val scanWidth: Int = 0, val scanHeight: Int = 0, val version: Int = 1,
        val engine: String = GEMINI, val bandWidth: Int = 0, val bandHeight: Int = 0) {
        fun sheets(): OcrSheets = OcrSheets(fps = fps, rows = rows, width = width, bottomShare = bottomShare)
        val onDevice: Boolean get() = engine == ON_DEVICE

        companion object {
            const val GEMINI = "gemini"
            const val ON_DEVICE = "on-device"
        }
    }

    /** Every strip read on the device so far — its lines as PP-OCR found them (before [SubtitleLines]). */
    @Serializable
    data class DeviceLines(val strips: Map<Int, List<OcrLine>> = emptyMap())

    @Serializable
    data class Read(val atMs: Long, val text: String)

    /** The video's strips ([count], strip n at n steps), the first of each run ([reps]) and the ones without a stroke ([faint]). */
    @Serializable
    data class Scan(val count: Int, val reps: List<Int>, val faint: List<Int>)

    /** One sheet sent: its [strips], their readings in source time; [unread] = strips that stayed unreadable. */
    @Serializable
    data class Sheet(val strips: List<Int>, val reads: List<Read>, val unread: Int = 0)

    /** Every sheet read so far; [all] = every strip is read (the dedupe could not see this video's subtitles). */
    @Serializable
    data class Reads(val sheets: List<Sheet> = emptyList(), val all: Boolean = false)

    val available: Boolean get() = provider != null

    /** On-device reading is offered here (Chinese subtitles; downloaded or not). */
    val onDeviceOffered: Boolean get() = onDevice?.offers("zh") == true

    /** Subtitle languages the device also reads as a labeled choice (below the bar), from the OCR model's gate. */
    val onDeviceBelow: List<String> get() = onDevice?.let { d -> d.gateLanguages().filter { d.verdict(it) == OnDeviceOffer.BELOW } }.orEmpty()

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

    /** Queues the job of [plan]; [engine] = [Request.GEMINI] or [Request.ON_DEVICE]. */
    suspend fun enqueue(runner: AiJobRunner, dir: String, plan: Plan, engine: String = Request.GEMINI,
        limitTokens: Long? = null, highTokens: Long = 0): String {
        val project = session.projectAt(dir) ?: error("The project in $dir cannot be read")
        val video = project.subtitles?.video ?: error("${project.name} has no video")
        val id = "oc-${project.id}-${clock.now().toEpochMilliseconds()}-${kotlin.random.Random.nextInt(0x1000000).toString(16)}"
        val s = sheets
        val (scanWidth, scanHeight) = OcrDedupe.size(video.width, video.height, s.bottomShare)
        val (bandWidth, bandHeight) = s.bandSize(video.width, video.height)
        val request = Request(VideoTranscriber.videoKey(video), video.durationMs, s.fps, s.rows, s.width, s.bottomShare, plan.starts,
            scanWidth, scanHeight, DEDUPE, engine, bandWidth, bandHeight)
        fs.createDirectories(jobDir(dir, id))
        fs.writeDurably(joinPath(jobDir(dir, id), REQUEST), CoreJson.encodeToString(Request.serializer(), request).encodeToByteArray())
        val items = plan.starts.indices.map(::item)
        val key = Sha256.hex((listOf(project.id, request.videoKey, s.filter()) + (if (request.onDevice) listOf(engine) else emptyList()) + items)
            .joinToString("|").encodeToByteArray())
        return runner.enqueue(AiJob(id, AiJobKind.OCR_SUBTITLES, dir, items, rpm = if (request.onDevice) ON_DEVICE_RPM else RPM, inputKey = key)
            .withBudget(limitTokens.takeIf { !request.onDevice }, highTokens))
    }

    /** Slot [item] is done: its sheet is read, or the scan left nothing to read for it. */
    fun isItemDone(dir: String, jobId: String, item: String): Boolean {
        val n = slot(item) ?: return false
        val folder = jobDir(dir, jobId)
        val reads = reads(folder)
        if (reads.sheets.size > n) return true
        val scan = scan(folder) ?: return false
        return pending(scan, reads).isEmpty()
    }

    /**
     * Slot [item] of job [jobId]: the scan first (once), then the next sheet of strips to read. Throws [AiItemPaused]
     * when Gemini is only busy (Resume goes on), else an exception with the reason (the job fails and keeps what is
     * read; read strips stay read).
     */
    suspend fun runItem(dir: String, jobId: String, item: String) {
        val n = slot(item) ?: error("This Read subtitles job has an unreadable item: $item")
        val request = request(dir, jobId) ?: error("This Read subtitles job's request is missing in $dir")
        if (request.version < DEDUPE) error(OLD_JOB)
        val folder = jobDir(dir, jobId)
        if (!isItemDone(dir, jobId, item)) {
            if (jobId in pausing.value) throw AiItemPaused(PAUSED)
            val p = if (request.onDevice) null else provider ?: error(NO_GEMINI)
            val engine = if (request.onDevice) OnDeviceFailure.guard { onDevice?.engine() } ?: error(NO_ON_DEVICE) else null
            val video = video(dir, request)
            val s = request.sheets()
            val movie = joinPath(dir, video.file)
            val scan = scan(folder) ?: timedAiStage(AiTimingStage.MEDIA_PREP) { scanVideo(dir, folder, movie, request, s) }
            // The last slot reads all that is left (a switch to every strip can need more sheets than slots are left).
            do {
                val reads = reads(folder)
                val strips = pending(scan, reads).take(s.rows)
                if (strips.isEmpty()) break
                if (engine != null) readOnDevice(dir, folder, movie, request, s, engine, strips, scan, reads)
                else readSheet(dir, folder, movie, s, p!!, strips, scan, reads)
            } while (n == request.starts.size - 1)
        }
        finish(dir, jobId, request)
    }

    private suspend fun readSheet(dir: String, folder: String, movie: String, s: OcrSheets, p: OcrProvider, strips: List<Int>, scan: Scan, reads: Reads) {
        val first = strips.first()
        val picture = timedAiStage(AiTimingStage.MEDIA_PREP) {
            val out = joinPath(folder, "sheet-%02d.jpg")
            val start = first * s.stepMs
            val length = (strips.last() - first + 1) * s.stepMs
            val picks = strips.map { it - first }
            val problem = if (cutter != null) cutter.cut(movie, start, length, picks, out, dir)
                else withContext(Dispatchers.Default) { (ffmpegCutter(s) ?: error(NO_FFMPEG)).cut(movie, start, length, picks, out, dir) }
            problem?.let { error("Cannot cut the picture: $it") }
            runCatching { fs.read(joinPath(folder, "sheet-01.jpg")) }.getOrNull()?.takeIf { it.isNotEmpty() }
                ?: error("Cannot cut the picture: no sheet was written")
        }
        when (val r = SheetOcr(p).read(picture, s.rows)) {
            is AiResult.Ok -> timedAiStage(AiTimingStage.SAVE) {
                val got = strips.mapIndexedNotNull { k, strip -> r.value.texts[k + 1]?.let { Read(strip * s.stepMs, it) } }
                val blind = got.any { it.text.isNotBlank() && (it.atMs / s.stepMs).toInt() in scan.faint }
                val next = Reads(reads.sheets + Sheet(strips, got, r.value.unresolved.keys.count { it <= strips.size }), reads.all || blind)
                val path = joinPath(folder, READS)
                fs.writeDurably("$path.tmp", CoreJson.encodeToString(Reads.serializer(), next).encodeToByteArray())
                fs.atomicMove("$path.tmp", path)
            }
            is AiResult.RateLimited -> throw AiItemPaused("Gemini is busy (${r.message.ifBlank { "rate limited" }}). Resume to go on.")
            is AiResult.Failed -> if (r.isBusy()) throw AiItemPaused(r.pauseText("Gemini")) else error("Gemini: ${r.msg}")
            is AiResult.Deferred -> error(r.instruction)
        }
    }

    /** [strips] read on the device — their band as RGB, PP-OCR's lines kept per strip; nothing is sent. */
    private suspend fun readOnDevice(dir: String, folder: String, movie: String, request: Request, s: OcrSheets,
        engine: io.github.alalkipgen.autoflow.core.ondevice.OnDeviceOcr, strips: List<Int>, scan: Scan, reads: Reads) {
        val first = strips.first()
        val (w, h) = if (request.bandWidth > 0 && request.bandHeight > 0) request.bandWidth to request.bandHeight else s.bandSize(0, 0)
        val frame = w * h * 3
        val raw = timedAiStage(AiTimingStage.MEDIA_PREP) {
            val out = joinPath(folder, "strips.rgb")
            val start = first * s.stepMs
            val length = (strips.last() - first + 1) * s.stepMs
            val picks = strips.map { it - first }
            val problem = if (stripCutter != null) stripCutter.cut(movie, start, length, picks, w, h, out, dir)
                else withContext(Dispatchers.Default) { (ffmpegStripCutter(s) ?: error(NO_FFMPEG)).cut(movie, start, length, picks, w, h, out, dir) }
            problem?.let { error("Cannot cut the picture: $it") }
            val bytes = runCatching { fs.read(out) }.getOrNull()?.takeIf { it.size >= frame } ?: error("Cannot cut the picture: no strip was written")
            runCatching { fs.writeDurably(out, ByteArray(0)) }
            bytes
        }
        val got = raw.size / frame
        // ffmpeg can stop a frame early at the end: a missing strip shows what the last one showed.
        val found = strips.mapIndexed { k, strip ->
            val at = minOf(k, got - 1) * frame
            strip to OnDeviceFailure.guard { engine.lines(RgbImage(w, h, raw.copyOfRange(at, at + frame))) }
        }
        timedAiStage(AiTimingStage.SAVE) {
            val lines = deviceLines(folder)
            val linesPath = joinPath(folder, LINES)
            fs.writeDurably("$linesPath.tmp", CoreJson.encodeToString(DeviceLines.serializer(), DeviceLines(lines.strips + found)).encodeToByteArray())
            fs.atomicMove("$linesPath.tmp", linesPath)
            val blind = found.any { (strip, l) -> l.isNotEmpty() && strip in scan.faint }
            val next = Reads(reads.sheets + Sheet(strips, emptyList()), reads.all || blind)
            val path = joinPath(folder, READS)
            fs.writeDurably("$path.tmp", CoreJson.encodeToString(Reads.serializer(), next).encodeToByteArray())
            fs.atomicMove("$path.tmp", path)
        }
    }

    /** The whole video's band in [SCAN_CHUNK_MS] parts (a small file at a time) → [OcrDedupe] → `scan.json`. */
    private suspend fun scanVideo(dir: String, folder: String, movie: String, request: Request, s: OcrSheets): Scan {
        val (w, h) = if (request.scanWidth > 0 && request.scanHeight > 0) request.scanWidth to request.scanHeight
            else OcrDedupe.size(0, 0, s.bottomShare)
        val frame = w * h
        val dedupe = OcrDedupe(w, h)
        val out = joinPath(folder, "scan.gray")
        var at = 0L
        while (at < request.durationMs) {
            val length = minOf(SCAN_CHUNK_MS, request.durationMs - at)
            val problem = if (scanner != null) scanner.scan(movie, at, length, w, h, out, dir)
                else withContext(Dispatchers.Default) { (ffmpegScanner(s) ?: error(NO_FFMPEG)).scan(movie, at, length, w, h, out, dir) }
            problem?.let { error("Cannot look at the picture: $it") }
            val gray = runCatching { fs.read(out) }.getOrNull() ?: error("Cannot look at the picture: nothing was written")
            val expected = ((length * s.fps + 999) / 1000).toInt()
            val got = minOf(gray.size / frame, expected)
            if (got == 0) error("Cannot look at the picture: nothing was written")
            // ffmpeg can stop a frame early at the end: the missing strips show what the last one showed.
            for (i in 0 until expected) dedupe.add(gray, minOf(i, got - 1) * frame)
            at += length
        }
        runCatching { fs.writeDurably(out, ByteArray(0)) } // the strips are not needed again
        val scan = Scan(dedupe.count, dedupe.reps, dedupe.faint)
        val path = joinPath(folder, SCAN)
        fs.writeDurably("$path.tmp", CoreJson.encodeToString(Scan.serializer(), scan).encodeToByteArray())
        fs.atomicMove("$path.tmp", path)
        return scan
    }

    /** Once every strip to read is read (and not yet joined): the cues → a new `st` → `subtitles.current`; `result.json` marks it done. */
    private fun finish(dir: String, jobId: String, request: Request) {
        val folder = jobDir(dir, jobId)
        if (fs.exists(joinPath(folder, RESULT))) return
        val scan = scan(folder) ?: return
        val done = reads(folder)
        if (pending(scan, done).isNotEmpty()) return
        val step = request.sheets().stepMs
        val reads = if (request.onDevice) deviceReads(folder, request, scan, step) else {
            val read = done.sheets.flatMap { it.reads }.associateBy { (it.atMs / step).toInt() }
            val sent = done.sheets.flatMapTo(HashSet()) { it.strips }
            var rep = -1
            var k = 0
            (0 until scan.count).mapNotNull { n ->
                while (k < scan.reps.size && scan.reps[k] <= n) rep = scan.reps[k++]
                val text = read[n]?.text ?: if (n in sent || done.all) null else read[rep]?.text
                text?.let { OcrRead(n * step, it) }
            }
        }
        val cues = OcrCues.cues(reads, step).map { it.copy(endMs = minOf(it.endMs, request.durationMs)) }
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

    /**
     * Each strip takes its own lines, else its run's (the dedupe's first strip), as the OCR gate's bench did; then
     * [SubtitleLines] keeps the film's subtitle lines over the whole video and each strip reads as their text.
     */
    private fun deviceReads(folder: String, request: Request, scan: Scan, step: Long): List<OcrRead> {
        val lines = deviceLines(folder).strips
        var rep = -1
        var k = 0
        val byStrip = (0 until scan.count).map { n ->
            while (k < scan.reps.size && scan.reps[k] <= n) rep = scan.reps[k++]
            lines[n] ?: lines[rep]
        }
        val width = request.bandWidth.takeIf { it > 0 } ?: request.sheets().bandSize(0, 0).first
        val kept = SubtitleLines.keep(byStrip.map { it.orEmpty() }, width)
        return byStrip.indices.filter { byStrip[it] != null }.map { OcrRead(it * step, PpOcr.text(kept[it])) }
    }

    private fun deviceLines(folder: String): DeviceLines =
        runCatching { CoreJson.decodeFromString(DeviceLines.serializer(), fs.read(joinPath(folder, LINES)).decodeToString()) }.getOrNull() ?: DeviceLines()

    private fun request(dir: String, jobId: String): Request? =
        runCatching { CoreJson.decodeFromString(Request.serializer(), fs.read(joinPath(jobDir(dir, jobId), REQUEST)).decodeToString()) }.getOrNull()

    private fun scan(folder: String): Scan? =
        runCatching { CoreJson.decodeFromString(Scan.serializer(), fs.read(joinPath(folder, SCAN)).decodeToString()) }.getOrNull()

    private fun reads(folder: String): Reads =
        runCatching { CoreJson.decodeFromString(Reads.serializer(), fs.read(joinPath(folder, READS)).decodeToString()) }.getOrNull() ?: Reads()

    /** The strips still to send, in order: the first of each run (every strip once [Reads.all]) not sent yet. */
    private fun pending(scan: Scan, reads: Reads): List<Int> {
        val sent = reads.sheets.flatMapTo(HashSet()) { it.strips }
        return (if (reads.all) (0 until scan.count).toList() else scan.reps).filter { it !in sent }
    }

    private fun video(dir: String, request: Request): SourceVideo {
        val project = session.projectAt(dir) ?: error("The project in $dir cannot be read")
        val video = project.subtitles?.video ?: error("${project.name} has no video")
        if (VideoTranscriber.videoKey(video) != request.videoKey) error(VIDEO_CHANGED)
        return video
    }

    private fun ffmpegCutter(s: OcrSheets): OcrSheetCutter? {
        val runner = media?.runner ?: return null
        val ffmpeg = media.ffmpeg() ?: return null
        return OcrSheetCutter { movie, startMs, durationMs, picks, out, workDir ->
            if (picks.isEmpty()) return@OcrSheetCutter "no frames to cut"
            ffmpegRun(runner.run(listOf(ffmpeg, "-hide_banner") + s.args(movie, startMs, durationMs, out, picks), workDir, CUT_TIMEOUT_MS, keepOutput = false) {})
        }
    }

    private fun ffmpegStripCutter(s: OcrSheets): OcrStripCutter? {
        val runner = media?.runner ?: return null
        val ffmpeg = media.ffmpeg() ?: return null
        return OcrStripCutter { movie, startMs, durationMs, picks, width, height, out, workDir ->
            if (picks.isEmpty()) return@OcrStripCutter "no frames to cut"
            ffmpegRun(runner.run(listOf(ffmpeg, "-hide_banner") + s.stripArgs(movie, startMs, durationMs, picks, width, height, out), workDir, CUT_TIMEOUT_MS,
                keepOutput = false) {})
        }
    }

    private fun ffmpegScanner(s: OcrSheets): OcrStripScanner? {
        val runner = media?.runner ?: return null
        val ffmpeg = media.ffmpeg() ?: return null
        return OcrStripScanner { movie, startMs, durationMs, width, height, out, workDir ->
            ffmpegRun(runner.run(listOf(ffmpeg, "-hide_banner") + s.scanArgs(movie, startMs, durationMs, width, height, out), workDir, CUT_TIMEOUT_MS, keepOutput = false) {})
        }
    }

    private fun ffmpegRun(r: ToolExec): String? = when (r) {
        is ToolExec.CannotStart -> "ffmpeg cannot start: ${r.message}"
        is ToolExec.Done -> when {
            r.timedOut -> "ffmpeg took longer than ${CUT_TIMEOUT_MS / 1000} s"
            r.exitCode != 0 -> r.tail.lastOrNull { it.isNotBlank() } ?: "ffmpeg exit ${r.exitCode}"
            else -> null
        }
    }

    companion object {
        /** The pace the bench ran at: one sheet request every 7.5 s. */
        const val RPM = 8
        const val REQUEST = "request.json"
        const val RESULT = "result.json"
        const val SCAN = "scan.json"
        const val READS = "reads.json"
        const val LINES = "lines.json"
        /** On-device strips are not paced (no request). */
        const val ON_DEVICE_RPM = 6_000
        const val NO_ON_DEVICE = "The on-device subtitle model is not downloaded. Download it on the Read subtitles card, then Resume."
        /** Request version with the dedupe; a job from before reads again. */
        const val DEDUPE = 2
        /** The scan looks at this much video at a time (≈ 6 MB of strips at 640 × 84). */
        const val SCAN_CHUNK_MS = 60_000L
        const val PAUSED = "Paused. Resume sends only the pictures left."
        const val NO_GEMINI = "Gemini is not set up, so the subtitles in the picture cannot be read. Add a key in Settings."
        const val NO_FFMPEG = "ffmpeg is not available, so the video's picture cannot be cut."
        const val VIDEO_CHANGED = "The video changed since this reading started. Read the subtitles again."
        private const val CUT_TIMEOUT_MS = 120_000L

        const val OLD_JOB = "This reading was started by an older version of the app. Read the subtitles again."

        fun item(slot: Int): String = "g$slot"
        fun slot(item: String): Int? = item.removePrefix("g").takeIf { item.startsWith("g") }?.toIntOrNull()?.takeIf { it >= 0 }
        fun jobDir(dir: String, jobId: String): String = VideoTranscriber.jobDir(dir, jobId)
    }
}
