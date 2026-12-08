package io.github.alalkipgen.autoflow.core.recap

import kotlinx.coroutines.flow.StateFlow

/**
 * In-process AI job runner.
 *
 * Platform impls (Android WorkManager chain, desktop in-process) implement [enqueue] and
 * [cancel]. The runner persists state via [AiJobStore] and exposes it as a [StateFlow].
 */
interface AiJobRunner {
    /** All known jobs, refreshed on every state change. */
    val jobs: StateFlow<List<AiJob>>
    /** Jobs history includes cancelled records; existing project observers need not see them. */
    val history: StateFlow<List<AiJob>> get() = jobs
    val supportsHistoryRemoval: Boolean get() = false
    suspend fun removeFinished(id: String, project: String): Boolean = false

    /**
     * Enqueue a new job (or resume an existing PAUSED / FAILED one with the same [id]).
     * Returns the job id.
     */
    suspend fun enqueue(job: AiJob): String

    /** Cancel a running or queued job. */
    suspend fun cancel(id: String)

    /** Terminal history from a foreground Script invocation, which is never scheduled as worker work. */
    suspend fun recordForeground(job: AiJob) {}

    fun hasPendingProject(key: String, canonical: (String) -> String): Boolean = jobs.value.any {
        it.state in setOf(AiJobState.QUEUED, AiJobState.RUNNING) && canonical(it.project) == key
    }

    /** Force a one-shot refresh of [jobs] from disk. */
    suspend fun refresh()
}

/** Item processor called by the runner for each item in a job. */
fun interface AiItemProcessor {
    /** Process one [item]; throw on failure ([AiItemPaused] = for now, [UnsupportedAiJob] / anything else = FAILED). */
    suspend fun process(job: AiJob, item: String)

    /**
     * True when [item]'s result is already in the job's project (e.g. a current take for the block, "finished
     * items are found from the project, not only from the file"): the runner then checks it off without a request.
     */
    suspend fun alreadyDone(job: AiJob, item: String): Boolean = false

    /**
     * For the voice kinds ([AiJobKind.SPEAKS]): true when [item]'s voice is now in the project. False for skipped,
     * changed or removed items, so the job can say how many were spoken and how many skipped; a checkpoint is not by
     * itself proof of a saved voice clip.
     */
    fun hasSavedClip(job: AiJob, item: String): Boolean = false
}

/** Thrown by an [AiItemProcessor] for a job kind it does not run: the job FAILS (never a silent Done). */
class UnsupportedAiJob(kind: AiJobKind) : Exception("$kind jobs cannot run in this app yet")

/**
 * Thrown by an [AiItemProcessor] when the item could not run *for now* (the locked model is busy: 429 / 5xx after
 * retries). The runner keeps the remaining items and marks the job PAUSED with [message] so the user can
 * Resume; any other exception marks it FAILED.
 */
class AiItemPaused(message: String) : Exception(message)
