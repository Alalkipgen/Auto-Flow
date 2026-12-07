package io.github.alalkipgen.autoflow.platform

import io.github.alalkipgen.autoflow.core.ondevice.ModelFetch
import io.github.alalkipgen.autoflow.core.ondevice.ModelFiles
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModelStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/**
 * [ModelFiles] on java.net and java.nio, the same on Android, Windows and Linux: a plain GET (redirects
 * followed — GitHub release files live on a CDN), the bytes appended to `<file>.part` (a `Range` request goes on from a
 * part kept by an earlier try), the SHA-256 of the whole file checked, then an atomic rename. A wrong size or hash
 * deletes the part, and so does a server that refuses the `Range` (HTTP 416): the next try starts clean. Only https;
 * no key, no cookie, no header beyond a User-Agent.
 */
class JvmModelFiles(private val connect: (String) -> HttpURLConnection = ::open) : ModelFiles {
    override suspend fun download(url: String, to: String, bytes: Long, sha256: String, progress: (Long) -> Unit): ModelFetch =
        withContext(Dispatchers.IO) {
            val dest = File(to)
            val part = File(to + OnDeviceModelStore.PART)
            try {
                dest.parentFile?.mkdirs()
                if (part.length() > bytes) part.delete()
                val digest = MessageDigest.getInstance("SHA-256")
                if (part.isFile) part.inputStream().use { input -> copy(input.buffered(), null, digest) { } }
                var have = if (part.isFile) part.length() else 0L
                if (have < bytes) {
                    val c = connect(url)
                    try {
                        if (have > 0) c.setRequestProperty("Range", "bytes=$have-")
                        val code = c.responseCode
                        if (code == 200 && have > 0) { // the server ignored the range: start again
                            part.delete(); digest.reset(); have = 0L
                        } else if (code != 200 && code != 206) {
                            // The server refuses to go on from the part (its file changed): the next try starts from zero.
                            if (code == HTTP_RANGE_NOT_SATISFIABLE) part.delete()
                            return@withContext ModelFetch.Failed("HTTP $code")
                        }
                        c.inputStream.use { input ->
                            FileOutputStream(part, have > 0).use { out ->
                                copy(input, out, digest) { n -> have += n; ensureActive(); progress(have) }
                                out.fd.sync()
                            }
                        }
                    } finally {
                        c.disconnect()
                    }
                }
                val got = digest.digest().joinToString("") { "%02x".format(it) }
                if (part.length() != bytes || !got.equals(sha256, ignoreCase = true)) {
                    part.delete()
                    return@withContext ModelFetch.WrongFile(sha256.lowercase(), got)
                }
                try {
                    Files.move(part.toPath(), dest.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
                } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
                    // Some file systems (a FAT card, some network folders) cannot rename atomically; the mark written
                    // after this move still makes a half-moved file "not ready".
                    Files.move(part.toPath(), dest.toPath(), StandardCopyOption.REPLACE_EXISTING)
                }
                ModelFetch.Done
            } catch (e: IOException) {
                ModelFetch.Failed(e.message ?: e::class.simpleName.orEmpty())
            } catch (e: IllegalArgumentException) { // not an https link
                ModelFetch.Failed(e.message.orEmpty())
            }
        }

    override fun deleteDir(dir: String): Boolean {
        val f = File(dir)
        return !f.exists() || f.deleteRecursively()
    }

    private inline fun copy(input: java.io.InputStream, out: java.io.OutputStream?, digest: MessageDigest, each: (Int) -> Unit) {
        val buf = ByteArray(BUFFER)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            digest.update(buf, 0, n)
            out?.write(buf, 0, n)
            each(n)
        }
    }

    companion object {
        private const val BUFFER = 256 * 1024
        private const val HTTP_RANGE_NOT_SATISFIABLE = 416

        private fun open(url: String): HttpURLConnection {
            require(url.startsWith("https://")) { "Only https model links" }
            return (URI(url).toURL().openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = 20_000
                readTimeout = 60_000
                setRequestProperty("User-Agent", "AutoFlow")
            }
        }
    }
}
