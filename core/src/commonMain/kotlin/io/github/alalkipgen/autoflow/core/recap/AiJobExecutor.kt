package io.github.alalkipgen.autoflow.core.recap

import io.github.alalkipgen.autoflow.core.io.ProjectWrites
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.withContext

/**
 * Runs one persisted [AiJob] to its end — the one loop behind both the desktop runner and the
 * Android `AiWorker`:
 * - no [processor] → the job FAILS with [NO_PROCESSOR]; an unprocessed job is never reported DONE;
 * - each item: an item already done in the project ([AiItemProcessor.alreadyDone]) is checked off without a request;
 *   otherwise [pacer] (shared per model, [RpmPacers]) and [AiItemProcessor.process]; then a checkpoint (the item
 *   leaves `items`). A job killed between an item's output and its checkpoint finds that output on the next run and
 *   does not make it again (a request already sent to the provider may have been sent twice: no exactly-once
 *   promise for remote calls);
 * - [AiItemPaused] → PAUSED, anything else → FAILED, both keeping the remaining items;
 * - a job with a budget ([AiJob.limitTokens]): before an item is sent, the tokens counted so far plus one item's high
 *   end ([AiJob.itemHighTokens]) are checked ([BudgetCheck.next]); an item that would pass the cap is not sent and the
 *   job is PAUSED with [AiJob.budgetStop] and [budgetPaused]. Each item counts the tokens its answered requests
 *   reported ([AiRunTiming.tokens]), its high end when they reported none, nothing when it sent none;
 * - a coroutine cancel is rethrown and leaves the state as it is (CANCELLED when the user cancelled; RUNNING when the
 *   app closed — a restart resumes it);
 * - CANCELLED on disk always wins: no checkpoint or end state overwrites it ([AiJobStore.update]).
 */
