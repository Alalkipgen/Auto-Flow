package io.github.alalkipgen.autoflow.platform

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import io.github.alalkipgen.autoflow.core.io.MediaTypes
import java.io.File
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * Android SAF file picker. The activity calls [onResult] from its `ActivityResultCallback`; the caller
 * registers a launcher with [contract] = `Intent.ACTION_GET_CONTENT` and passes the URI list back here.
 *
 * Usage: register in MainActivity, inject the same instance into Koin.
 */
class AndroidFilePicker(private val context: Context) : FilePicker {
    private val pending = AtomicReference<((List<Uri>) -> Unit)?>(null)

    /** Call this from an `ActivityResultCallback<List<Uri>>` registered in the activity. */
    fun onResult(uris: List<Uri>) { pending.getAndSet(null)?.invoke(uris) }

    override suspend fun pickFolder(title: String, startDir: String?): PlatformResult<String?> =
        PlatformResult.Unsupported("Folder picker not available on Android — projects are in the app's folder")

    override suspend fun pickFiles(
        title: String,
        extensions: Set<String>,
        multiple: Boolean,
        startDir: String?,
    ): PlatformResult<List<String>> {
        // One pick at a time: a second one (two quick taps) is refused at once instead of replacing the first's answer.
        val uris = suspendCancellableCoroutine<List<Uri>?> { cont ->
            val answer: (List<Uri>) -> Unit = { uris -> if (cont.isActive) cont.resume(uris) }
            if (!pending.compareAndSet(null, answer)) {
                cont.resume(null)
                return@suspendCancellableCoroutine
            }
            cont.invokeOnCancellation { pending.compareAndSet(answer, null) }
            // The activity listens for this via launchPickIntent()
            launchPickIntent(title, extensions, multiple)
        } ?: return PlatformResult.Unsupported("Another file pick is already running")
        if (uris.isEmpty()) return PlatformResult.Ok(emptyList())
        // Copy each URI to a cache temp file so the rest of the app can read it as a plain path; the provider
        // queries and the copy run off the main thread (a movie can be gigabytes).
        val cr = context.contentResolver
        val copied = PickedCopies.copyAll(
            uris.map { uri -> PickedCopies.Item({ extensionFor(uri, cr, extensions) }, { shownName(uri, cr) }, { cr.openInputStream(uri) }) },
            copiesDir(),
        )
        return when {
            copied.paths.isNotEmpty() -> PlatformResult.Ok(copied.paths)
            copied.rejected.isNotEmpty() -> PlatformResult.Failed(
                "Choose a ${extensions.sorted().joinToString(" / ") { ".$it" }} file (not ${copied.rejected.first()})"
            )
            else -> PlatformResult.Failed("Could not read the selected file")
        }
    }

    override fun isTemporaryCopy(path: String): Boolean = isPickedCopy(copiesDir(), path)

    private fun copiesDir() = File(context.cacheDir, PICKED_COPIES_DIR)

    /** Override this in the activity: launch the system file picker with an `ActivityResultLauncher`. */
    var launchPickIntent: (title: String, extensions: Set<String>, multiple: Boolean) -> Unit = { _, _, _ ->
        pending.getAndSet(null)?.invoke(emptyList()) // fallback: cancel immediately
    }

    /**
     * The extension the copy gets: the file name's own when wanted, else by the provider's MIME type
     * ([MediaTypes] first, then the phone's `MimeTypeMap`), so a provider that gives no file name still works and an
     * older `.m4a` that a provider calls `video/mp4` is taken as a song; null = not one of [extensions].
     */
    private fun extensionFor(uri: Uri, cr: ContentResolver, extensions: Set<String>): String? {
        val name = displayName(uri, cr).orEmpty()
        val own = name.substringAfterLast('.', "")
        val mime = try { cr.getType(uri) } catch (e: Exception) { null }
        return MediaTypes.pickedExtension(own, mime, extensions)
            ?: mime?.let { MimeTypeMap.getSingleton().getExtensionFromMimeType(it) }
                ?.let { MediaTypes.pickedExtension(it, null, extensions) }
    }

    private fun displayName(uri: Uri, cr: ContentResolver): String? = try {
        cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    } catch (e: Exception) {
        null
    }

    /** How a rejected file is named in the message: its name, else its type. */
    private fun shownName(uri: Uri, cr: ContentResolver): String =
        displayName(uri, cr)?.takeIf { it.isNotBlank() }
            ?: (try { cr.getType(uri) } catch (e: Exception) { null })
            ?: "this file"
}
