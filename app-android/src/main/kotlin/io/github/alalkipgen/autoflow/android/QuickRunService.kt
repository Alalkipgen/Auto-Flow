package io.github.alalkipgen.autoflow.android

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import io.github.alalkipgen.autoflow.ui.i18n.UiText

/**
 * The one foreground job of a Quick run (Quick Subtitles, Quick Dub). Started while the app is on screen when the run
 * starts going by itself ([AndroidQuickPresence.hold]), it keeps the app in the foreground for every step, so each step's
 * AI job or render starts and goes on with the app in the background or the screen off, and its notification shows the
 * step the run is on (a tap opens the project). It ends when the run waits on the user, stops or ends
 * ([AndroidQuickPresence.release]), or when Android's daily time for it is up (Android 15+); the run then waits before
 * its next step, as without it.
 */
class QuickRunService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val dir = intent?.getStringExtra(EXTRA_DIR) ?: held ?: ""
        val n = notification(this, dir, title, text)
        try {
            if (Build.VERSION.SDK_INT >= 29) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else startForeground(ID, n)
        } catch (e: Exception) {
            // Refused after all (Android 12+ with the app gone to the background meanwhile): the run waits as without it.
            android.util.Log.w("QuickRunService", "foreground refused: ${e::class.simpleName}: ${e.message}")
            held = null
            stopSelf()
            return START_NOT_STICKY
        }
        started = true
        // Released before Android got here: stop now (stopping it before it reached the foreground would crash the app).
        if (held == null) stop()
        return START_NOT_STICKY
    }

    /** Android 15+: the daily time for this kind of foreground job is used up; the run waits before its next step. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        held = null
        stop()
    }

    override fun onDestroy() {
        started = false
        super.onDestroy()
    }

    private fun stop() {
        started = false
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    companion object {
        private const val ID = 32
        private const val CHANNEL = "quick-progress"
        private const val EXTRA_DIR = "dir"

        /** The project whose run holds the app in the foreground now; null = none. AI jobs and renders may start under it. */
        @Volatile var held: String? = null
            private set
        @Volatile private var started = false
        @Volatile private var title = ""
        @Volatile private var text = ""

        /**
         * Holds the app in the foreground for [dir]'s run, or only shows its new step ([title], [text]) when it already does.
         * Throws where Android refuses to start foreground work now (Android 12+ with the app in the background).
         */
        fun hold(context: Context, dir: String, title: String, text: String) {
            this.title = title
            this.text = text
            if (held == dir && started) {
                runCatching { context.getSystemService(NotificationManager::class.java)?.notify(ID, notification(context, dir, title, text)) }
                return
            }
            if (held == dir) return // starting: it shows the newest step when it gets there
            context.startForegroundService(Intent(context, QuickRunService::class.java).putExtra(EXTRA_DIR, dir))
            held = dir
        }

        /** [dir]'s run no longer goes by itself: the foreground job ends (now, or as soon as it has started). */
        fun release(context: Context, dir: String) {
            if (held != dir) return
            held = null
            if (started) context.stopService(Intent(context, QuickRunService::class.java))
        }

        private fun notification(context: Context, dir: String, title: String, text: String): Notification {
            val nm = context.getSystemService(NotificationManager::class.java)
            // Quiet: it changes with every step. Created again each time, so its name follows the app's language.
            nm?.createNotificationChannel(NotificationChannel(CHANNEL, AndroidLanguage.text(UiText.CHANNEL_QUICK_PROGRESS), NotificationManager.IMPORTANCE_LOW))
            val b = Notification.Builder(context, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_notify_sync)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(Notification.BigTextStyle().bigText(text))
                .setProgress(0, 0, true)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
            if (dir.isNotEmpty()) b.setContentIntent(PendingIntent.getActivity(context, dir.hashCode(),
                AndroidQuickPresence.openIntent(context, dir).setData(AndroidQuickPresence.identity(dir)),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            if (Build.VERSION.SDK_INT >= 31) b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            return b.build()
        }
    }
}
