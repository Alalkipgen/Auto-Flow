package io.github.alalkipgen.autoflow.platform

import java.io.File
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Copies picked files (an Android content URI cannot be read as a path) into a cache folder as plain files. The copy
 * runs on the IO dispatcher, never on the caller's (often the main) thread, so a large movie does not freeze the app;
 * a cancel stops it between chunks and leaves no part file behind.
 */
internal object PickedCopies {
    /** One picked file: its extension (null = not a wanted type), its name for the message, and how to open it. */
    class Item(val extension: () -> String?, val name: () -> String, val open: () -> InputStream?)

    /** [paths] are the copies in pick order; [rejected] names the files of a type that was not wanted. */
    data class Copied(val paths: List<String>, val rejected: List<String>)

    private const val CHUNK = 1 shl 20

    suspend fun copyAll(items: List<Item>, dir: File): Copied = withContext(Dispatchers.IO) {
        val paths = mutableListOf<String>()
        val rejected = mutableListOf<String>()
        dir.mkdirs()
        for (item in items) {
            ensureActive()
            val ext = item.extension()
            if (ext == null) {
                rejected += item.name()
                continue
            }
            val tmp = File(dir, "${System.nanoTime()}.$ext")
            try {
                item.open()?.use { input -> tmp.outputStream().use { out -> copy(input, out) } }
                if (tmp.isFile) paths += tmp.path
            } catch (e: CancellationException) {
                tmp.delete()
                throw e
            } catch (e: Exception) {
                tmp.delete()
            }
        }
        Copied(paths, rejected)
    }

    /** Like `InputStream.copyTo`, but a cancel is noticed after every chunk. */
    suspend fun copy(input: InputStream, out: OutputStream) {
        val buffer = ByteArray(64 * 1024)
        var sinceCheck = 0
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            out.write(buffer, 0, n)
            sinceCheck += n
            if (sinceCheck >= CHUNK) { sinceCheck = 0; currentCoroutineContext().ensureActive() }
        }
    }
}
