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

/** Phase 15 F3a (M-4): a local server stands in for the GitHub release; the real `open` only allows https. */
class JvmModelFilesTest {
    private val body = ByteArray(300_000) { (it % 251).toByte() }
    private val sha = MessageDigest.getInstance("SHA-256").digest(body).joinToString("") { "%02x".format(it) }
    private val ranges = mutableListOf<String?>()
    private var honourRange = true
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/m") { ex ->
            val range = ex.requestHeaders.getFirst("Range")
            synchronized(ranges) { ranges += range }
            val from = range?.takeIf { honourRange }?.removePrefix("bytes=")?.removeSuffix("-")?.toInt() ?: 0
            ex.sendResponseHeaders(if (from > 0) 206 else 200, (body.size - from).toLong())
            ex.responseBody.use { it.write(body, from, body.size - from) }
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
}
