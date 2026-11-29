package io.github.alalkipgen.autoflow.android

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.result.contract.ActivityResultContract

/**
 * `ACTION_GET_CONTENT` for one or more type filters (D-125): `GetContent` takes one type only, so Clean up sound
 * (audio or video) showed videos only. One filter = that type; more = the any-type filter plus `EXTRA_MIME_TYPES`. [multiple] lets the
 * user pick several files; the result is every picked URI (none when cancelled).
 */
class PickContent(private val multiple: Boolean) : ActivityResultContract<List<String>, List<Uri>>() {
    override fun createIntent(context: Context, input: List<String>): Intent =
        Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE).apply {
            type = input.singleOrNull() ?: ANY
            if (input.size > 1) putExtra(Intent.EXTRA_MIME_TYPES, input.toTypedArray())
            if (multiple) putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        }

    override fun parseResult(resultCode: Int, intent: Intent?): List<Uri> {
        if (resultCode != Activity.RESULT_OK || intent == null) return emptyList()
        val clip = intent.clipData
        val fromClip = if (clip == null) emptyList() else (0 until clip.itemCount).mapNotNull { clip.getItemAt(it).uri }
        val all = (listOfNotNull(intent.data) + fromClip).distinct()
        return if (multiple) all else all.take(1)
    }

    private companion object {
        const val ANY = "*/*"
    }
}
