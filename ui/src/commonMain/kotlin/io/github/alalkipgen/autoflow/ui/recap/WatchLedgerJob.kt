package io.github.alalkipgen.autoflow.ui.recap

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.config.WatchModels
import io.github.alalkipgen.autoflow.ai.files.FileStore
import io.github.alalkipgen.autoflow.ai.files.FileUploader
import io.github.alalkipgen.autoflow.ai.files.RemoteFile
import io.github.alalkipgen.autoflow.ai.retry.GeminiKeys
import io.github.alalkipgen.autoflow.ai.retry.KeySlot
import io.github.alalkipgen.autoflow.ai.retry.PinnedKey
import io.github.alalkipgen.autoflow.ai.retry.isBusy
import io.github.alalkipgen.autoflow.ui.jobs.pauseText
import io.github.alalkipgen.autoflow.ai.usage.CostEstimate
import io.github.alalkipgen.autoflow.ai.usage.CostRates
import io.github.alalkipgen.autoflow.ai.watch.BeatLedgerPass
import io.github.alalkipgen.autoflow.ai.watch.WatchProvider
import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.config.ToolsConfig
import io.github.alalkipgen.autoflow.core.hash.Sha256
import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.core.io.joinPath
import io.github.alalkipgen.autoflow.core.model.ArtifactId
import io.github.alalkipgen.autoflow.core.model.ArtifactKind
import io.github.alalkipgen.autoflow.core.model.CoreJson
import io.github.alalkipgen.autoflow.core.recap.AiItemPaused
import io.github.alalkipgen.autoflow.core.recap.AiJob
import io.github.alalkipgen.autoflow.core.recap.AiJobKind
import io.github.alalkipgen.autoflow.core.recap.AiJobRunner
import io.github.alalkipgen.autoflow.core.recap.AiTimingStage
import io.github.alalkipgen.autoflow.core.recap.BudgetCheck
import io.github.alalkipgen.autoflow.core.recap.BudgetStop
import io.github.alalkipgen.autoflow.core.recap.timedAiStage
import io.github.alalkipgen.autoflow.core.store.ArtifactStore
import io.github.alalkipgen.autoflow.core.watch.Beat
import io.github.alalkipgen.autoflow.core.watch.BeatLedger
import io.github.alalkipgen.autoflow.core.watch.BeatLedgers
import io.github.alalkipgen.autoflow.core.watch.BeatRules
import io.github.alalkipgen.autoflow.core.watch.BeatWindow
import io.github.alalkipgen.autoflow.core.watch.LedgerGap
import io.github.alalkipgen.autoflow.core.watch.RecapWatch
import io.github.alalkipgen.autoflow.media.watch.WatchProxy
import io.github.alalkipgen.autoflow.ui.media.MediaTools
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import io.github.alalkipgen.autoflow.ui.subtitles.VideoTranscriber
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlin.time.Clock

/** What a WATCH_LEDGER job watches, fixed at Start (`.cache/jobs/<job>/request.json`). */
@Serializable
data class WatchLedgerRequest(
    val movieKey: String,
    val durationMs: Long,
    val fps: Double,
    val slow: Boolean = false,
    val windows: List<BeatWindow>,
)

/** One answered window, saved before the next is sent (`w<n>.json`), so a restart never sends it again. */
@Serializable
data class WatchWindowPart(
    val beats: List<Beat>,
    val unresolved: Map<Int, String> = emptyMap(),
    val shifted: Boolean = false,
    val model: String? = null,
    val tokens: Long? = null,
    val requests: Int = 0,
)

/**
 * The run's budget (`budget.json`): the cap set in Settings → AI when it started ([limitTokens], null =
 * none), where it stopped ([stop]: nothing was sent), and whether the user let this run go on past it ([lifted]).
 */
@Serializable
data class WatchBudget(val limitTokens: Long? = null, val stop: BudgetStop? = null, val lifted: Boolean = false)

