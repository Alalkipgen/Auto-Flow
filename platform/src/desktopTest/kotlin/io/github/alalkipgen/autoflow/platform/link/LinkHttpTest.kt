package io.github.alalkipgen.autoflow.platform.link

import com.alal.yft.extractor.api.ExtractorHttpResult
import com.alal.yft.extractor.api.ExtractorProbeResult
import com.alal.yft.extractor.api.SiteExtractionFailure
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import io.github.alalkipgen.autoflow.core.link.LinkFetch
import io.github.alalkipgen.autoflow.core.link.LinkFile
import java.io.File
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.URL
import java.nio.file.Files
import java.util.Collections
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/**
 * Link import's HTTP on a local server (docs/specs/link-import.md, Checks): every `https` link is sent to the server,
 * keeping its host in a header, so the same-site cookie rule can be seen.
 */
class LinkHttpTest {
    private val body = Random(7).nextBytes((RangedDownloader.RANGE_BYTES * 2 + 12_345).toInt())
    private val seen = Collections.synchronizedList(mutableListOf<Map<String, String?>>())
    private val dir = Files.createTempDirectory("linkhttp").toFile()
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { ex -> answer(ex) }
        start()
    }

    @AfterTest
    fun stop() {
        server.stop(0)
        dir.deleteRecursively()
    }

    private val connect: (URL) -> HttpURLConnection = { url ->
        (URL("http://127.0.0.1:${server.address.port}${url.file}").openConnection() as HttpURLConnection).apply {
            setRequestProperty("X-Host", url.host)
        }
    }

    private fun answer(ex: HttpExchange) {
        val h = ex.requestHeaders
        seen += mapOf(
            "path" to ex.requestURI.path, "host" to h.getFirst("X-Host"), "range" to h.getFirst("Range"), "cookie" to h.getFirst("Cookie"),
            "authorization" to h.getFirst("Authorization"),
        )
        when (ex.requestURI.path) {
            "/video.mp4", "/bare416-resume" -> {
                val range = h.getFirst("Range")?.removePrefix("bytes=")?.split('-')
                val from = range?.get(0)?.toInt() ?: 0
                if (from == 1_000 && ex.requestURI.path == "/bare416-resume") { ex.sendResponseHeaders(416, -1); ex.close(); return }
                val to = minOf(range?.get(1)?.toInt() ?: (body.size - 1), body.size - 1)
                ex.responseHeaders.add("Content-Range", "bytes $from-$to/${body.size}")
                ex.sendResponseHeaders(206, (to - from + 1).toLong())
                ex.responseBody.use { it.write(body, from, to - from + 1) }
            }
            "/moved" -> {
                ex.responseHeaders.add("Location", "https://cdn.othersite.net/video.mp4")
                ex.sendResponseHeaders(302, -1)
                ex.close()
            }
            "/gone" -> { ex.sendResponseHeaders(403, -1); ex.close() }
            "/unplaced" -> {
                ex.sendResponseHeaders(206, 10)
                ex.responseBody.use { it.write(body, 0, 10) }
            }
            "/ignores" -> {
                if (h.getFirst("Range")?.startsWith("bytes=0-") == true) {
                    val n = RangedDownloader.RANGE_BYTES.toInt()
                    ex.responseHeaders.add("Content-Range", "bytes 0-${n - 1}/${body.size}")
                    ex.sendResponseHeaders(206, n.toLong())
                    ex.responseBody.use { it.write(body, 0, n) }
                } else {
                    ex.sendResponseHeaders(200, body.size.toLong())
                    runCatching { ex.responseBody.use { it.write(body) } }
                }
            }
            "/empty" -> { ex.sendResponseHeaders(200, -1); ex.close() }
            "/bare416" -> { ex.sendResponseHeaders(416, -1); ex.close() } // no Content-Range
            "/past" -> {
                ex.responseHeaders.add("Content-Range", "bytes */1000")
                ex.sendResponseHeaders(416, -1)
                ex.close()
            }
            "/tolocal" -> {
                ex.responseHeaders.add("Location", "https://192.168.1.1/video.mp4")
                ex.sendResponseHeaders(302, -1)
                ex.close()
            }
            "/page" -> {
                ex.responseHeaders.add("Set-Cookie", "tt_chain_token=abc; Path=/; Domain=.tiktok.com")
                val text = "hello".toByteArray()
                ex.sendResponseHeaders(200, text.size.toLong())
                ex.responseBody.use { it.write(text) }
            }
            else -> { ex.sendResponseHeaders(404, -1); ex.close() }
        }
    }

    private fun downloader() = RangedDownloader(connect, pauseMs = { 0L })

    @Test
    fun downloadsInRangesOfAtMostTenMiB() = runBlocking {
        val to = File(dir, "a.mp4").path
        val got = downloader().download(LinkFile("https://media.example.com/video.mp4", bytes = body.size.toLong()), to) {}
        assertIs<LinkFetch.Done>(got)
        assertContentEquals(body, File(to).readBytes())
        assertFalse(File(to + RangedDownloader.PART).exists())
        val ranges = seen.mapNotNull { it["range"] }
        assertEquals(3, ranges.size)
        ranges.forEach { r ->
            val (a, b) = r.removePrefix("bytes=").split('-').map { it.toLong() }
            assertTrue(b - a + 1 <= RangedDownloader.RANGE_BYTES, r)
        }
    }

    @Test
    fun goesOnFromTheSavedPart() = runBlocking {
        val to = File(dir, "b.mp4").path
        File(to + RangedDownloader.PART).writeBytes(body.copyOf(1_000_000))
        val got = downloader().download(LinkFile("https://media.example.com/video.mp4", bytes = body.size.toLong()), to) {}
        assertIs<LinkFetch.Done>(got)
        assertContentEquals(body, File(to).readBytes())
        assertEquals("bytes=1000000-${1_000_000 + RangedDownloader.RANGE_BYTES - 1}", seen.first()["range"])
    }

    @Test
    fun theHostsTotalWinsOverTheStatedSize() = runBlocking {
        for ((name, stated) in listOf("short.mp4" to body.size - 1_320L, "long.mp4" to body.size + 1_320L)) {
            val to = File(dir, name).path
            assertIs<LinkFetch.Done>(downloader().download(LinkFile("https://media.example.com/video.mp4", bytes = stated), to) {})
            assertContentEquals(body, File(to).readBytes())
        }
    }

    @Test
    fun anExpiredLinkAsksForAFreshLookupAndClearDeletesEverything() = runBlocking {
        val to = File(dir, "c.mp4").path
        assertIs<LinkFetch.Expired>(downloader().download(LinkFile("https://media.example.com/gone"), to) {})
        File(to).writeText("x")
        File(to + RangedDownloader.PART).writeText("x")
        downloader().clear(to)
        assertFalse(File(to).exists())
        assertFalse(File(to + RangedDownloader.PART).exists())
    }

    @Test
    fun theCookieStaysWithItsOwnSite() = runBlocking {
        val to = File(dir, "d.mp4").path
        val file = LinkFile("https://www.tiktok.com/moved", headers = mapOf("Cookie" to "tt_chain_token=abc"), bytes = body.size.toLong())
        assertIs<LinkFetch.Done>(downloader().download(file, to) {})
        assertEquals("tt_chain_token=abc", seen.first { it["path"] == "/moved" }["cookie"])
        assertTrue(seen.filter { it["path"] == "/video.mp4" }.all { it["cookie"] == null })
        assertTrue(seen.filter { it["path"] == "/video.mp4" }.all { it["host"] == "cdn.othersite.net" })
    }

    @Test
    fun pageAnswersCarryTheirCookiesAndHttpIsRefused() = runBlocking {
        val http = UrlExtractorHttp(connect, retryDelaysMs = emptyList())
        val page = http.get("https://www.tiktok.com/page", emptyMap(), 1_000)
        assertIs<ExtractorHttpResult.Success>(page)
        assertEquals("hello", page.body)
        assertEquals(listOf("tt_chain_token"), page.cookies.map { it.name })
        assertIs<ExtractorHttpResult.Failure>(http.get("http://www.tiktok.com/page", emptyMap(), 1_000))
        assertNull(UrlExtractorHttp.secure("https://user@www.tiktok.com/page"))
    }

    @Test
    fun theSignInStaysWithItsOwnSiteAndUnsafeHeadersAreLeftOut() = runBlocking {
        val headers = mapOf("Cookie" to "a=1", "authorization " to "Bearer t", "X-Broken" to "a\r\nb")
        val file = LinkFile("https://www.example.com/moved", headers = headers, bytes = body.size.toLong())
        assertIs<LinkFetch.Done>(downloader().download(file, File(dir, "e.mp4").path) {})
        assertEquals("Bearer t", seen.first { it["path"] == "/moved" }["authorization"])
        assertTrue(seen.filter { it["path"] == "/video.mp4" }.all { it["authorization"] == null && it["cookie"] == null })

        seen.clear()
        val http = UrlExtractorHttp(connect, retryDelaysMs = emptyList())
        http.probe("https://www.example.com/moved", headers, 5_000)
        assertTrue(seen.filter { it["path"] == "/video.mp4" }.all { it["authorization"] == null && it["cookie"] == null })
    }

    @Test
    fun sitesUnderATwoPartSuffixAreNotOneSite() {
        assertTrue(UrlExtractorHttp.sameSite("m.facebook.com", "www.facebook.com"))
        assertTrue(UrlExtractorHttp.sameSite("video.bbc.co.uk", "www.bbc.co.uk"))
        assertTrue(UrlExtractorHttp.sameSite("t.co", "a.t.co"))
        assertFalse(UrlExtractorHttp.sameSite("bbc.co.uk", "evil.co.uk"))
        assertFalse(UrlExtractorHttp.sameSite("a.example.com.au", "other.com.au"))
        assertFalse(UrlExtractorHttp.sameSite("93.184.216.34", "1.2.216.34"))
        assertTrue(UrlExtractorHttp.sameSite("93.184.216.34", "93.184.216.34"))
    }

    @Test
    fun aPartAnswerWithoutItsRangeIsRefused() = runBlocking {
        val to = File(dir, "f.mp4").path
        val got = downloader().download(LinkFile("https://media.example.com/unplaced", bytes = 1_000), to) {}
        assertIs<LinkFetch.Failed>(got)
        assertEquals(1, seen.size)
        assertFalse(File(to).exists())
    }

    @Test
    fun aHostThatKeepsIgnoringTheRangeFailsAfterOneRestart() = runBlocking {
        val got = downloader().download(LinkFile("https://media.example.com/ignores", bytes = body.size.toLong()), File(dir, "g.mp4").path) {}
        assertIs<LinkFetch.Failed>(got)
        assertEquals(4, seen.size)
    }

    @Test
    fun pastTheEndIsDoneOnlyWhenTheSavedBytesAreTheWholeFile() = runBlocking {
        val empty = File(dir, "h.mp4").path
        assertIs<LinkFetch.Failed>(downloader().download(LinkFile("https://media.example.com/past"), empty) {})
        assertFalse(File(empty).exists())
        val whole = File(dir, "i.mp4").path
        File(whole + RangedDownloader.PART).writeBytes(body.copyOf(1_000))
        assertIs<LinkFetch.Done>(downloader().download(LinkFile("https://media.example.com/past"), whole) {})
        assertContentEquals(body.copyOf(1_000), File(whole).readBytes())

        val short = File(dir, "k.mp4").path
        File(short + RangedDownloader.PART).writeBytes(body.copyOf(500))
        assertIs<LinkFetch.Failed>(downloader().download(LinkFile("https://media.example.com/past"), short) {})
        assertFalse(File(short).exists())
    }

    @Test
    fun aResumePastTheEndWithoutASizeStartsAgainFromZero() = runBlocking {
        // No size on the 416 proves nothing about the part: it is not kept as the whole file.
        val stuck = File(dir, "m.mp4").path
        File(stuck + RangedDownloader.PART).writeBytes(body.copyOf(1_000))
        assertIs<LinkFetch.Failed>(downloader().download(LinkFile("https://media.example.com/bare416"), stuck) {})
        assertFalse(File(stuck).exists())
        assertEquals(listOf("1000", "0"), seen.map { it["range"]!!.removePrefix("bytes=").substringBefore('-') })

        val to = File(dir, "n.mp4").path
        File(to + RangedDownloader.PART).writeBytes(body.copyOf(1_000))
        assertIs<LinkFetch.Done>(downloader().download(LinkFile("https://media.example.com/bare416-resume"), to) {})
        assertContentEquals(body, File(to).readBytes())
    }

    @Test
    fun anEmptyAnswerIsNotADoneFile() = runBlocking {
        val to = File(dir, "l.mp4").path
        assertIs<LinkFetch.Failed>(downloader().download(LinkFile("https://media.example.com/empty"), to) {})
        assertFalse(File(to).exists())
    }

    @Test
    fun thisComputerAndItsNetworkAreRefused() = runBlocking {
        val local = listOf(
            "localhost", "app.localhost", "printer.local", "db.internal", "router.home.arpa", "localhost.",
            "127.0.0.1", "127.1.2.3", "0.0.0.0", "10.0.0.8", "172.16.0.1", "172.31.255.255", "192.168.1.1",
            "169.254.169.254", "100.64.0.1", "224.0.0.1", "[::1]", "[::]", "[fe80::1]", "[fd00::1]", "[::ffff:127.0.0.1]",
        )
        for (host in local) assertNull(UrlExtractorHttp.secure("https://$host/a.mp4"), host)
        for (host in listOf("example.com", "93.184.216.34", "172.32.0.1", "[2606:4700::1111]", "localhost.example.com")) {
            assertNotNull(UrlExtractorHttp.secure("https://$host/a.mp4"), host)
        }
        assertNull(UrlExtractorHttp.secure("https://example.com:99999/a.mp4"))

        val http = UrlExtractorHttp(connect, retryDelaysMs = emptyList())
        for (url in listOf("https://media.example.com/tolocal", "https://host:99999/a.mp4")) {
            val refused = assertIs<ExtractorProbeResult.Refused>(http.probe(url, emptyMap(), 5_000), url)
            assertEquals(SiteExtractionFailure.UNSUPPORTED_URL, refused.reason, url)
        }
        assertIs<LinkFetch.Failed>(downloader().download(LinkFile("https://media.example.com/tolocal"), File(dir, "j.mp4").path) {})
        assertTrue(seen.none { it["host"] == "192.168.1.1" })
    }
}
