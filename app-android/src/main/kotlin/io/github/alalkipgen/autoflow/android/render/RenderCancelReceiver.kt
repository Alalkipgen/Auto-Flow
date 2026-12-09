package io.github.alalkipgen.autoflow.android.render

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri

/** The render notification's Cancel: stops only that render ([RenderJobs.cancel]); the queue goes on. */
class RenderCancelReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        intent.getStringExtra(EXTRA_ID)?.let { RenderJobs.of(context).cancel(it) }
    }

    companion object {
        private const val EXTRA_ID = "id"

        /** The render's id is also the intent's data: Android tells PendingIntents apart by request code and data, not extras. */
        fun intent(context: Context, id: String): PendingIntent = PendingIntent.getBroadcast(
            context,
            id.hashCode(),
            Intent(context, RenderCancelReceiver::class.java).setData(Uri.fromParts("autoflow-render", id, null)).putExtra(EXTRA_ID, id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }
}
