package io.github.alalkipgen.autoflow.android

import android.app.Activity
import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.quick.ProjectOpenRequests
import io.github.alalkipgen.autoflow.ui.quick.QuickPresence

/**
 * Android's [QuickPresence]: the app is in the background while none of its activities is started. Only Android 12+
 * refuses to start foreground work then, so below it a Quick run never waits. Its "waiting" notification opens
 * [MainActivity] with the project's folder ([EXTRA_OPEN_PROJECT]); with notifications turned off the Quick card still
 * says why the run waits.
 */
class AndroidQuickPresence(private val app: Application, private val sdk: Int = Build.VERSION.SDK_INT) : QuickPresence {
    @Volatile private var started = 0

    init {
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) { started++ }
            override fun onActivityStopped(activity: Activity) { if (started > 0) started-- }
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
            override fun onActivityResumed(activity: Activity) {}
            override fun onActivityPaused(activity: Activity) {}
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
            override fun onActivityDestroyed(activity: Activity) {}
        })
    }

    override fun inBackground(): Boolean = sdk >= 31 && started == 0

    override fun notifyPaused(dir: String, title: String, text: String) {
        val nm = app.getSystemService(NotificationManager::class.java) ?: return
        // Created again each time: the same id only renames the channel, in the language chosen now.
        nm.createNotificationChannel(NotificationChannel(CHANNEL, AndroidLanguage.text(UiText.CHANNEL_QUICK_RUNS), NotificationManager.IMPORTANCE_DEFAULT))
        val n = Notification.Builder(app, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_notify_sync_noanim)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(PendingIntent.getActivity(app, dir.hashCode(), openIntent(app, dir).setData(identity(dir)),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .setAutoCancel(true)
            .build()
        runCatching { nm.notify(dir, ID, n) } // notifications turned off: nothing shows, the card still says it
    }

    override fun clearPaused(dir: String) {
        app.getSystemService(NotificationManager::class.java)?.cancel(dir, ID)
    }

    /** [QuickRunService]: one foreground job for the run's steps; false where Android refuses it now (the run then waits). */
    override fun hold(dir: String, title: String, text: String): Boolean = try {
        QuickRunService.hold(app, dir, title, text)
        true
    } catch (e: Exception) {
        android.util.Log.w("AndroidQuickPresence", "no foreground for the Quick run: ${e::class.simpleName}: ${e.message}")
        false
    }

    override fun release(dir: String) = QuickRunService.release(app, dir)

    companion object {
        const val EXTRA_OPEN_PROJECT = "io.github.alalkipgen.autoflow.OPEN_PROJECT"
        private const val CHANNEL = "quick"
        private const val ID = 31

        /**
         * What tells one project's notification from another's: Android tells PendingIntents apart by their request code
         * and data, not their extras, so two folders whose names share a hash code would share one and open the same project.
         */
        fun identity(dir: String): Uri = Uri.fromParts("autoflow-project", dir, null)

        fun openIntent(context: Context, dir: String): Intent = Intent(context, MainActivity::class.java)
            .putExtra(EXTRA_OPEN_PROJECT, dir)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)

        /** The project folder a notification asks [MainActivity] to open, handed to [requests]; true = it had one. */
        fun takeOpen(intent: Intent?, requests: ProjectOpenRequests): Boolean {
            val dir = intent?.getStringExtra(EXTRA_OPEN_PROJECT)?.takeIf { it.isNotBlank() } ?: return false
            requests.request(dir)
            return true
        }
    }
}