class AiJobExecutor(
    private val store: AiJobStore,
    private val processor: AiItemProcessor?,
    private val pacer: (AiJob) -> RpmPacer = { RpmPacers.forJob(it) },
    private val now: () -> Long = { kotlin.time.Clock.System.now().toEpochMilliseconds() },
    /** After every saved change (checkpoints, end states): e.g. refresh a list or a notification. */
    private val onChange: (AiJob) -> Unit = {},
) {
    sealed interface Outcome {
        data object Done : Outcome
        data class Paused(val message: String?) : Outcome
        data class Failed(val message: String?) : Outcome
        data object Cancelled : Outcome
        data object Missing : Outcome
        data class Damaged(val reason: String) : Outcome
    }

    suspend fun run(id: String): Outcome {
        val start = when (val r = store.read(id)) {
            AiJobStore.Read.Missing, AiJobStore.Read.Removed -> return Outcome.Missing
            is AiJobStore.Read.Damaged -> return Outcome.Damaged(r.reason)
            is AiJobStore.Read.Ok -> r.job
        }
        when (start.state) {
            AiJobState.CANCELLED -> return Outcome.Cancelled
            AiJobState.DONE -> return Outcome.Done
            else -> Unit
        }
        val release = ProjectWrites.awaitWriter(store.projectKey(start.project))
        val trace = AiRunTiming(start.timings, id, start.tokens)
        AiRunTiming.dequeueMs(id)?.let { trace.add(AiTimingSample(AiTimingStage.QUEUE, it)) }
        trace.stage(null)
        return try {
            if (store.projectStillMatches(start)) execute(id, trace) else end(id, AiJobState.CANCELLED, null, trace)
        } finally { trace.clear(); release() }
    }

    private suspend fun execute(id: String, trace: AiRunTiming): Outcome {
        if (processor == null) return end(id, AiJobState.FAILED, NO_PROCESSOR, trace)
        var job = save(id, trace) { it.copy(state = AiJobState.RUNNING, error = null) } ?: return Outcome.Missing
        if (job.state == AiJobState.CANCELLED) return Outcome.Cancelled

        for (item in job.items.toList()) {
            job = store.load(id) ?: return Outcome.Missing
            if (job.state == AiJobState.CANCELLED) return Outcome.Cancelled
            if (item !in job.items) continue
            var measured: Long? = null
            var spent = 0L
            var before: AiTokens? = null
            // An item that pauses, fails or is cut off after some of its requests were answered still used those tokens.
            fun partial(): Long = before?.takeIf { job.limitTokens != null }?.let { spent(it, trace.tokens ?: AiTokens(), job.itemHighTokens ?: 0) } ?: 0
            try {
                if (!processor.alreadyDone(job, item)) {
                    job.limitTokens?.let { limit ->
                        BudgetCheck.next(job.budgetUsedTokens, job.itemHighTokens ?: 0, limit)?.let { stop ->
                            save(id, trace) { it.copy(budgetStop = stop) }
                            return end(id, AiJobState.PAUSED, budgetPaused(stop), trace)
                        }
                    }
                    withContext(trace) { timedAiStage(AiTimingStage.PACER) { pacer(job).pace() } }
                    val t0 = now()
                    before = trace.tokens ?: AiTokens()
                    withContext(trace) { processor.process(job, item) }
                    measured = (now() - t0).coerceAtLeast(0)
                    spent = partial()
                }
            } catch (e: CancellationException) {
                val used = partial()
                save(id, trace) { it.copy(budgetUsedTokens = it.budgetUsedTokens + used) }
                throw e
            } catch (e: AiItemPaused) {
                return end(id, AiJobState.PAUSED, e.message, trace, used = partial())
            } catch (e: Throwable) {
                return end(id, AiJobState.FAILED, e.message ?: e::class.simpleName, trace, used = partial())
            }
            val saved = job.savedClips != null && job.kind in AiJobKind.SPEAKS && processor.hasSavedClip(job, item)
            job = save(id, trace) { it.copy(items = it.items - item, msPerItem = measured ?: it.msPerItem,
                savedClips = it.savedClips?.let { n -> n + if (saved && item in it.items) 1 else 0 },
                budgetUsedTokens = it.budgetUsedTokens + spent, budgetStop = null) } ?: return Outcome.Missing
            if (job.state == AiJobState.CANCELLED) return Outcome.Cancelled
        }
        return end(id, AiJobState.DONE, null, trace)
    }

    /**
     * What one item counts against the budget: the tokens its answered requests reported; its high end when it was
     * answered but reported none (never less than was likely billed); nothing when it sent no request (a sheet with no
     * new text, a free voice).
     */
    private fun spent(before: AiTokens, after: AiTokens, high: Long): Long {
        val tokens = after.total - before.total
        return when {
            tokens > 0 -> tokens
            after.requests > before.requests -> high.coerceAtLeast(0)
            else -> 0
        }
    }

    /**
     * Ends the job in [state] unless it was cancelled meanwhile; DONE also clears the items (a cancelled job keeps them).
     * [used]: tokens the unfinished item already used, added to [AiJob.budgetUsedTokens] so a Resume under the cap counts them.
     */
    private fun end(id: String, state: AiJobState, error: String?, trace: AiRunTiming, used: Long = 0): Outcome {
        val saved = save(id, trace) {
            val counted = if (used > 0) it.copy(budgetUsedTokens = it.budgetUsedTokens + used) else it
            when {
                it.state == AiJobState.CANCELLED -> counted
                state == AiJobState.DONE -> counted.copy(state = state, items = emptyList(), error = null)
                else -> counted.copy(state = state, error = error)
            }
        } ?: return Outcome.Missing
        return when {
            saved.state == AiJobState.CANCELLED -> Outcome.Cancelled
            state == AiJobState.DONE -> Outcome.Done
            state == AiJobState.PAUSED -> Outcome.Paused(error)
            else -> Outcome.Failed(error)
        }
    }

    /** [change] unless the job on disk is CANCELLED (then it is kept, with the items it still lists). */
    private fun save(id: String, trace: AiRunTiming, change: (AiJob) -> AiJob): AiJob? =
        store.update(id) {
            val next = if (it.state == AiJobState.CANCELLED) it.copy(items = change(it).items) else change(it)
            val samples = trace.samples
            val tokens = trace.tokens
            if (samples == it.timings && tokens == it.tokens) next else next.copy(timings = samples, timingsUpdatedAt = now(), tokens = tokens)
        }?.also(onChange)

    companion object {
        const val NO_PROCESSOR = "this app has nothing that can run this job"
        /** Android 12+ refused to start the job's foreground work from the background; the job is PAUSED and continues when the app opens. */
        const val BACKGROUND_REFUSED = "Android did not let this job start in the background. Open Auto Flow and tap Resume."

        /** Android 15 stopped the job's foreground work after its 6 hours a day in the background; PAUSED, continues when the app opens. */
        const val FGS_LIMIT = "Paused by Android's 6-hour background limit. Open Auto Flow to continue."

        /** The pause of a job at its run budget ([AiJob.budgetStop]): nothing was sent; Resume goes on past the cap. */
        fun budgetPaused(stop: BudgetStop): String = "$BUDGET_PAUSED ${stop.limitTokens} tokens: ${stop.usedTokens} used, " +
            "up to ${stop.nextTokens} more. Nothing was sent; Resume goes on past it."

        /** The start of [budgetPaused]. */
        const val BUDGET_PAUSED = "Paused at this run's budget of"

        /** Paused only because Android would not let it run in the background: it continues by itself when the app opens. */
        fun waitsForTheApp(job: AiJob): Boolean = job.state == AiJobState.PAUSED && (job.error == BACKGROUND_REFUSED || job.error == FGS_LIMIT)
    }
}

/**
 * One [RpmPacer] per job kind and limit for the whole process (docs/ARCHITECTURE.md Jobs: "at most rpm requests per rolling minute per
 * model"; a TTS job always uses the project's locked model), shared by every job and runner, so jobs one after
 * another never go over it. Not thread-safe, like [RpmPacer]: both runners run one job at a time (desktop: one
 * in-process queue; Android: the one "ai" WorkManager chain).
 */
object RpmPacers {
    private val pacers = mutableMapOf<String, RpmPacer>()

    /** The Gemini key slot new requests go to (Gemini keys: each key has its own pacer); null = one pacer per job kind. */
    var keySlot: () -> Int? = { null }

    fun forJob(job: AiJob): RpmPacer = shared("${job.kind}" + (keySlot()?.let { "#$it" } ?: ""), job.rpm)

    fun shared(key: String, rpm: Int): RpmPacer = pacers.getOrPut("$key@$rpm") { RpmPacer(rpm) }
}
