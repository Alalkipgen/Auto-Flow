package io.github.alalkipgen.autoflow.platform.link

import com.alal.yft.extractor.api.ExtractorHttpResult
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
        seen += mapOf("path" to ex.requestURI.path, "host" to h.getFirst("X-Host"), "range" to h.getFirst("Range"), "cookie" to h.getFirst("Cookie"))
        when (ex.requestURI.path) {
            "/video.mp4" -> {
                val range = h.getFirst("Range")?.removePrefix("bytes=")?.split('-')
                val from = range?.get(0)?.toInt() ?: 0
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
}
