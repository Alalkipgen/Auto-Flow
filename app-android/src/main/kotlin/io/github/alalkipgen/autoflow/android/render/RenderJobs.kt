package io.github.alalkipgen.autoflow.android.render

import android.content.Context
import io.github.alalkipgen.autoflow.core.model.CoreJson
import io.github.alalkipgen.autoflow.media.render.RenderJob
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID

/**
 * The render jobs of this app, shared by [WorkManagerRenderQueue], [RenderWorker] and the
 * notification's Cancel ([RenderCancelReceiver]). In [dir]:
 * - `<id>.json` — the [RenderJob] (WorkManager input data is capped at 10 KB). It stays until WorkManager no longer
 *   runs or retries that work ([prune]), so a render restarted after the process died still finds it.
 * - `<id>.cancel` — the owner cancelled it. Cancelling never cancels the WorkManager work, because WorkManager would
 *   also cancel every render queued behind it in the chain: a marked job that has not started is skipped, and the
 *   one rendering in this process is stopped.
 * - `<id>.started` — its render began and has not ended normally. Found while the job does not run in this process,
 *   the render was cut off ([interrupted]): the process died, or WorkManager stopped the worker and will run it
 *   again. That rerun must not render a second time.
 * - `<id>.stopped` — why WorkManager stopped it ([stopped]), the text its job ends with.
 * - `<id>.paused` — WorkManager stopped it at Android's 6-hour background limit ([paused]): its rerun waits until it
 *   may run in the foreground again (the app is opened) and then renders, keeping what earlier runs made.
 */
class RenderJobs(private val dir: File) {
    private val running = HashMap<String, () -> Unit>()

    /** Also kept in memory, so a cancel still holds when the marker file cannot be written. */
    private val cancelled = HashSet<String>()

    /** Writes the job durably (temp file → fsync → rename). */
    fun write(id: String, job: RenderJob) {
        val target = file(id, JOB) ?: throw IOException("not a render id: $id")
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException("cannot create ${dir.path}")
        val tmp = File(dir, "$id$JOB.tmp")
        FileOutputStream(tmp).use { out ->
            out.write(CoreJson.encodeToString(RenderJob.serializer(), job).encodeToByteArray())
            out.fd.sync()
        }
        if (!tmp.renameTo(target)) {
            tmp.delete()
            throw IOException("cannot save ${target.path}")
        }
    }

    /** Throws when the job file is missing or unreadable. */
    fun read(id: String): RenderJob {
        val f = file(id, JOB) ?: throw IOException("not a render id: $id")
        return CoreJson.decodeFromString(RenderJob.serializer(), f.readText())
    }

    fun exists(id: String): Boolean = file(id, JOB)?.isFile == true

    @Synchronized
    fun remove(id: String) {
        file(id, JOB)?.delete()
        file(id, CANCEL)?.delete()
        file(id, STARTED)?.delete()
        file(id, STOPPED)?.delete()
        file(id, PAUSED)?.delete()
        cancelled -= id
    }

    @Synchronized
    fun isCancelled(id: String): Boolean = id in cancelled || file(id, CANCEL)?.exists() == true

    @Synchronized
    fun isRunning(id: String): Boolean = id in running

    /**
     * The worker, before it renders: true = go, and [stop] stops this render if the owner cancels it from now on;
     * false = it was cancelled before it started, so it must not render.
     */
    @Synchronized
    fun begin(id: String, stop: () -> Unit): Boolean {
        if (isCancelled(id)) return false
        running[id] = stop
        runCatching { dir.mkdirs(); file(id, STARTED)?.createNewFile() }
        return true
    }

    /** The render ended; [finished] = false when WorkManager stopped it, so its rerun ends with [interrupted]. */
    @Synchronized
    fun end(id: String, finished: Boolean = true) {
        running -= id
        if (finished) file(id, STARTED)?.delete()
    }

    /** WorkManager stopped the render of [id]; [reason] is what its job ends with. */
    @Synchronized
    fun stopped(id: String, reason: String) {
        val f = file(id, STOPPED) ?: return
        runCatching { dir.mkdirs(); f.writeText(reason) }
    }

    /** WorkManager stopped the render of [id] at the 6-hour limit: its rerun waits for the app instead of ending. */
    @Synchronized
    fun paused(id: String) {
        val f = file(id, PAUSED) ?: return
        runCatching { dir.mkdirs(); f.createNewFile() }
    }

    @Synchronized
    fun isPaused(id: String): Boolean = file(id, PAUSED)?.isFile == true

    /** The paused render of [id] is in the foreground again. */
    @Synchronized
    fun resumed(id: String) { file(id, PAUSED)?.delete() }

    /** Why the render of [id] was cut off, when it began, never ended normally and does not run in this process; else null. */
    @Synchronized
    fun interrupted(id: String): String? {
        if (id in running || file(id, STARTED)?.isFile != true) return null
        return runCatching { file(id, STOPPED)?.readText()?.takeIf { it.isNotBlank() } }.getOrNull() ?: RenderStops.CLOSED
    }

    /** Marks [id] cancelled and stops it when it is rendering in this process; true = it was running. */
    @Synchronized
    fun cancel(id: String): Boolean {
        val marker = file(id, CANCEL) ?: return false
        cancelled += id
        runCatching { dir.mkdirs(); marker.createNewFile() }
        val stop = running[id] ?: return false
        stop()
        return true
    }

    /**
     * Deletes the files of jobs WorkManager no longer runs or retries ([active] = the ids of its unfinished render
     * work) once they are older than [graceMs], because an enqueue may still be on its way. Returns how many.
     */
    @Synchronized
    fun prune(active: Set<String>, nowMs: Long = System.currentTimeMillis(), graceMs: Long = GRACE_MS): Int {
        var deleted = 0
        for (f in dir.listFiles().orEmpty()) {
            val id = f.name.substringBefore('.')
            if (id in active || id in running || nowMs - f.lastModified() <= graceMs) continue
            if (f.delete()) {
                deleted++
                cancelled -= id
            }
        }
        return deleted
    }

    /** Only real ids name files, so an id can never point outside [dir]. */
    private fun file(id: String, suffix: String): File? =
        if (runCatching { UUID.fromString(id).toString() == id }.getOrDefault(false)) File(dir, "$id$suffix") else null

    companion object {
        const val GRACE_MS = 60 * 60 * 1000L
        private const val JOB = ".json"
        private const val CANCEL = ".cancel"
        private const val STARTED = ".started"
        private const val STOPPED = ".stopped"
        private const val PAUSED = ".paused"

        @Volatile private var shared: RenderJobs? = null

        /** One per process: the queue, the worker and the Cancel receiver must agree on what is running. */
        fun of(context: Context): RenderJobs = shared ?: synchronized(this) {
            shared ?: RenderJobs(File(context.applicationContext.filesDir, "render-jobs")).also { shared = it }
        }
    }
}
