package io.github.alalkipgen.autoflow.platform.link

import io.github.alalkipgen.autoflow.core.link.LinkFailure
import io.github.alalkipgen.autoflow.core.link.LinkFetch
import io.github.alalkipgen.autoflow.core.link.LinkFile
import io.github.alalkipgen.autoflow.core.link.LinkFiles
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Link import's downloads (docs/specs/link-import.md, Downloads): every request asks for a range of at most
 * [RANGE_BYTES] (YouTube's media hosts need it; the same rule everywhere), into `<to>.part`, which a later try goes on
 * from; each request is tried [TRIES] times with a growing pause. HTTP 403 or 410 is [LinkFetch.Expired] (the signed
 * link ran out: one fresh lookup), a full disk [LinkFailure.NO_SPACE]. A redirect to another site goes on without the
 * cookie and the sign-in. An answer whose range does not fit restarts the file once, then fails.
 */
class RangedDownloader(
    private val connect: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection },
    private val pauseMs: (Int) -> Long = { attempt -> 1_000L shl attempt },
) : LinkFiles {
    override suspend fun download(file: LinkFile, to: String, progress: (Long) -> Unit): LinkFetch = withContext(Dispatchers.IO) {
        val dest = File(to)
        val part = File(to + PART)
        val job = coroutineContext[kotlinx.coroutines.Job]
        val alive = { job?.isActive != false }
        try {
            dest.parentFile?.mkdirs()
            var total = file.bytes
            if (total != null && part.length() > total) part.delete()
            var have = if (part.isFile) part.length() else 0L
            progress(have)
            var restarts = 0
            while (total == null || have < total) {
                ensureActive()
                val end = have + RANGE_BYTES - 1
                val got = range(file, part, alive, have, total?.let { minOf(end, it - 1) } ?: end)
                    ?: return@withContext LinkFetch.Failed(LinkFailure.NETWORK, "no answer")
                when (got) {
                    is Range.Expired -> return@withContext LinkFetch.Expired
                    is Range.Refused -> return@withContext LinkFetch.Failed(LinkFailure.NETWORK, "HTTP ${got.code}")
                    is Range.Restart -> { // the server ignored the range: start again from zero, where it sends the whole file
                        if (++restarts > 1) return@withContext LinkFetch.Failed(LinkFailure.NETWORK, "range not honoured")
                        part.delete(); have = 0L; progress(0); continue
                    }
                    is Range.Wrote -> {
                        // The host's own total wins over the size the site stated (Facebook's is sometimes off).
                        got.total?.let { total = it }
                        have = part.length()
                        progress(have)
                        if (got.whole || got.bytes == 0L || (total == null && got.bytes < RANGE_BYTES)) break
                    }
                }
            }
            if (total != null && part.length() != total) return@withContext LinkFetch.Failed(LinkFailure.NETWORK, "size ${part.length()} of $total")
            if (part.length() == 0L) return@withContext LinkFetch.Failed(LinkFailure.NETWORK, "empty file")
            try {
                Files.move(part.toPath(), dest.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
                Files.move(part.toPath(), dest.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
            LinkFetch.Done
        } catch (e: IOException) {
            val full = (e.message ?: "").let { "ENOSPC" in it || "No space" in it || "not enough space" in it.lowercase() }
            LinkFetch.Failed(if (full) LinkFailure.NO_SPACE else LinkFailure.NETWORK, e.javaClass.simpleName)
        }
    }

    override fun clear(to: String) {
        File(to).delete()
        File(to + PART).delete()
    }

    private sealed interface Range {
        /** [bytes] were added to the part; [whole] when the server sent the whole file at once. */
        class Wrote(val total: Long?, val bytes: Long, val whole: Boolean = false) : Range
        data object Restart : Range
        data object Expired : Range
        class Refused(val code: Int) : Range
    }

    /** Bytes [from]..[to] of [file] onto [part], tried [TRIES] times; null when every try failed on the network. */
    private suspend fun range(file: LinkFile, part: File, alive: () -> Boolean, from: Long, to: Long): Range? {
        for (attempt in 0 until TRIES) {
            try {
                val r = once(file, part, alive, from, to)
                if (r !is Range.Refused || r.code !in RETRY_CODES) return r
                if (attempt == TRIES - 1) return r
            } catch (e: IOException) {
                if (attempt == TRIES - 1) throw e
                // A broken range leaves bytes past [from]: cut them, so the next try writes the range again.
                if (part.isFile && part.length() > from) java.io.RandomAccessFile(part, "rw").use { it.setLength(from) }
            }
            delay(pauseMs(attempt))
        }
        return null
    }

    private fun once(file: LinkFile, part: File, alive: () -> Boolean, from: Long, to: Long): Range {
        var url = UrlExtractorHttp.secure(file.url) ?: return Range.Refused(0)
        val site = url.host
        repeat(UrlExtractorHttp.MAX_REDIRECTS + 1) {
            val c = connect(url)
            try {
                c.instanceFollowRedirects = false
                c.useCaches = false
                c.connectTimeout = 20_000
                c.readTimeout = 30_000
                with(UrlExtractorHttp) { c.setHeaders(hopHeaders(file.headers, sameSite(site, url.host))) }
                if (c.getRequestProperty("User-Agent") == null) c.setRequestProperty("User-Agent", UrlExtractorHttp.USER_AGENT)
                c.setRequestProperty("Range", "bytes=$from-$to")
                c.setRequestProperty("Accept-Encoding", "identity")
                val code = c.responseCode
                when {
                    code in setOf(301, 302, 303, 307, 308) -> {
                        val next = c.getHeaderField("Location")?.let { runCatching { UrlExtractorHttp.secure(url.toURI().resolve(it.trim()).toString()) }.getOrNull() }
                            ?: return Range.Refused(code)
                        url = next
                    }
                    code == 403 || code == 410 -> return Range.Expired
                    code == 206 -> {
                        val range = contentRange(c.getHeaderField("Content-Range"))
                        // Without a matching range the bytes cannot be placed; from zero there is nothing to restart.
                        if (range?.start != from) return if (from == 0L) Range.Refused(code) else Range.Restart
                        return Range.Wrote(range.total, append(c, part, alive, append = true))
                    }
                    code == 200 -> {
                        if (from != 0L) return Range.Restart
                        val n = append(c, part, alive, append = false)
                        return Range.Wrote(c.contentLengthLong.takeIf { it >= 0 } ?: n, n, whole = true)
                    }
                    code == 416 -> {
                        // Past the end: complete only when bytes were saved and the host's size is what was saved.
                        if (from == 0L) return Range.Refused(code)
                        val size = UrlExtractorHttp.total(c.getHeaderField("Content-Range"))
                        return if (size == null || size == from) Range.Wrote(from, 0) else Range.Restart
                    }
                    else -> return Range.Refused(code)
                }
            } finally {
                c.disconnect()
            }
        }
        return Range.Refused(310)
    }

    private class ContentRange(val start: Long, val total: Long?)

    /** `bytes <start>-<end>/<total or *>`; null for a missing or broken header. */
    private fun contentRange(header: String?): ContentRange? {
        val (from, to, size) = CONTENT_RANGE.matchEntire(header?.trim() ?: return null)?.destructured ?: return null
        val start = from.toLongOrNull() ?: return null
        val end = to.toLongOrNull()?.takeIf { it >= start } ?: return null
        if (size == "*") return ContentRange(start, null)
        val total = size.toLongOrNull()?.takeIf { it > end } ?: return null
        return ContentRange(start, total)
    }

    /** The answer's body onto [part]; the bytes written. */
    private fun append(c: HttpURLConnection, part: File, alive: () -> Boolean, append: Boolean): Long {
        var n = 0L
        c.inputStream.use { input ->
            FileOutputStream(part, append).use { out ->
                val buf = ByteArray(256 * 1024)
                while (true) {
                    if (!alive()) throw kotlinx.coroutines.CancellationException("download cancelled")
                    val r = input.read(buf)
                    if (r < 0) break
                    out.write(buf, 0, r)
                    n += r
                }
                out.fd.sync()
            }
        }
        return n
    }

    companion object {
        const val PART = ".part"
        const val RANGE_BYTES = 10L * 1024 * 1024
        const val TRIES = 3
        private val RETRY_CODES = setOf(0, 408, 429, 500, 502, 503, 504)
        private val CONTENT_RANGE = Regex("""bytes\s+(\d+)-(\d+)\s*/\s*(\d+|\*)""", RegexOption.IGNORE_CASE)
    }
}