/** The job's end (`result.json`): the ledger written, its beats and gaps, and whether the upload was deleted. */
@Serializable
data class WatchLedgerResult(val ledger: String, val beats: Int, val gaps: Int, val released: Boolean)

/** Why a Watch job's key cannot go on, as its pause says it ([WatchLedgerJob.keySwitch]). */
enum class KeySwitchReason(private val before: String, private val after: String) {
    /** Every model the key may ask is at its daily limit. */
    DAILY_LIMIT("Gemini key ", " is at its daily limit."),
    /** Gemini did not accept the key (401). */
    REFUSED("Gemini did not accept key ", "."),
    /** The key is valid but may not do this work (403). */
    DENIED("Gemini key ", " may not do this work."),
    ;

    /** The pause's first sentence for key [from]. */
    fun text(from: Int): String = "$before$from$after"

    /** The key of [sentence] when it is this reason's ([text]), else null. */
    fun from(sentence: String): Int? =
        sentence.takeIf { it.length >= before.length + after.length && it.startsWith(before) && it.endsWith(after) }?.substring(before.length, sentence.length - after.length)?.toIntOrNull()
}

/** A Watch job's pause at a key switch: from key [from] to key [to], uploading [mb] MB again, because of [why]. */
data class KeySwitch(val from: Int, val to: Int, val mb: Long, val why: KeySwitchReason)

/** Makes (or finds cached) the low-resolution copy of the movie that is uploaded. */
fun interface WatchProxyMaker {
    suspend fun make(source: String, sourceKey: String, durationMs: Long, cacheDir: String, slow: Boolean): WatchProxy.Result
}

/**
 * Watch Mode's beat ledger of a Movie Recap: a resumable WATCH_LEDGER job of the
 * project folder, one item per window of the film ([BeatRules.windows]: 55 s, 5 s overlap), sent in order. Every item
 * first makes sure of the proxy (cached in `.cache/watch/`) and of its upload (the upload state is saved
 * per chunk in the job folder, so a cut-off upload resumes and an ACTIVE file is reused); then [BeatLedgerPass] asks for
 * that window with the beats already listed. Each answered window is saved before the next is sent, so Resume (or a
 * restart) sends only the windows not saved. After the last window the beats are joined (duplicates on film time
 * dropped, numbered B001…), written as a `bl` artifact and set as the project's ledger — **not approved**: no script,
 * voice or render runs until the user approves it ([io.github.alalkipgen.autoflow.core.workflow.WorkflowRules.canUseLedger]).
 * The uploaded file is deleted after the run.
 *
 * Budget: a cap set in Settings → AI is kept with the job; before each window (and each repair of
 * it) the high end of that request's estimate plus the usage recorded so far ([BudgetCheck]) is checked, and a window
 * that would pass the cap is not sent — the job pauses with [budgetStop] until the user continues this run
 * ([continuePastBudget]) or cancels it. The cap cannot promise exactly-once billing (a request accepted just before the
 * app died is sent again on resume).
 */
