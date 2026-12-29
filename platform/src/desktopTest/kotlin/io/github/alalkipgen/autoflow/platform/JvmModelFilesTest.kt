package io.github.alalkipgen.autoflow.platform

import com.sun.net.httpserver.HttpServer
import io.github.alalkipgen.autoflow.core.ondevice.ModelFetch
import java.io.File
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.URI
import java.nio.file.Files
import java.security.MessageDigest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/** A local server stands in for the GitHub release; the real `open` only allows https. */
class JvmModelFilesTest {
    private val body = ByteArray(300_000) { (it % 251).toByte() }
    private val sha = MessageDigest.getInstance("SHA-256").digest(body).joinToString("") { "%02x".format(it) }
    private val ranges = mutableListOf<String?>()
    private var honourRange = true
    /** The server's file changed: it refuses every `Range` with 416, as a CDN does. */
    private var refuseRange = false
    /** The `Content-Range` sent with a 206; null sends none. */
    private var contentRange: (Int) -> String? = { from -> "bytes $from-${body.size - 1}/${body.size}" }
    /** When set, the answer is sent without a length and ends cleanly after this many bytes of the file. */
    private var stopAfter: Int? = null
    /** The size of the file the server holds. */
    private var served = body.size
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/m") { ex ->
            val range = ex.requestHeaders.getFirst("Range")
            synchronized(ranges) { ranges += range }
            if (range != null && refuseRange) { ex.sendResponseHeaders(416, -1); ex.close(); return@createContext }
            val from = range?.takeIf { honourRange }?.removePrefix("bytes=")?.removeSuffix("-")?.toInt() ?: 0
            if (from > 0) contentRange(from)?.let { ex.responseHeaders.add("Content-Range", it) }
            val length = (stopAfter ?: served) - from
            ex.sendResponseHeaders(if (from > 0) 206 else 200, if (stopAfter != null) 0L else length.toLong())
            ex.responseBody.use { it.write(body, from, length) }
        }
        createContext("/gone") { ex -> ex.sendResponseHeaders(404, -1); ex.close() }
        start()
    }
    private val base = "http://127.0.0.1:${server.address.port}"
    private val dir = Files.createTempDirectory("models").toFile()
    private val files = JvmModelFiles { url -> URI(url).toURL().openConnection() as HttpURLConnection }

    @AfterTest
    fun stop() { server.stop(0); dir.deleteRecursively() }

    private fun fetch(path: String, to: File, hash: String = sha) = runBlocking { files.download("$base$path", to.path, body.size.toLong(), hash) { } }

    @Test
    fun downloadsChecksAndRenames() {
        val to = File(dir, "a/model.onnx")
        var last = 0L
        assertEquals(ModelFetch.Done, runBlocking { files.download("$base/m", to.path, body.size.toLong(), sha.uppercase()) { last = it } })
        assertTrue(body.contentEquals(to.readBytes()))
        assertFalse(File(to.path + ".part").exists())
        assertEquals(body.size.toLong(), last)
    }

    @Test
    fun aKeptPartGoesOnWithARange() {
        val to = File(dir, "model.onnx")
        File(to.path + ".part").writeBytes(body.copyOf(100_000))
        assertEquals(ModelFetch.Done, fetch("/m", to))
        assertEquals(listOf<String?>("bytes=100000-"), ranges)
        assertTrue(body.contentEquals(to.readBytes()))
    }

    @Test
    fun aServerThatIgnoresTheRangeStartsAgain() {
        honourRange = false
        val to = File(dir, "model.onnx")
        File(to.path + ".part").writeBytes(body.copyOf(100_000))
        assertEquals(ModelFetch.Done, fetch("/m", to))
        assertTrue(body.contentEquals(to.readBytes()))
    }

    /** A part the server will not resume used to fail every later try with HTTP 416; now the next try starts from zero. */
    @Test
    fun aRefusedResumeDropsThePartSoTheNextTryWorks() {
        refuseRange = true
        val to = File(dir, "model.onnx")
        val part = File(to.path + ".part")
        part.writeBytes(body.copyOf(100_000))
        assertEquals(ModelFetch.Failed("HTTP 416"), fetch("/m", to))
        assertFalse(part.exists(), "the part the server refused is gone")
        assertFalse(to.exists())

        assertEquals(ModelFetch.Done, fetch("/m", to))
        assertEquals(listOf<String?>("bytes=100000-", null), ranges, "the second try asks for the whole file")
        assertTrue(body.contentEquals(to.readBytes()))
    }

    @Test
    fun aWrongHashKeepsNothingAndAFailureSaysWhy() {
        val to = File(dir, "model.onnx")
        assertIs<ModelFetch.WrongFile>(fetch("/m", to, "0".repeat(64)))
        assertFalse(to.exists())
        assertFalse(File(to.path + ".part").exists())
        assertEquals(ModelFetch.Failed("HTTP 404"), fetch("/gone", to))
        assertTrue(files.deleteDir(dir.path))
        assertFalse(dir.exists())
    }

    @Test
    fun theRealConnectionIsHttpsOnly() {
        val r = runBlocking { JvmModelFiles().download("http://example.com/m", File(dir, "x").path, 1, sha) { } }
        assertEquals(ModelFetch.Failed("Only https model links"), r)
    }

    @Test
    fun aDownloadThatStopsEarlyKeepsThePartAndGoesOnFromIt() {
        stopAfter = 120_000
        val to = File(dir, "model.onnx")
        val part = File(to.path + ".part")
        assertEquals(ModelFetch.Failed("the download stopped early (120000 of 300000 bytes)"), fetch("/m", to))
        assertEquals(120_000L, part.length())
        assertFalse(to.exists())

        stopAfter = null
        assertEquals(ModelFetch.Done, fetch("/m", to))
        assertEquals(listOf<String?>(null, "bytes=120000-"), ranges)
        assertTrue(body.contentEquals(to.readBytes()))
    }

    @Test
    fun aResumedAnswerThatStartsElsewhereAsksForTheWholeFile() {
        for (header in listOf<String?>(null, "bytes 0-299999/300000", "bytes 90000-299999/300000", "nonsense")) {
            ranges.clear()
            contentRange = { header }
            val to = File(dir, "model.onnx").apply { delete() }
            File(to.path + ".part").writeBytes(body.copyOf(100_000))
            assertEquals(ModelFetch.Done, fetch("/m", to), "Content-Range: $header")
            assertEquals(listOf<String?>("bytes=100000-", null), ranges, "Content-Range: $header")
            assertTrue(body.contentEquals(to.readBytes()))
        }
    }

    /** A shorter file elsewhere must not be mixed into the part: the mirror goes on from it. */
    @Test
    fun aServerHoldingASmallerFileLeavesThePartAlone() {
        val to = File(dir, "model.onnx")
        val part = File(to.path + ".part")
        part.writeBytes(body.copyOf(100_000))
        served = 200_000
        contentRange = { from -> "bytes $from-199999/200000" }
        assertEquals(ModelFetch.Failed("the server's file is 200000 bytes, not 300000"), fetch("/m", to))
        honourRange = false
        assertEquals(ModelFetch.Failed("the server's file is 200000 bytes, not 300000"), fetch("/m", to))
        assertTrue(body.copyOf(100_000).contentEquals(part.readBytes()))
        assertFalse(to.exists())
    }
}
