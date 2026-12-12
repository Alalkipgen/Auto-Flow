package io.github.alalkipgen.autoflow.android.render

import android.app.ActivityManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.SystemClock
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import io.github.alalkipgen.autoflow.android.AndroidLanguage
import io.github.alalkipgen.autoflow.core.getOrNull
import io.github.alalkipgen.autoflow.media.probe.MediaProbe
import io.github.alalkipgen.autoflow.media.render.FfmpegProgress
import io.github.alalkipgen.autoflow.media.render.FfmpegRunner
import io.github.alalkipgen.autoflow.media.render.RenderJob
import io.github.alalkipgen.autoflow.media.render.RenderJobRunner
import io.github.alalkipgen.autoflow.media.render.RenderState
import io.github.alalkipgen.autoflow.platform.AndroidToolLocator
import io.github.alalkipgen.autoflow.platform.JvmFs
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import java.io.File
import java.util.Locale
import kotlin.coroutines.cancellation.CancellationException

/**
 * Runs one [RenderJob] as a WorkManager foreground worker: a progress notification with Cancel,
 * keeps going with the screen off or the app in the background. The unique "render" chain in
 * [WorkManagerRenderQueue] keeps renders to one at a time; [RenderExecution] holds the rules (cancel stops only this
 * render, every outcome is a succeeded work so the chain goes on). The job file is the work id in [RenderJobs].
 */
class RenderWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private val nm = context.getSystemService(NotificationManager::class.java)
    private var lastProgress = 0L
    private var lastNotify = 0L
    private var title = ""

    override suspend fun doWork(): Result {
        var foreground: String? = null
        val outcome = try {
            RenderExecution(RenderJobs.of(applicationContext), ::render, stopReason = ::stopReasonText, pauses = ::pausesNow,
                onPaused = { notifyPaused(it.title) }).run(
                id.toString(),
                foreground = { job ->
                    title = job.title
                    val (note, ok) = startForeground(job.title)
                    // A Quick run's foreground job (QuickRunService) keeps the app in the foreground for its render too.
                    val held = !ok && io.github.alalkipgen.autoflow.android.QuickRunService.held != null
                    foreground = if (held) "$note; held by the Quick run" else note
                    ok || held
                },
                onProgress = ::onProgress,
            )
        } catch (e: CancellationException) {
            // Stopped by WorkManager: the reason is recorded, its rerun ends with it (RenderExecution).
            nm?.cancel(ID_PROGRESS)
            if (title.isNotEmpty()) {
                if (pausesNow() || RenderJobs.of(applicationContext).isPaused(id.toString())) notifyPaused(title) else notifyStopped(title, stopReasonText())
            }
            throw e
        } catch (e: Throwable) {
            RenderExecution.Outcome(RenderState.Failed("the render crashed: ${e::class.simpleName}: ${e.message}"), null)
        }
        nm?.cancel(ID_PROGRESS)
        outcome.job?.let { notifyFinished(it.title, outcome.state) }
        return Result.success(RenderData.output(outcome.state, foreground))
    }

    private suspend fun render(job: RenderJob, onProgress: (FfmpegProgress.Progress) -> Unit): RenderState {
        val fs = JvmFs()
        val release = io.github.alalkipgen.autoflow.core.io.ProjectWrites.awaitWriter(fs.canonicalPath(job.workDir))
        try {
            if (job.projectIdentity != null || !fs.exists(job.workDir)) {
                val current = io.github.alalkipgen.autoflow.core.store.ProjectStore(fs).open(job.workDir).getOrNull()
                if (current == null || job.projectIdentity?.let { current.id != it } == true) return RenderState.Cancelled
            }
            return renderInProject(job, onProgress)
        } finally { release() }
    }

    private suspend fun renderInProject(job: RenderJob, onProgress: (FfmpegProgress.Progress) -> Unit): RenderState {
        val tools = AndroidToolLocator(applicationContext.applicationInfo.nativeLibraryDir)
        val ffmpeg = tools.findFfmpeg()
        val ffprobe = tools.findFfprobe()
        if (ffmpeg == null || ffprobe == null) return RenderState.Failed("the bundled ffmpeg/ffprobe is not in this app (nativeLibraryDir)")
        val runner = ProcessToolRunner()
        val fs = JvmFs()
        val ff = FfmpegRunner(runner, ffmpeg, fs)
        // On-device voice removal runs here too, checked against ActivityManager's free memory.
        val own = mapOf(io.github.alalkipgen.autoflow.media.audio.VoiceRemovalJob.KIND to
            io.github.alalkipgen.autoflow.platform.VoiceRemovalRun(ff, memory = { availableMemory(applicationContext) }))
        return RenderJobRunner(fs, ff, MediaProbe(runner, ffprobe), own).run(job, onProgress)
    }

    /**
     * Asks WorkManager to run this worker in its foreground service (mediaProcessing on Android 15+, else dataSync)
     * and returns a report line and whether the service actually reached the foreground. If it did not, the
     * job fails rather than silently running without the background-execution guarantee.
     */
    private suspend fun startForeground(title: String): Pair<String, Boolean> {
        val n = progressNotification(title, AndroidLanguage.text(UiText.NOTIFY_STARTING), null)
        val (info, type) = when {
            Build.VERSION.SDK_INT >= 35 -> ForegroundInfo(ID_PROGRESS, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING) to "mediaProcessing"
            Build.VERSION.SDK_INT >= 29 -> ForegroundInfo(ID_PROGRESS, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) to "dataSync"
            else -> ForegroundInfo(ID_PROGRESS, n) to "foreground"
        }
        return try {
            setForeground(info)
            // The service handles the start on the main thread, and some phones list it late: check a few times.
            val check = ForegroundCheck.run(::inForeground)
            "$type requested, running in the foreground: ${check.note}" to check.running
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            "$type refused (${e::class.simpleName}: ${e.message})" to false
        }
    }

    /** Own services are still listed by [ActivityManager.getRunningServices]; it is the only "is it foreground" check. */
    @Suppress("DEPRECATION")
    private fun inForeground(): Boolean = runCatching {
        applicationContext.getSystemService(ActivityManager::class.java).getRunningServices(MAX_SERVICES)
            .any { it.service.className == FOREGROUND_SERVICE && it.foreground }
    }.getOrDefault(false)

    private fun onProgress(p: FfmpegProgress.Progress) {
        if (isStopped) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastProgress >= PROGRESS_EVERY_MS || p.done) {
            lastProgress = now
            setProgressAsync(RenderData.progress(p))
        }
        if (now - lastNotify >= NOTIFY_EVERY_MS) {
            lastNotify = now
            val percent = (p.fraction * 100).toInt()
            nm?.notify(ID_PROGRESS, progressNotification(title, "$percent%" + (p.speed?.let { " · %.2f×".format(Locale.ROOT, it) } ?: ""), percent))
        }
    }

    private fun progressNotification(title: String, text: String, percent: Int?): Notification {
        ensureChannel(applicationContext)
        return Notification.Builder(applicationContext, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle(AndroidLanguage.text(UiText.RENDER_NOTIFY_RUNNING, "title" to title))
            .setContentText(text)
            .setContentIntent(openIntent())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(100, percent ?: 0, percent == null)
            // Not WorkManager's cancel intent: that would also cancel every render queued behind this one.
            .addAction(Notification.Action.Builder(null, AndroidLanguage.text(UiText.CANCEL), RenderCancelReceiver.intent(applicationContext, id.toString())).build())
            .build()
    }

    /** WorkManager's stop reason in words; it is only known on Android 12+. */
    private fun stopReasonText(): String = RenderStops.reason(if (Build.VERSION.SDK_INT >= 31) stopReason else null)

    /** Android 15's 6 hours a day of background rendering are used up: the render waits for the app ([RenderStops.pauses]). */
    private fun pausesNow(): Boolean = Build.VERSION.SDK_INT >= 31 && RenderStops.pauses(stopReason)

    private fun notifyPaused(title: String) {
        ensureChannel(applicationContext)
        val text = AndroidLanguage.text(UiText.FGS_LIMIT_PAUSED)
        val n = Notification.Builder(applicationContext, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_media_pause)
            .setContentTitle(AndroidLanguage.text(UiText.FGS_LIMIT_PAUSED_TITLE, "title" to title))
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(openIntent())
            .setAutoCancel(true)
            .build()
        runCatching { nm?.notify(ID_DONE, n) }
    }

    private fun notifyStopped(title: String, reason: String) {
        val n = Notification.Builder(applicationContext, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_notify_sync_noanim)
            .setContentTitle(AndroidLanguage.text(UiText.RENDER_NOTIFY_STOPPED, "title" to title))
            .setContentText(reason)
            .setStyle(Notification.BigTextStyle().bigText(reason))
            .setContentIntent(openIntent())
            .setAutoCancel(true)
            .build()
        nm?.notify(ID_DONE, n)
    }

    private fun notifyFinished(title: String, state: RenderState) {
        val text = when (state) {
            is RenderState.Done -> AndroidLanguage.text(UiText.RENDER_NOTIFY_SAVED, "file" to File(state.output).name)
            is RenderState.Failed -> AndroidLanguage.text(UiText.RENDER_NOTIFY_FAILED_WHY, "reason" to state.reason)
            else -> return
        }
        val n = Notification.Builder(applicationContext, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_notify_sync_noanim)
            .setContentTitle(AndroidLanguage.text(if (state is RenderState.Done) UiText.RENDER_NOTIFY_DONE else UiText.RENDER_NOTIFY_FAILED, "title" to title))
            .setContentText(text)
            .setContentIntent(openIntent())
            .setAutoCancel(true)
            .build()
        nm?.notify(ID_DONE, n)
    }

    /** Opens the screen that queued the render ([RenderData.KEY_OPEN]), else the app. */
    private fun openIntent(): PendingIntent? {
        val ctx = applicationContext
        val intent = inputData.getString(RenderData.KEY_OPEN)?.let { Intent().setClassName(ctx, it).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP) }
            ?: ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)
            ?: return null
        return PendingIntent.getActivity(ctx, 2, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    companion object {
        private const val CHANNEL = "render"
        private const val FOREGROUND_SERVICE = "androidx.work.impl.foreground.SystemForegroundService"
        private const val ID_PROGRESS = 21
        private const val ID_DONE = 22
        private const val MAX_SERVICES = 50
        private const val PROGRESS_EVERY_MS = 500L
        private const val NOTIFY_EVERY_MS = 1_000L

        /** Created again each time: the same id only renames the channel, in the language chosen now. */
        fun ensureChannel(context: Context) {
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            nm.createNotificationChannel(NotificationChannel(CHANNEL, AndroidLanguage.text(UiText.CHANNEL_RENDERS), NotificationManager.IMPORTANCE_LOW))
        }
    }
}

/** `ActivityManager.MemoryInfo.availMem`: what the system can give an app now; null when unknown. */
internal fun availableMemory(context: Context): Long? = runCatching {
    val am = context.getSystemService(ActivityManager::class.java) ?: return null
    ActivityManager.MemoryInfo().also(am::getMemoryInfo).availMem.takeIf { it > 0 }
}.getOrNull()

/** The device's total memory, for the on-device download cards (Final Plan G6). */
internal fun totalMemory(context: Context): Long? = runCatching {
    val am = context.getSystemService(ActivityManager::class.java) ?: return null
    ActivityManager.MemoryInfo().also(am::getMemoryInfo).totalMem.takeIf { it > 0 }
}.getOrNull()
