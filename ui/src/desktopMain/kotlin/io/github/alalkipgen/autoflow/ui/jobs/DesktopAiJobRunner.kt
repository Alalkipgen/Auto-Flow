package io.github.alalkipgen.autoflow.ui.jobs

import io.github.alalkipgen.autoflow.core.recap.AiItemProcessor
import io.github.alalkipgen.autoflow.core.recap.AiJob
import io.github.alalkipgen.autoflow.core.recap.AiJobExecutor
import io.github.alalkipgen.autoflow.core.recap.AiJobRunner
import io.github.alalkipgen.autoflow.core.recap.AiJobState
import io.github.alalkipgen.autoflow.core.recap.AiRunTiming
import io.github.alalkipgen.autoflow.core.recap.AiJobStore
import io.github.alalkipgen.autoflow.core.recap.RpmPacer
import io.github.alalkipgen.autoflow.core.recap.RpmPacers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Desktop (in-process) [AiJobRunner]: the shared [AiJobExecutor] loop in [scope], one job
 * at a time in enqueue order (the provider limit is shared, [RpmPacers]).
 *
 *
 * - [processor] null → every job FAILS ("nothing can run this job"); nothing is ever reported DONE unprocessed.
 *   The app passes the project-bound TTS processor (`RecapJobProcessor`).
 * - Restart recovery: on start, jobs left QUEUED or RUNNING (the app was closed while they ran) run again from their
 *   remaining items; enqueue of such a job resumes it too. PAUSED / FAILED wait for Resume (= [enqueue] again);
 *   DONE / CANCELLED stay as they are. Items already done in the project are checked off without a request.
 * - [cancel] marks the job CANCELLED first, then stops its coroutine; the executor never overwrites CANCELLED.
 * - A busy locked model → PAUSED (PR #137); a coroutine cancel is rethrown, never turned into a state.
 *
 * [store] = `AppDirs.aiJobs` directory.
 */
class DesktopAiJobRunner internal constructor(
    private val store: AiJobStore,
    private val scope: CoroutineScope,
    private val processor: AiItemProcessor?,
    /** Tests: a pacer of their own (the shared one is per process). */
    private val pacer: (AiJob) -> RpmPacer,
) : AiJobRunner {
    constructor(store: AiJobStore, scope: CoroutineScope, processor: AiItemProcessor? = null) :
        this(store, scope, processor, { RpmPacers.forJob(it) })

    private val _jobs = MutableStateFlow<List<AiJob>>(emptyList())
    override val jobs: StateFlow<List<AiJob>> = _jobs.asStateFlow()
    private val _history = MutableStateFlow<List<AiJob>>(emptyList())
    override val history = _history.asStateFlow()
    override val supportsHistoryRemoval = true

    /** Guards [running]. */
    private val mutex = Mutex()

    /** One job at a time. */
    private val serial = Mutex()

    /** Active coroutine per ai-job id. */
    private val running = mutableMapOf<String, Job>()

    /** Set by [shutdown] (with [mutex] held): no job is started after it. */
    private var closed = false

    /** Numbers each [publish]; declared before `init`, whose first [publish] can run at once. */
    private val publishes = java.util.concurrent.atomic.AtomicLong()

    /** The number of the list shown; guarded by `this`. */
    private var shown = 0L

    init {
        scope.launch {
            refresh()
            recover()
        }
    }

    override suspend fun refresh() = publish()

    /**
     * Reads the jobs with no lock held (a slow disk never holds up another caller), then shows them unless a later
     * call, which read after every change this one saw, showed its list first.
     */
    private fun publish() {
        val ticket = publishes.incrementAndGet()
        val all = store.loadAll()
        synchronized(this) {
            if (ticket < shown) return
            shown = ticket
            _jobs.value = all.filter { it.state != AiJobState.CANCELLED }
            _history.value = all
        }
    }

    override suspend fun removeFinished(id: String, project: String): Boolean {
        val removed = store.removeFinished(id, project)
        publish()
        return removed
    }

    /** Starts every job a previous run of the app left QUEUED or RUNNING (not already running here). */
    suspend fun recover() {
        for (job in store.loadAll().filter { it.state == AiJobState.QUEUED || it.state == AiJobState.RUNNING }) {
            mutex.withLock { if (running[job.id]?.isActive != true) launchLocked(job.id) }
        }
    }

    /** Returns the id the job runs under: [job]'s, or `<id>-r` when a damaged file of that id is kept aside. */
    override suspend fun enqueue(job: AiJob): String {
        val id = mutex.withLock {
            if (running[job.id]?.isActive == true) return job.id
            val claim = store.prepareEnqueue(job)
            if (claim.shouldLaunch) launchLocked(claim.id)
            claim.id
        }
        refresh()
        return id
    }

    override suspend fun recordForeground(job: AiJob) {
        require(job.kind == io.github.alalkipgen.autoflow.core.recap.AiJobKind.SCRIPT &&
            job.state !in setOf(AiJobState.QUEUED, AiJobState.RUNNING))
        store.save(job)
        refresh()
    }

    override suspend fun cancel(id: String) {
        AiRunTiming.forgetQueue(id)
        store.update(id) { if (it.state == AiJobState.DONE) it else it.copy(state = AiJobState.CANCELLED) }
        mutex.withLock { running.remove(id) }?.cancel()
        refresh()
    }

    /**
     * Closing the app: stops the running job's coroutine (and the tool or request it waits on) and returns once it has
     * stopped. The job keeps its RUNNING or QUEUED state in [store], so the next start goes on from its remaining
     * items, as after a crash ([recover]). Waits at most [timeoutMs]; false when a job had not stopped by then.
     */
    suspend fun shutdown(timeoutMs: Long = SHUTDOWN_MS): Boolean {
        val all = mutex.withLock { closed = true; running.values.toList() }
        all.forEach { it.cancel() }
        return withTimeoutOrNull(timeoutMs) { all.joinAll() } != null
    }

    /**
     * Call with [mutex] held: registers the coroutine before it can run, so a job never runs twice at once — also when
     * the id is not the one asked for (a damaged job's `<id>-r`) and that one already runs.
     */
    private fun launchLocked(id: String) {
        // After [shutdown] a job is only saved: it stays QUEUED and runs at the next start.
        if (closed || running[id]?.isActive == true) return
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                serial.withLock {
                    AiJobExecutor(store, processor, pacer, onChange = { publish() }).run(id)
                }
            } finally {
                val me = coroutineContext[Job]
                withContext(NonCancellable) {
                    mutex.withLock { if (running[id] === me) running.remove(id) }
                    refresh()
                }
            }
        }
        running[id] = job
        job.start()
    }

    private companion object {
        /** A job's tool or request gets this long to stop when the app closes. */
        const val SHUTDOWN_MS = 10_000L
    }
}