class WatchLedgerJob(
    private val session: ProjectSession,
    private val fs: FileSystem,
    private val provider: WatchProvider?,
    private val files: FileStore?,
    private val media: MediaTools? = null,
    private val tools: ToolsConfig.Watch = ToolsConfig.Watch(),
    private val models: WatchModels = WatchModels(),
    private val rates: CostRates = CostRates(),
    private val proxy: WatchProxyMaker? = null,
    private val clock: Clock = Clock.System,
    /** Gemini keys: the upload and the watch requests of one job go with one key. Null = the one key. */
    private val keys: GeminiKeys? = null,
) {
    val available: Boolean get() = provider != null && files != null

    /**
     * Keys Gemini answered 403 for a Watch job this session (the key is valid but may not do this work): slot → that
     * key's hash, so the next run picks another key, and a key saved again in that slot is asked again.
     */
    private val denied = MutableStateFlow(emptyMap<Int, Int>())

    enum class Blocker { NO_PROJECT, NO_RIGHTS, NO_MOVIE }

    /** Why Watch Mode cannot start on [dir] now, or null. */
    fun blocker(dir: String): Blocker? {
        val recap = session.projectAt(dir)?.recap ?: return Blocker.NO_PROJECT
        if (!recap.rightsConfirmed) return Blocker.NO_RIGHTS
        val movie = recap.movie ?: return Blocker.NO_MOVIE
        return if (movie.durationMs <= 0) Blocker.NO_MOVIE else null
    }

    /** What "Watch the video" would send now: the whole film in windows, at 1 fps (0.5 with [slow], the default on the card). Null when blocked. */
    fun plan(dir: String, slow: Boolean = false): WatchLedgerRequest? {
        if (blocker(dir) != null) return null
        val movie = session.projectAt(dir)?.recap?.movie ?: return null
        return WatchLedgerRequest(BeatLedgers.movieKey(movie), movie.durationMs, WatchProxy.fps(tools, slow), slow, BeatRules.windows(movie.durationMs))
    }

    /**
     * The cost range of [request]: at `watch.slowFps` or `watch.fps` the measured run scaled to the film;
     * at another rate frames at the configured media resolution, sound, output and prompts. Plus the upload.
     */
    fun estimate(request: WatchLedgerRequest): CostEstimate {
        val upload = WatchProxy.estimateBytes(request.durationMs, tools)
        return measured(request.fps)?.let { CostEstimate.watchMeasured(request.durationMs, request.windows.size, it, upload, rates) }
            ?: CostEstimate.watch(request.windows, request.fps, models.frameTokens, upload, rates)
    }

    /** About what [request] costs on the paid tier in US dollars, or null at a rate that was not measured. */
    fun usd(request: WatchLedgerRequest): Double? = when (request.fps) {
        tools.slowFps -> CostEstimate.usd(request.durationMs, rates.watchSlowUsdPer10Min)
        tools.fps -> CostEstimate.usd(request.durationMs, rates.watchUsdPer10Min)
        else -> null
    }

    /** The high end of one request for [window] (what is checked before it is sent), on the same rates as [estimate]. */
    fun requestHigh(request: WatchLedgerRequest, window: BeatWindow): Long =
        measured(request.fps)?.let { CostEstimate.watchMeasured(window.endMs - window.startMs, 1, it, 0, rates).highTokens }
            ?: CostEstimate.watch(listOf(window), request.fps, models.frameTokens, 0, rates).highTokens

    /** The measured tokens per 10 min at [fps], or null at a rate the bench did not run. */
    private fun measured(fps: Double): Int? = when (fps) {
        tools.slowFps -> rates.watchSlowTokensPer10Min
        tools.fps -> rates.watchTokensPer10Min
        else -> null
    }

    /** Starts the job; [budget] = the cap per run from Settings → AI (null = none), kept with the job. */
    suspend fun enqueue(runner: AiJobRunner, dir: String, request: WatchLedgerRequest, budget: Long? = null): String {
        val project = session.projectAt(dir) ?: error("The project in $dir cannot be read")
        val id = "wl-${project.id}-${clock.now().toEpochMilliseconds()}-${kotlin.random.Random.nextInt(0x1000000).toString(16)}"
        fs.createDirectories(VideoTranscriber.jobDir(dir, id))
        fs.writeDurably(joinPath(VideoTranscriber.jobDir(dir, id), VideoTranscriber.REQUEST),
            CoreJson.encodeToString(WatchLedgerRequest.serializer(), request).encodeToByteArray())
        if (budget != null) writeBudget(VideoTranscriber.jobDir(dir, id), WatchBudget(budget))
        val key = Sha256.hex((listOf(project.id, request.movieKey, request.fps.toString()) + request.windows.map { "${it.startMs}-${it.endMs}" })
            .joinToString("|").encodeToByteArray())
        return runner.enqueue(AiJob(id, AiJobKind.WATCH_LEDGER, dir, request.windows.map { item(it) }, rpm = RPM, inputKey = key))
    }

    /** True when window [item] of job [jobId] is saved. */
    fun isItemDone(dir: String, jobId: String, item: String): Boolean = fs.exists(joinPath(VideoTranscriber.jobDir(dir, jobId), "$item.json"))

    /** The end of a finished job, or null while it is not finished. */
    fun result(dir: String, jobId: String): WatchLedgerResult? = runCatching {
        CoreJson.decodeFromString(WatchLedgerResult.serializer(), fs.read(joinPath(VideoTranscriber.jobDir(dir, jobId), VideoTranscriber.RESULT)).decodeToString())
    }.getOrNull()

    /** Where job [jobId] stopped at its budget (nothing was sent), or null. */
    fun budgetStop(dir: String, jobId: String): BudgetStop? = budget(VideoTranscriber.jobDir(dir, jobId)).stop

    /** The user lets job [jobId] go on past its budget: this run has no cap any more (Resume sends the rest). */
    fun continuePastBudget(dir: String, jobId: String): Boolean {
        val folder = VideoTranscriber.jobDir(dir, jobId)
        if (!fs.exists(joinPath(folder, VideoTranscriber.REQUEST))) return false
        writeBudget(folder, WatchBudget(null, null, lifted = true))
        return true
    }

    /** The project's current ledger, or null (none, or it cannot be read). */
    fun ledger(dir: String): BeatLedger? {
        val id = session.projectAt(dir)?.recap?.watch?.ledger ?: return null
        return read(dir, id)
    }

    /**
     * Window [item] of job [jobId]: [AiItemPaused] when the service is only busy (Resume goes on), an exception when it
     * failed (the job keeps this window and the rest; saved windows stay). The last window writes the ledger.
     */
    suspend fun runItem(dir: String, jobId: String, item: String) {
        val folder = VideoTranscriber.jobDir(dir, jobId)
        val request = request(dir, jobId) ?: error("This Watch Mode job's request is missing in $dir")
        val index = request.windows.indexOfFirst { item(it) == item }.takeIf { it >= 0 } ?: error("This Watch Mode job has an unknown window: $item")
        if (!isItemDone(dir, jobId, item)) {
            val p = provider ?: error(NO_GEMINI)
            val store = files ?: error(NO_GEMINI)
            val before = request.windows.take(index).map { part(folder, item(it)) ?: error("Window ${item(it)} of this Watch Mode job is missing; start again") }
            val window = request.windows[index]
            val high = requestHigh(request, window)
            val used = BudgetCheck.used(before.zip(request.windows).flatMap { (part, w) -> spent(part, requestHigh(request, w)) })
            val budget = budget(folder)
            BudgetCheck.next(used, high, budget.limitTokens)?.let { stop ->
                writeBudget(folder, budget.copy(stop = stop))
                throw AiItemPaused("The run's budget (${stop.limitTokens} tokens) would be passed by the next part: ${stop.usedTokens} used so far, " +
                    "up to ${stop.nextTokens} more. Nothing was sent.")
            }
            if (budget.stop != null) writeBudget(folder, budget.copy(stop = null))
            val movie = movie(dir, request)
            val copy = timedAiStage(AiTimingStage.MEDIA_PREP) { proxy(movie, request, dir) }
            val earlier = BeatRules.merge(emptyList(), before.flatMap { it.beats })
            val allow = { n: Int, tokens: Long? -> BudgetCheck.next(used + (tokens ?: (n * high)), high, budget.limitTokens) == null }
            val slot = keySlot(store, folder)
            val result = pinned(slot) {
                val video = timedAiStage(AiTimingStage.UPLOAD) { upload(store, copy, request, folder, slot) }
                BeatLedgerPass(p).run(video, window, request.fps, earlier = earlier, allow = allow)
            }
            when (val r = result) {
                is AiResult.Ok -> timedAiStage(AiTimingStage.SAVE) {
                    val o = r.value
                    val u = o.usage
                    val saved = WatchWindowPart(o.beats, o.unresolved, o.shifted, u?.model,
                        u?.let { (it.promptTokens ?: 0).toLong() + (it.outputTokens ?: 0) + (it.thoughtTokens ?: 0) }?.takeIf { it > 0 }, o.requests)
                    val path = joinPath(folder, "$item.json")
                    fs.writeDurably("$path.tmp", CoreJson.encodeToString(WatchWindowPart.serializer(), saved).encodeToByteArray())
                    fs.atomicMove("$path.tmp", path)
                }
                else -> failed(r, slot, copy)
            }
        }
        finish(dir, jobId, request, files)
    }

    /** Once every window is saved (and not yet joined): the ledger is written and set (unapproved); the upload is deleted. */
    private suspend fun finish(dir: String, jobId: String, request: WatchLedgerRequest, store: FileStore?) {
        val folder = VideoTranscriber.jobDir(dir, jobId)
        if (fs.exists(joinPath(folder, VideoTranscriber.RESULT))) return
        val parts = request.windows.map { part(folder, item(it)) ?: return }
        val ledger = BeatLedger(
            movieKey = request.movieKey,
            fps = request.fps,
            windows = request.windows.size,
            beats = BeatRules.merge(emptyList(), parts.flatMap { it.beats }),
            gaps = parts.flatMapIndexed { i, part -> part.unresolved.toSortedMap().map { (n, why) -> LedgerGap(i, n, why) } },
            model = parts.mapNotNull { it.model }.lastOrNull(),
            tokens = parts.mapNotNull { it.tokens }.takeIf { it.isNotEmpty() }?.sum(),
            requests = parts.sumOf { it.requests },
        )
        val project = session.projectAt(dir) ?: error("The project in $dir cannot be read")
        var problem: String? = null
        var written: ArtifactId? = null
        val updated = session.update(dir, project.id) { p ->
            val recap = p.recap ?: run { problem = NO_MOVIE; return@update p }
            if (recap.movie?.let(BeatLedgers::movieKey) != request.movieKey) { problem = MOVIE_CHANGED; return@update p }
            when (val put = ArtifactStore(fs, dir, clock).put(CoreJson.encodeToString(BeatLedger.serializer(), ledger).encodeToByteArray(), ArtifactKind.BEAT_LEDGER, "json")) {
                is CoreResult.Ok -> {
                    written = put.value.id
                    p.copy(recap = recap.copy(watch = RecapWatch(put.value.id, request.movieKey, approved = false)))
                }
                is CoreResult.Err -> { problem = put.error.message; p }
            }
        }
        problem?.let { error(it) }
        (updated as? CoreResult.Err)?.let { error(it.error.message) }
        val released = store != null && FileUploader(store, fs, models).release(joinPath(folder, UPLOAD)) is AiResult.Ok
        fs.writeDurably(joinPath(folder, VideoTranscriber.RESULT),
            CoreJson.encodeToString(WatchLedgerResult.serializer(), WatchLedgerResult(written!!.value, ledger.beats.size, ledger.gaps.size, released)).encodeToByteArray())
    }

    /**
     * The key this job's upload and watch requests go with: the one that uploaded the video while it can still ask,
     * else the first one that can (in the keys' order). Null without Gemini keys.
     */
    private suspend fun keySlot(store: FileStore, folder: String): Int? {
        val ring = keys ?: return null
        val saved = ring.saved().ifEmpty { return null }
        val free = { k: KeySlot -> free(ring, k) }
        val uploaded = saved.firstOrNull { it.slot == FileUploader(store, fs, models).keySlot(joinPath(folder, UPLOAD)) }
        return (uploaded?.takeIf(free) ?: ring.order(saved).firstOrNull(free) ?: uploaded ?: ring.order(saved).first()).slot
    }

    private suspend fun <T> pinned(slot: Int?, block: suspend () -> T): T = if (slot == null) block() else withContext(PinnedKey(slot)) { block() }

    /** [k] can take this job's upload and windows: not refused, not spent for the day, not denied for Watch this session. */
    private fun free(ring: GeminiKeys, k: KeySlot): Boolean = !ring.refused(k) && !ring.spent(k) && denied.value[k.slot] != k.key.hashCode()

    /**
     * The key [slot] cannot go on with this job while another key can: it has no daily request left for any model,
     * Gemini did not accept it (401; it is marked refused, as a text call marks it) or answered 403 (marked for Watch
     * this session). The job pauses and says why, that Resume uploads the video ([copy]) again with the next key, and
     * how big it is. With no other key it fails or pauses as before ([failed]).
     */
    private suspend fun failed(r: AiResult<*>, slot: Int?, copy: String): Nothing {
        val ring = keys
        val why = when {
            r is AiResult.RateLimited && r.message.startsWith(GeminiKeys.ALL_AT_LIMIT) -> KeySwitchReason.DAILY_LIMIT
            r is AiResult.Failed && r.code == INVALID_KEY -> KeySwitchReason.REFUSED
            r is AiResult.Failed && r.code == PERMISSION_DENIED -> KeySwitchReason.DENIED
            else -> null
        }
        if (ring != null && slot != null && why != null) {
            val saved = ring.saved()
            saved.firstOrNull { it.slot == slot }?.let { k ->
                when (why) {
                    KeySwitchReason.REFUSED -> ring.refuse(k)
                    KeySwitchReason.DENIED -> denied.update { it + (k.slot to k.key.hashCode()) }
                    KeySwitchReason.DAILY_LIMIT -> Unit
                }
            }
            ring.order(saved).firstOrNull { it.slot != slot && free(ring, it) }?.let { next ->
                throw AiItemPaused(keySwitch(slot, next.slot, (fs.size(copy) + 999_999) / 1_000_000, why))
            }
        }
        failed(r)
    }

    private fun failed(r: AiResult<*>): Nothing = when (r) {
        is AiResult.RateLimited -> throw AiItemPaused("Gemini is busy (${r.message.ifBlank { "rate limited" }}). Resume to go on.")
        is AiResult.Failed -> if (r.isBusy()) throw AiItemPaused(r.pauseText("Gemini")) else error("Gemini: ${r.msg}")
        is AiResult.Deferred -> error(r.instruction)
        is AiResult.Ok -> error("internal: not a failure")
    }

    private suspend fun proxy(movie: String, request: WatchLedgerRequest, dir: String): String {
        val cache = proxyDir(dir)
        val r = proxy?.make(movie, request.movieKey, request.durationMs, cache, request.slow) ?: run {
            val runner = media?.runner ?: error(NO_FFMPEG)
            val ffmpeg = media.ffmpeg() ?: error(NO_FFMPEG)
            withContext(Dispatchers.Default) { WatchProxy(runner, ffmpeg, fs).make(movie, request.movieKey, request.durationMs, cache, tools, request.slow) }
        }
        return when (r) {
            is WatchProxy.Result.Made -> r.path
            is WatchProxy.Result.Failed -> error("Cannot make the small copy to upload: ${r.reason}")
        }
    }

    private suspend fun upload(store: FileStore, path: String, request: WatchLedgerRequest, folder: String, slot: Int?): RemoteFile =
        when (val r = FileUploader(store, fs, models).ensure(path, "${request.movieKey}-${request.fps}", WatchProxy.MIME, joinPath(folder, UPLOAD),
            keySlot = slot)) {
            is AiResult.Ok -> r.value
            else -> failed(r, slot, path)
        }

    private fun movie(dir: String, request: WatchLedgerRequest): String {
        val project = session.projectAt(dir) ?: error("The project in $dir cannot be read")
        val movie = project.recap?.movie ?: error(NO_MOVIE)
        if (BeatLedgers.movieKey(movie) != request.movieKey) error(MOVIE_CHANGED)
        return joinPath(dir, movie.file)
    }

    private fun request(dir: String, jobId: String): WatchLedgerRequest? = runCatching {
        CoreJson.decodeFromString(WatchLedgerRequest.serializer(), fs.read(joinPath(VideoTranscriber.jobDir(dir, jobId), VideoTranscriber.REQUEST)).decodeToString())
    }.getOrNull()

    /** A saved window's usage for the budget: its real tokens, else the high end of each request it sent. */
    private fun spent(part: WatchWindowPart, high: Long): List<Pair<Long?, Long>> =
        if (part.tokens != null) listOf(part.tokens to high) else List(part.requests.coerceAtLeast(1)) { null to high }

    private fun budget(folder: String): WatchBudget = runCatching {
        CoreJson.decodeFromString(WatchBudget.serializer(), fs.read(joinPath(folder, BUDGET)).decodeToString())
    }.getOrNull() ?: WatchBudget()

    private fun writeBudget(folder: String, b: WatchBudget) {
        val path = joinPath(folder, BUDGET)
        fs.writeDurably("$path.tmp", CoreJson.encodeToString(WatchBudget.serializer(), b).encodeToByteArray())
        fs.atomicMove("$path.tmp", path)
    }

    private fun part(folder: String, item: String): WatchWindowPart? = runCatching {
        CoreJson.decodeFromString(WatchWindowPart.serializer(), fs.read(joinPath(folder, "$item.json")).decodeToString())
    }.getOrNull()

    private fun read(dir: String, id: ArtifactId): BeatLedger? = when (val r = ArtifactStore(fs, dir, clock).readBytes(id)) {
        is CoreResult.Ok -> runCatching { CoreJson.decodeFromString(BeatLedger.serializer(), r.value.decodeToString()) }.getOrNull()
        is CoreResult.Err -> null
    }

    companion object {
        /** Requests per minute: one window is one long video request. */
        const val RPM = 5
        const val UPLOAD = "upload.json"
        const val BUDGET = "budget.json"

        const val NO_GEMINI = "Gemini is not set up, so the video cannot be watched."
        const val NO_FFMPEG = VideoTranscriber.NO_FFMPEG
        const val NO_MOVIE = "The project has no movie."
        const val MOVIE_CHANGED = "The movie changed since Watch the video started; start it again."

        /** The pause when the job's key [from] cannot go on ([why]) and key [to] can: Resume uploads [mb] MB again with it. */
        fun keySwitch(from: Int, to: Int, mb: Long, why: KeySwitchReason = KeySwitchReason.DAILY_LIMIT): String =
            "${why.text(from)} Resume uploads the video again with key $to ($mb MB) and goes on there."

        /** Reads [keySwitch]'s pause back; null for any other text. */
        fun keySwitchOf(text: String): KeySwitch? {
            val (lead, to, mb) = KEY_SWITCH.matchEntire(text)?.destructured ?: return null
            return KeySwitchReason.entries.firstNotNullOfOrNull { why -> why.from(lead)?.let { KeySwitch(it, to.toInt(), mb.toLong(), why) } }
        }

        private val KEY_SWITCH = Regex("""^(.+?) Resume uploads the video again with key (\d+) \((\d+) MB\) and goes on there\.$""")

        private const val INVALID_KEY = "invalid_api_key"
        private const val PERMISSION_DENIED = "permission_denied"

        /** The item of [window]: `w1`, `w2`… */
        fun item(window: BeatWindow): String = "w${window.index + 1}"

        /** Where the project's proxies are cached. */
        fun proxyDir(dir: String): String = joinPath(joinPath(dir, ProjectSession.CACHE_DIR), "watch")
    }
}
