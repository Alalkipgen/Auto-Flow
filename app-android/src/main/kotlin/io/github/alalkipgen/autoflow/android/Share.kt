package io.github.alalkipgen.autoflow.android

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import io.github.alalkipgen.autoflow.ui.i18n.UiText

/** Copy / share plain text (crash reports, Self-test reports) so the owner can paste it back into chat. */
object Share {
    fun copy(context: Context, label: String, text: String) {
        context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(context, AndroidLanguage.text(UiText.COPIED), Toast.LENGTH_SHORT).show()
    }

    /** No app to share with, or a report too big to hand over, says so (Copy still works) instead of closing the app. */
    fun send(context: Context, subject: String, text: String) {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, subject).putExtra(Intent.EXTRA_TEXT, text)
        try {
            context.startActivity(Intent.createChooser(send, subject).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: RuntimeException) { // ActivityNotFoundException, or the report over the system's size limit
            Toast.makeText(context, AndroidLanguage.text(UiText.SHARE_REPORT_FAILED), Toast.LENGTH_LONG).show()
        }
    }
}
