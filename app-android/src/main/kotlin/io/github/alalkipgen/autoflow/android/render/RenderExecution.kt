package io.github.alalkipgen.autoflow.android.render

import io.github.alalkipgen.autoflow.media.render.FfmpegProgress
import io.github.alalkipgen.autoflow.media.render.RenderJob
import io.github.alalkipgen.autoflow.media.render.RenderState
import java.io.File
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive

/**
 * One render as [RenderWorker] runs it, without Android types so it is tested with fakes:
 * - a job the owner cancelled before it started never renders (nor starts the foreground service);
 * - Cancel stops only this render ([RenderJobs.cancel]) and [run] returns only after the render — and so the ffmpeg
 *   process — has ended, so the next render in the chain never overlaps it;
 * - every outcome, also a crash, becomes a [RenderState], because a failed work would fail the renders behind it;
 * - a half-written `.part.mp4` is deleted (the last good export stays as it was);
 * - when WorkManager itself stops the worker (Android 15's 6 hours a day, battery saver, the user) the reason
 *   ([stopReason]) is recorded and the cancellation rethrown, as WorkManager wants; its rerun — like the one after
 *   the process died mid-render — never renders a second time: it deletes the part file and ends with the reason;
 * - a stop at Android's 6-hour background limit ([pauses]) is a pause instead: the rerun asks for the foreground every
 *   [waitForeground] until Android allows it again (the app is opened), says so once ([onPaused]), then renders,
 *   keeping what the stopped run made. A cancel while it waits ends it; a stop while it waits keeps it paused.
 */
class RenderExecution(
    private val jobs: RenderJobs,
    private val render: suspend (RenderJob, (FfmpegProgress.Progress) -> Unit) -> RenderState,
    private val deleteFile: (String) -> Unit = { File(it).delete() },
    private val stopReason: () -> String = { RenderStops.reason(null) },
    private val pauses: () -> Boolean = { false },
    private val waitForeground: suspend () -> Unit = { delay(PAUSED_RETRY_MS) },
    private val onPaused: (RenderJob) -> Unit = {},
) {
    /** [job] is null when the job file could not be read. */
    data class Outcome(val state: RenderState, val job: RenderJob?)

    /** [foreground] starts the foreground service; false = it did not, and the job fails instead of running unguarded. */
    suspend fun run(
        id: String,
        foreground: suspend (RenderJob) -> Boolean,
        onProgress: (FfmpegProgress.Progress) -> Unit = {},
    ): Outcome = coroutineScope {
        val job = try {
            jobs.read(id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return@coroutineScope Outcome(RenderState.Failed("cannot read the render job: ${e.message}"), null)
        }
        val paused = jobs.isPaused(id)
        if (!paused) jobs.interrupted(id)?.let { reason ->
            // The rerun of a render that was cut off: no second render, no foreground service.
            runCatching { deleteFile(partPath(job)) }
            jobs.end(id)
            return@coroutineScope Outcome(RenderState.Failed(reason), job)
        }
        val work = async(start = CoroutineStart.LAZY) {
            try {
                render(job, onProgress)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                RenderState.Failed("the render crashed: ${e::class.simpleName}: ${e.message}")
            }
        }
        if (!jobs.begin(id) { work.cancel() }) {
            work.cancel()
            return@coroutineScope Outcome(RenderState.Cancelled, job)
        }
        var state: RenderState = RenderState.Cancelled
        var finished = true
        try {
            var up = foreground(job)
            if (paused) {
                var told = false
                while (!up && !jobs.isCancelled(id)) {
                    if (!told) { told = true; onPaused(job) }
                    waitForeground()
                    if (!jobs.isCancelled(id)) up = foreground(job)
                }
                jobs.resumed(id) // in the foreground again, or cancelled while it waited
            }
            state = if (!up) {
                work.cancel()
                if (paused) RenderState.Cancelled else RenderState.Failed("could not start the foreground service")
            } else {
                try {
                    work.await()
                } catch (e: CancellationException) {
                    ensureActive() // the worker itself was stopped: handled below
                    RenderState.Cancelled
                }
            }
        } catch (e: CancellationException) {
            // WorkManager stopped the worker: keep why, so its rerun ends with that instead of rendering again.
            finished = false
            work.cancel()
            // At the 6-hour limit, or stopped while it waited for the app: paused, its rerun waits again.
            runCatching { if (pauses()) jobs.paused(id) else if (!jobs.isPaused(id)) jobs.stopped(id, stopReason()) }
            throw e
        } finally {
            // Before end(): once the job no longer runs, a watcher may already check for the half-written file.
            if (state !is RenderState.Done) runCatching { deleteFile(partPath(job)) }
            jobs.end(id, finished)
        }
        Outcome(state, job)
    }

    companion object {
        /** How often a paused render asks for the foreground again: soon after the app opens, it renders. */
        const val PAUSED_RETRY_MS = 10_000L

        /** Where the shared RenderJobRunner writes before the rename (`<outputName>.part.mp4`, or a media task's part). */
        fun partPath(job: RenderJob): String {
            job.mediaTask?.let { return it.partPath(job.workDir) }
            val out = if (job.outputName.startsWith("/")) job.outputName else File(job.workDir, job.outputName).path
            return "$out.part.mp4"
        }
    }
}
