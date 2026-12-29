package io.github.alalkipgen.autoflow.platform.link

import com.alal.yft.extractor.api.ExtractorHttpClient
import com.alal.yft.extractor.api.ExtractorHttpResult
import com.alal.yft.extractor.api.ExtractorProbeResult
import com.alal.yft.extractor.api.ResponseCookie
import com.alal.yft.extractor.api.SiteExtractionFailure
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI
import java.net.URL
import java.util.Locale
import java.util.zip.GZIPInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * YFT's [ExtractorHttpClient] for Link import on the platform's own `HttpURLConnection` (Android and desktop alike):
 * `https` to public hosts only ([secure]), redirects followed by hand (at most [MAX_REDIRECTS], each hop checked the same), a body over its cap fails
 * instead of being cut, and no cookie jar — a lookup never sends a cookie it was not given. The cookies its own
 * responses set come back in [ExtractorHttpResult.Success.cookies], in memory, for the adapter to send only to that
 * site's media host (TikTok's `tt_chain_token`). Nothing is stored and no request carries the user's session.
 */
class UrlExtractorHttp(
    private val connect: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection },
    private val retryDelaysMs: List<Long> = listOf(1_000, 3_000),
) : ExtractorHttpClient {

    override suspend fun get(url: String, headers: Map<String, String>, maxBodyBytes: Long): ExtractorHttpResult =
        request(url, headers, maxBodyBytes, null)

    override suspend fun postJson(url: String, body: String, headers: Map<String, String>, maxBodyBytes: Long): ExtractorHttpResult =
        request(url, headers, maxBodyBytes, body)

    /** One byte of the file (no retry): whether it opens and, from `Content-Range`, its exact size. */
    override suspend fun probe(url: String, headers: Map<String, String>, timeoutMillis: Long): ExtractorProbeResult =
        withContext(Dispatchers.IO) {
            try {
                var current = secure(url) ?: return@withContext ExtractorProbeResult.Refused(SiteExtractionFailure.UNSUPPORTED_URL)
                val timeout = timeoutMillis.coerceIn(1, Int.MAX_VALUE.toLong()).toInt()
                val site = current.host
                repeat(MAX_REDIRECTS + 1) {
                    ensureActive()
                    val hop = hopHeaders(headers, sameSite(site, current.host))
                    val c = open(current, hop + mapOf("Range" to "bytes=0-0", "Accept-Encoding" to "identity"), timeout)
                    try {
                        val code = c.responseCode
                        when {
                            code in REDIRECTS -> current = next(current, c) ?: return@withContext ExtractorProbeResult.Refused(SiteExtractionFailure.UNSUPPORTED_URL, code)
                            code == 206 -> return@withContext ExtractorProbeResult.Answered(code, total(c.getHeaderField("Content-Range")))
                            code in 200..299 -> return@withContext ExtractorProbeResult.Answered(code, c.contentLengthLong.takeIf { it >= 0 })
                            else -> return@withContext ExtractorProbeResult.Refused(failure(code), code)
                        }
                    } finally {
                        c.disconnect()
                    }
                }
                ExtractorProbeResult.Refused(SiteExtractionFailure.HTTP_STATUS)
            } catch (e: IOException) {
                ExtractorProbeResult.Refused(SiteExtractionFailure.NETWORK, error = e.javaClass.simpleName.ifEmpty { "IOException" })
            } catch (e: IllegalArgumentException) {
                ExtractorProbeResult.Refused(SiteExtractionFailure.MALFORMED_RESPONSE, error = e.javaClass.simpleName)
            }
        }

    /** Network trouble and HTTP 502/503/504 are tried again, twice at most. */
    private suspend fun request(url: String, headers: Map<String, String>, maxBodyBytes: Long, json: String?): ExtractorHttpResult =
        withContext(Dispatchers.IO) {
            var attempt = 0
            var result: ExtractorHttpResult
            while (true) {
                ensureActive()
                result = try {
                    fetch(url, headers, maxBodyBytes, json)
                } catch (e: IOException) {
                    ExtractorHttpResult.Failure(SiteExtractionFailure.NETWORK, details = listOf("error: ${e.javaClass.simpleName}"))
                } catch (e: IllegalArgumentException) {
                    ExtractorHttpResult.Failure(SiteExtractionFailure.MALFORMED_RESPONSE, details = listOf("error: ${e.javaClass.simpleName}"))
                }
                val again = result is ExtractorHttpResult.Failure &&
                    (result.reason == SiteExtractionFailure.NETWORK || result.statusCode in setOf(502, 503, 504))
                if (!again || attempt >= retryDelaysMs.size) break
                delay(retryDelaysMs[attempt++])
            }
            result
        }

    private fun fetch(url: String, headers: Map<String, String>, maxBodyBytes: Long, json: String?): ExtractorHttpResult {
        var current = secure(url) ?: return ExtractorHttpResult.Failure(SiteExtractionFailure.UNSUPPORTED_URL)
        var body = json
        val site = current.host.lowercase(Locale.US)
        val cookies = LinkedHashMap<Triple<String, String, String>, ResponseCookie>()
        repeat(MAX_REDIRECTS + 1) {
            val c = open(current, hopHeaders(headers, sameSite(site, current.host)), TIMEOUT_MS)
            try {
                if (body != null) {
                    c.requestMethod = "POST"
                    c.doOutput = true
                    c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    c.outputStream.use { it.write(body!!.toByteArray(Charsets.UTF_8)) }
                }
                val code = c.responseCode
                collect(current, c, cookies)
                when {
                    code in REDIRECTS -> {
                        current = next(current, c) ?: return ExtractorHttpResult.Failure(SiteExtractionFailure.UNSUPPORTED_URL, code)
                        if (code != 307 && code != 308) body = null
                    }
                    code !in 200..299 -> return ExtractorHttpResult.Failure(failure(code), code)
                    else -> {
                        if (c.contentLengthLong > maxBodyBytes && c.contentEncoding == null) {
                            return ExtractorHttpResult.Failure(SiteExtractionFailure.RESPONSE_TOO_LARGE, code)
                        }
                        val raw = c.inputStream.use { input ->
                            val stream = if (c.contentEncoding.equals("gzip", ignoreCase = true)) GZIPInputStream(input) else input
                            bounded(stream, maxBodyBytes)
                        } ?: return ExtractorHttpResult.Failure(SiteExtractionFailure.RESPONSE_TOO_LARGE, code)
                        return ExtractorHttpResult.Success(code, raw.toString(Charsets.UTF_8), current.toString(), c.contentType, cookies.values.toList())
                    }
                }
            } finally {
                c.disconnect()
            }
        }
        return ExtractorHttpResult.Failure(SiteExtractionFailure.HTTP_STATUS, details = listOf("too many redirects"))
    }

    private fun open(url: URL, headers: Map<String, String>, timeoutMs: Int): HttpURLConnection = connect(url).apply {
        instanceFollowRedirects = false
        useCaches = false
        connectTimeout = minOf(timeoutMs, CONNECT_MS)
        readTimeout = timeoutMs
        setHeaders(headers)
        if (getRequestProperty("User-Agent") == null) setRequestProperty("User-Agent", USER_AGENT)
    }

    private fun next(from: URL, c: HttpURLConnection): URL? {
        val location = c.getHeaderField("Location") ?: return null
        return runCatching { secure(from.toURI().resolve(location.trim()).toString()) }.getOrNull()
    }

    companion object {
        const val MAX_REDIRECTS = 5
        private const val TIMEOUT_MS = 30_000
        private const val CONNECT_MS = 20_000
        private const val MAX_COOKIES = 50
        private val REDIRECTS = setOf(301, 302, 303, 307, 308)
        /** A current desktop browser's, for sites that refuse an unnamed client; adapters set their own where it matters. */
        const val USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

        /**
         * [url] as an `https` URL with no user info to a public host; null for anything else. Names and literal
         * addresses of this computer or its local network are refused (a public name that resolves to one is not
         * looked up here).
         */
        fun secure(url: String): URL? = runCatching {
            val uri = URI(url)
            val host = uri.host
            if (!uri.scheme.equals("https", ignoreCase = true) || uri.rawUserInfo != null || host.isNullOrBlank() ||
                uri.port > 65_535 || localHost(host)
            ) null else uri.toURL()
        }.getOrNull()

        private val LOCAL_NAMES = listOf("localhost", "local", "internal", "home.arpa")
        private val IPV4 = Regex("""(0|[1-9]\d{0,2})(\.(0|[1-9]\d{0,2})){3}""")

        private fun localHost(host: String): Boolean {
            val h = host.lowercase(Locale.US).removeSuffix(".")
            if (LOCAL_NAMES.any { h == it || h.endsWith(".$it") }) return true
            if (h.startsWith("[")) {
                // A literal address: nothing is looked up.
                val a = InetAddress.getByName(h.removePrefix("[").removeSuffix("]"))
                val uniqueLocal = a is Inet6Address && a.address[0].toInt() and 0xfe == 0xfc
                return uniqueLocal || if (a is Inet4Address) localIpv4(a.hostAddress!!) else
                    a.isLoopbackAddress || a.isAnyLocalAddress || a.isLinkLocalAddress || a.isSiteLocalAddress || a.isMulticastAddress
            }
            return if (h.all { it.isDigit() || it == '.' }) localIpv4(h) else false
        }

        /** [h] is digits and dots; any form but four plain decimal numbers is refused too. */
        private fun localIpv4(h: String): Boolean {
            if (!IPV4.matches(h)) return true
            val (a, b, c, d) = h.split('.').map { it.toInt() }
            if (a > 255 || b > 255 || c > 255 || d > 255) return true
            return a == 0 || a == 10 || a == 127 || a >= 224 || (a == 100 && b in 64..127) || (a == 169 && b == 254) ||
                (a == 172 && b in 16..31) || (a == 192 && b == 168)
        }

        /** Second-level labels of two-label public suffixes such as `co.uk`, `com.au` and `co.jp`. */
        private val SECOND_LEVEL = setOf("ac", "co", "com", "edu", "gov", "ne", "net", "or", "org")

        /**
         * Same registrable site, roughly: the last two labels match (`m.facebook.com` and `www.facebook.com`), three
         * under a suffix such as `co.uk`. An IP address is only the same as itself.
         */
        internal fun sameSite(a: String, b: String): Boolean {
            fun base(h: String): String {
                val host = h.lowercase(Locale.US).removeSuffix(".")
                if (':' in host || host.all { it.isDigit() || it == '.' }) return host
                val labels = host.split('.')
                val suffix = labels.size > 2 && labels.last().length == 2 && labels[labels.size - 2] in SECOND_LEVEL
                return labels.takeLast(if (suffix) 3 else 2).joinToString(".")
            }
            return base(a) == base(b)
        }

        /** [headers] for one hop: the cookie and the sign-in stay with the first request's site. */
        internal fun hopHeaders(headers: Map<String, String>, sameSite: Boolean): Map<String, String> =
            if (sameSite) headers else headers.filterKeys {
                !it.trim().equals("Cookie", true) && !it.trim().equals("Authorization", true)
            }

        /** Sets the [headers] that are one line of plain text each; the others are left out. */
        internal fun HttpURLConnection.setHeaders(headers: Map<String, String>) = headers.forEach { (k, v) ->
            if (k.isNotBlank() && v.isNotBlank() && safe(k) && safe(v)) setRequestProperty(k.trim(), v.trim())
        }

        private fun safe(text: String) = text.all { it == '\t' || it in ' '..'~' }

        private fun failure(code: Int) = when (code) {
            401, 403, 407 -> SiteExtractionFailure.LOGIN_REQUIRED
            404, 410 -> SiteExtractionFailure.PRIVATE_OR_UNAVAILABLE
            429 -> SiteExtractionFailure.RATE_LIMITED
            451 -> SiteExtractionFailure.GEO_RESTRICTED
            else -> SiteExtractionFailure.HTTP_STATUS
        }

        /** `bytes 0-0/12345` → 12345; an unknown total or a broken header → null. */
        internal fun total(contentRange: String?): Long? = contentRange?.substringAfterLast('/', "")?.trim()?.toLongOrNull()?.takeIf { it >= 0 }

        private fun bounded(input: InputStream, max: Long): ByteArray? {
            val out = ByteArrayOutputStream()
            val buf = ByteArray(64 * 1024)
            var total = 0L
            while (true) {
                val n = input.read(buf)
                if (n < 0) return out.toByteArray()
                total += n
                if (total > max) return null
                out.write(buf, 0, n)
            }
        }

        /**
         * The cookies [url]'s response set, kept as a browser keys them (name, domain, path): a `Domain` must cover the
         * host and have a dot; a deletion or an expired value removes an earlier copy.
         */
        internal fun collect(url: URL, c: HttpURLConnection, into: MutableMap<Triple<String, String, String>, ResponseCookie>) {
            val host = url.host.lowercase(Locale.US).removeSuffix(".")
            val lines = c.headerFields.entries.filter { it.key?.equals("Set-Cookie", ignoreCase = true) == true }.flatMap { it.value }
            for (line in lines) {
                val parts = line.split(';').map { it.trim() }
                val (name, value) = parts.first().let { it.substringBefore('=', "").trim() to it.substringAfter('=', "").trim() }
                if (name.isEmpty() || !safe(name) || !safe(value) || name.length + value.length > 4096) continue
                val attrs = parts.drop(1).associate { it.substringBefore('=').trim().lowercase(Locale.US) to it.substringAfter('=', "").trim() }
                val domainAttr = attrs["domain"]?.lowercase(Locale.US)?.removePrefix(".")?.takeIf { it.isNotEmpty() }
                if (domainAttr != null && (!domainAttr.contains('.') || !(host == domainAttr || host.endsWith(".$domainAttr")))) continue
                val domain = domainAttr ?: host
                val path = attrs["path"]?.takeIf { it.startsWith("/") } ?: "/"
                val key = Triple(name, domain, path)
                val expired = attrs["max-age"]?.toLongOrNull()?.let { it <= 0 } == true || value.isEmpty()
                when {
                    expired -> into.remove(key)
                    key !in into && into.size >= MAX_COOKIES -> Unit
                    else -> into[key] = ResponseCookie(name, value, domain, hostOnly = domainAttr == null, path = path)
                }
            }
        }
    }
}
