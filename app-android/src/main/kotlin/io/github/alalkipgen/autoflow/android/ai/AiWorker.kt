package io.github.alalkipgen.autoflow.android.ai

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkInfo
import androidx.work.WorkerParameters
import io.github.alalkipgen.autoflow.android.AndroidLanguage
import io.github.alalkipgen.autoflow.android.MainActivity
import io.github.alalkipgen.autoflow.core.recap.AiItemProcessor
import io.github.alalkipgen.autoflow.core.recap.AiJob
import io.github.alalkipgen.autoflow.core.recap.AiJobExecutor
import io.github.alalkipgen.autoflow.core.recap.AiJobState
import io.github.alalkipgen.autoflow.core.recap.AiJobStore
import io.github.alalkipgen.autoflow.core.recap.RpmPacers
import io.github.alalkipgen.autoflow.platform.JvmFs
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.jobs.aiKindLabel
import java.io.File
import kotlinx.coroutines.CancellationException

/**
 * WorkManager worker for one AI job.
 *
 * Runs in the one "ai" WorkManager chain (see [WorkManagerAiJobRunner]): one job at a time, so the shared per-model
 * pacer ([RpmPacers]) holds for all of them. Shows a foreground notification (dataSync type) so it keeps running
 * with the screen off. The loop is the shared [AiJobExecutor] (the same as desktop): checkpoints after
 * every item, items already done in the job's project are checked off without a request, a CANCELLED state is never
 * overwritten, busy → PAUSED, other errors → FAILED. When Android refuses the foreground start (a job that comes up in the
 * background on Android 12+), the job is PAUSED with [AiJobExecutor.BACKGROUND_REFUSED] and the chain goes on; when Android 15
 * stops it after its 6 hours a day in the background, it is PAUSED with [AiJobExecutor.FGS_LIMIT] and a notification says
 * so. Both continue by themselves when the app opens ([WorkManagerAiJobRunner.continueWaiting]). A job file that cannot be read is left as it is and reported
 * (never treated as a finished job); a missing one means there is nothing to do.
 *
 * [AiItemProcessor] is resolved from [AiWorkerRegistry] so it survives process recreation.
 */
class AiWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    private val nm = context.getSystemService(NotificationManager::class.java)

    override suspend fun doWork(): Result {
        // Success, as for a missing or damaged job: a failure would also fail every job queued after it in the chain.
        val jobId = inputData.getString(KEY_JOB_ID) ?: return Result.success().also { android.util.Log.w("AiWorker", "no job id") }
        val store = jobStore()
        val job = when (val r = store.read(jobId)) {
            AiJobStore.Read.Missing, AiJobStore.Read.Removed -> return Result.success()
            is AiJobStore.Read.Damaged -> {
                // Kept on disk for the Jobs screen / a bug report; the chain goes on with the other jobs.
                android.util.Log.w("AiWorker", r.reason)
                return Result.success()
            }
            is AiJobStore.Read.Ok -> r.job
        }
        if (job.state == AiJobState.CANCELLED || job.state == AiJobState.DONE) return Result.success()

        try {
            setForeground(buildForeground(labelFor(job), AndroidLanguage.text(UiText.NOTIFY_STARTING)))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Android 12+ refuses a foreground start from the background (the chain's next job may start with the app
            // closed): pause with the reason so Resume runs it, and let the chain go on — unless a Quick run holds the app
            // in the foreground (QuickRunService), when the job runs under that one.
            android.util.Log.w("AiWorker", "foreground refused: ${e::class.simpleName}: ${e.message}")
            if (io.github.alalkipgen.autoflow.android.QuickRunService.held == null) {
                pauseRefused(store, jobId)
                AiWorkerRegistry.onJobsChanged?.invoke()
                return Result.success()
            }
        }
        // No processor (not registered in this process) → the executor FAILS the job with a reason; never DONE.
        try {
            AiJobExecutor(store, AiWorkerRegistry.processor, onChange = {
                AiWorkerRegistry.onJobsChanged?.invoke()
                updateNotification(labelFor(it), AndroidLanguage.text(UiText.AI_NOTIFY_LEFT, "n" to it.items.size))
            }).run(jobId)
        } catch (e: CancellationException) {
            // Android 15's 6 hours a day of background work are used up: paused until the app opens (WorkManager's
            // rerun in the background is refused and keeps the reason).
            if (Build.VERSION.SDK_INT >= 31 && stopReason == WorkInfo.STOP_REASON_FOREGROUND_SERVICE_TIMEOUT) {
                pauseLimit(store, jobId)?.let { notifyLimit(labelFor(it)) }
                AiWorkerRegistry.onJobsChanged?.invoke()
            }
            throw e
        }
        return Result.success()
    }

    /**
     * Before Android 12 an expedited job runs as a foreground service: WorkManager asks for this notification before
     * [doWork], which then updates it as usual.
     */
    override suspend fun getForegroundInfo(): ForegroundInfo {
        val job = inputData.getString(KEY_JOB_ID)?.let { jobStore().load(it) }
        return buildForeground(job?.let(::labelFor) ?: AndroidLanguage.text(UiText.CHANNEL_AI_JOBS), AndroidLanguage.text(UiText.NOTIFY_STARTING))
    }

    private fun jobStore() = AiJobStore(JvmFs(), File(applicationContext.filesDir, "autoflow/ai-jobs").absolutePath)

    /** The job's name as the Jobs screen shows it, in the language chosen now. */
    private fun labelFor(job: AiJob): String = aiKindLabel(job.kind, AndroidLanguage.current())

    /** Tapping the notification opens the app, from the first one and from every update. */
    private fun tap(): PendingIntent? = PendingIntent.getActivity(
        applicationContext, 0,
        Intent(applicationContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun buildForeground(title: String, text: String): ForegroundInfo {
        ensureChannel()
        val n = finish(Notification.Builder(applicationContext, CHANNEL_ID).apply {
            setSmallIcon(android.R.drawable.ic_media_play)
            setContentTitle(title)
            setContentText(text)
            setOngoing(true)
            setContentIntent(tap())
        })
        return if (Build.VERSION.SDK_INT >= 29)
            ForegroundInfo(ID_NOTIFICATION, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else
            ForegroundInfo(ID_NOTIFICATION, n)
    }

    private fun updateNotification(title: String, text: String) {
        ensureChannel()
        val n = Notification.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(tap())
            .build()
        nm?.notify(ID_NOTIFICATION, n)
    }

    /** A plain notification (the foreground one goes with the service): what stopped the job and how it goes on. */
    private fun notifyLimit(title: String) {
        ensureChannel()
        val text = AndroidLanguage.text(UiText.FGS_LIMIT_PAUSED)
        val n = Notification.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_pause)
            .setContentTitle(AndroidLanguage.text(UiText.FGS_LIMIT_PAUSED_TITLE, "title" to title))
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(tap())
            .setAutoCancel(true)
            .build()
        runCatching { nm?.notify(ID_PAUSED, n) }
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < 26) return
        nm?.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, AndroidLanguage.text(UiText.CHANNEL_AI_JOBS), NotificationManager.IMPORTANCE_LOW)
        )
    }

    companion object {
        /**
         * A job the system would not start in the background: PAUSED with [AiJobExecutor.BACKGROUND_REFUSED] (one paused by
         * the 6-hour limit keeps that reason), unless it ended meanwhile.
         */
        internal fun pauseRefused(store: AiJobStore, jobId: String): AiJob? = store.update(jobId) {
            if (it.state == AiJobState.CANCELLED || it.state == AiJobState.DONE) it
            else it.copy(state = AiJobState.PAUSED, error = if (it.error == AiJobExecutor.FGS_LIMIT) it.error else AiJobExecutor.BACKGROUND_REFUSED)
        }

        /** A job Android stopped at its 6-hour background limit: PAUSED with [AiJobExecutor.FGS_LIMIT], unless it ended meanwhile. */
        internal fun pauseLimit(store: AiJobStore, jobId: String): AiJob? = store.update(jobId) {
            if (it.state == AiJobState.CANCELLED || it.state == AiJobState.DONE) it
            else it.copy(state = AiJobState.PAUSED, error = AiJobExecutor.FGS_LIMIT)
        }?.takeIf { it.state == AiJobState.PAUSED }

        /** [Notification.Builder.build]; a unit test replaces it, as the Android stubs build nothing. */
        internal var finish: (Notification.Builder) -> Notification = { it.build() }

        const val KEY_JOB_ID = "job_id"
        const val CHAIN_NAME = "ai"
        const val CHANNEL_ID = "af_ai"
        const val ID_NOTIFICATION = 2001
        const val ID_PAUSED = 2002
    }
}

/**
 * App-level singleton holding the [AiItemProcessor]; set by [AndroidModule] at startup.
 * WorkManager may recreate the Worker in a fresh process, so the processor must be re-registered
 * by [AutoFlowApp.onCreate] before any Worker can run.
 */
object AiWorkerRegistry {
    @Volatile
    internal var onJobsChanged: (() -> Unit)? = null

    @Volatile
    var processor: AiItemProcessor? = null
}
