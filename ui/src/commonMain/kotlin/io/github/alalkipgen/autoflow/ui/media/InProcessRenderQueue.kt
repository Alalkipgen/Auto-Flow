package io.github.alalkipgen.autoflow.ui.media

import io.github.alalkipgen.autoflow.core.getOrNull
import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.core.io.ProjectWrites
import io.github.alalkipgen.autoflow.core.store.ProjectStore
import io.github.alalkipgen.autoflow.media.probe.MediaProbe
import io.github.alalkipgen.autoflow.media.render.FfmpegProgress
import io.github.alalkipgen.autoflow.media.render.FfmpegRunner
import io.github.alalkipgen.autoflow.media.render.InProcessTask
import io.github.alalkipgen.autoflow.media.render.RenderJob
import io.github.alalkipgen.autoflow.media.render.RenderJobRunner
import io.github.alalkipgen.autoflow.media.render.RenderQueue
import io.github.alalkipgen.autoflow.media.render.RenderState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Desktop [RenderQueue]: renders in this process, one job at a time in enqueue order,
 * with the shared [RenderJobRunner] (the same compiler and part-file rename as the Android worker) and the ffmpeg /
 * ffprobe from [tools] (Settings path, else `PATH`). The app window stays open while it renders, so no background
 * service is needed. Cancel: a queued job is skipped, a running one stops ffmpeg (cancelling the coroutine kills
 * the process, ToolRunner contract); the jobs behind keep their place. Call [enqueue], [observe] and [cancel] from
 * one thread (the UI); [hasPendingProject] may be called from any thread.
 *
 * Like the Android worker, a running job holds its project's [ProjectWrites] writer and checks first that the
 * project is still there (and is the same project), so Delete permanently cannot remove a folder that ffmpeg is
 * still writing; a queued or still-stopping job counts as busy in [hasPendingProject].
 *
 * A job that does not end Done (cancelled, failed, crashed) deletes its own half-written
 * `<name>.part.mp4` ([RenderJobRunner.partPath]) with [deleteFile], after ffmpeg has stopped and even while the
 * coroutine is being cancelled; an earlier finished `<name>.mp4` is never touched (the rename only happens on Done).
 */
class InProcessRenderQueue(
    private val fs: FileSystem,
    private val tools: MediaTools,
    private val scope: CoroutineScope,
    private val deleteFile: (String) -> Unit = { deleteScratchFile(it) },
    /** Media tasks done in this process (voice removal), made with this render's ffmpeg. */
    private val inProcess: (FfmpegRunner) -> Map<String, InProcessTask> = { emptyMap() },
) : RenderQueue {
    /** Every job of this run. Swapped as a whole, so [hasPendingProject] can read it from any thread. */
    private val entries = MutableStateFlow<Map<String, Entry>>(emptyMap())
    private val serial = Mutex()
    private var count = 0

    private data class Entry(val state: MutableStateFlow<RenderState>, val job: RenderJob, val launched: Job? = null)

    /** A render is queued or running, so closing the app now would stop it. */
    val busy: Boolean get() = entries.value.values.any { !it.state.value.finished }

    override fun enqueue(job: RenderJob): String {
        val id = "render${++count}"
        val state = MutableStateFlow<RenderState>(RenderState.Queued)
        entries.update { it + (id to Entry(state, job)) }
        val launched = scope.launch {
            serial.withLock {
                if (state.value != RenderState.Queued) return@withLock // cancelled while waiting
                state.value = RenderState.Running(0.0, null)
                var result: RenderState = RenderState.Cancelled
                try {
                    result = try {
                        render(job) { p -> state.update { if (it.finished) it else RenderState.Running(p.fraction, p.speed) } }
                    } catch (e: CancellationException) {
                        state.value = RenderState.Cancelled
                        throw e
                    } catch (e: Throwable) {
                        RenderState.Failed("the render crashed: ${e::class.simpleName}: ${e.message}")
                    }
                } finally {
                    // ffmpeg is stopped by now (ProcessRunner waits for it); the cancel is rethrown after this.
                    if (result !is RenderState.Done) withContext(NonCancellable) { runCatching { deleteFile(RenderJobRunner.partPath(job)) } }
                }
                // A Cancel that ffmpeg's runner turned into a failure stays a Cancel. Progress (ffmpeg's reader thread),
                // Cancel (the UI) and this end each change the state in one compare-and-set, so none undoes another.
                state.update { if (it == RenderState.Cancelled) it else result }
            }
        }
        entries.update { all -> all[id]?.let { all + (id to it.copy(launched = launched)) } ?: all }
        return id
    }

    override fun observe(id: String): Flow<RenderState> = entries.value[id]?.state ?: flowOf(RenderState.Failed("unknown render $id"))

    override fun cancel(id: String) {
        val entry = entries.value[id] ?: return
        var cancelled = false
        entry.state.update { if (it.finished) it else RenderState.Cancelled.also { cancelled = true } }
        if (cancelled) entry.launched?.cancel()
    }

    /**
     * Closing the app: cancels every queued and running render and returns once their ffmpeg has stopped and their
     * part files are removed (the window can close while a render runs; the process must not leave ffmpeg behind).
     */
    suspend fun shutdown() {
        val all = entries.value.values
        all.forEach { if (!it.state.value.finished) it.state.value = RenderState.Cancelled }
        val launched = all.mapNotNull { it.launched }
        launched.forEach { it.cancel() }
        launched.joinAll()
    }

    /**
     * True while a job for the project at [key] is queued, running, or still stopping its ffmpeg after a Cancel.
     * A folder whose path cannot be resolved counts as busy, as on Android.
     */
    override suspend fun hasPendingProject(key: String, canonical: (String) -> String): Boolean {
        val pending = entries.value.values.filter { !it.state.value.finished || it.launched?.isCompleted == false }
        return pending.any { runCatching { canonical(it.job.workDir) == key }.getOrDefault(true) }
    }

    /** Holds the project's writer for the whole render; a project that is gone or was replaced is not rendered. */
    private suspend fun render(job: RenderJob, onProgress: (FfmpegProgress.Progress) -> Unit): RenderState {
        val release = ProjectWrites.awaitWriter(fs.canonicalPath(job.workDir))
        try {
            if (job.projectIdentity != null || !fs.exists(job.workDir)) {
                val current = ProjectStore(fs).open(job.workDir).getOrNull()
                if (current == null || job.projectIdentity?.let { current.id != it } == true) return RenderState.Cancelled
            }
            return renderInProject(job, onProgress)
        } finally {
            release()
        }
    }

    private suspend fun renderInProject(job: RenderJob, onProgress: (FfmpegProgress.Progress) -> Unit): RenderState {
        val runner = tools.runner ?: return RenderState.Failed(NO_RUNNER)
        val ffmpeg = tools.ffmpeg() ?: return RenderState.Failed(NO_FFMPEG)
        val ffprobe = tools.ffprobe() ?: return RenderState.Failed(NO_FFMPEG)
        val ff = FfmpegRunner(runner, ffmpeg, fs)
        return RenderJobRunner(fs, ff, MediaProbe(runner, ffprobe), inProcess(ff)).run(job, onProgress)
    }

    companion object {
        const val NO_FFMPEG = "ffmpeg was not found: set its path in Settings → Tools (or add it to PATH)"
        const val NO_RUNNER = "this app cannot start ffmpeg"
    }
}
