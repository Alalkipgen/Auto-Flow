package io.github.alalkipgen.autoflow.platform

import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.newSingleThreadContext
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/** Picked files on Android are copied off the caller's thread, and a cancel or a failed read leaves no part file. */
class PickedCopiesTest {
    private val dir = Files.createTempDirectory("picked").toFile()

    @AfterTest fun tearDown() { dir.deleteRecursively() }

    private fun item(ext: String?, name: String = "movie", open: () -> InputStream?) = PickedCopies.Item({ ext }, { name }, open)

    @OptIn(ExperimentalCoroutinesApi::class, kotlinx.coroutines.DelicateCoroutinesApi::class)
    @Test fun theCopyRunsOffTheCallersThread() = runBlocking {
        val caller = newSingleThreadContext("picker-caller")
        var openedOn = ""
        val copied = withContext(caller) {
            PickedCopies.copyAll(listOf(item("mp4") { openedOn = Thread.currentThread().name; ByteArrayInputStream(ByteArray(3_000_000) { it.toByte() }) }), dir)
        }
        caller.close()
        assertTrue(openedOn.isNotEmpty())
        assertNotEquals("picker-caller", openedOn, "the copy must not run on the caller's (main) thread")
        val file = File(copied.paths.single())
        assertEquals(3_000_000L, file.length())
        assertTrue(file.name.endsWith(".mp4") && file.parentFile == dir)
    }

    @Test fun aWrongTypeIsNamedAndAFailedReadLeavesNothing() = runBlocking {
        val copied = PickedCopies.copyAll(listOf(
            item(null, name = "notes.txt") { error("a rejected file is never opened") },
            item("mp4") { object : InputStream() { override fun read(): Int = throw IOException("provider went away") } },
            item("m4a") { ByteArrayInputStream(byteArrayOf(1, 2, 3)) },
        ), dir)
        assertEquals(listOf("notes.txt"), copied.rejected)
        assertEquals(1, copied.paths.size)
        assertTrue(copied.paths.single().endsWith(".m4a"))
        assertEquals(listOf(File(copied.paths.single())), dir.listFiles()!!.toList(), "the failed copy left no part file")
    }

    @Test fun aCancelStopsTheCopyAndDeletesThePartFile() = runBlocking {
        val started = CompletableDeferred<Unit>()
        var read = 0L
        // An endless movie: only a cancel can end this copy.
        val endless = object : InputStream() {
            override fun read(): Int = 0
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                read += len
                if (read > 2_000_000) started.complete(Unit)
                return len
            }
        }
        val job = launch { PickedCopies.copyAll(listOf(item("mp4") { endless }), dir) }
        withTimeout(10_000) { started.await() }
        withTimeout(10_000) { job.cancelAndJoin() }
        assertTrue(job.isCancelled)
        assertEquals(emptyList(), dir.listFiles()!!.toList(), "no part file is left after a cancel")
    }

    private fun aged(name: String, hoursAgo: Long, now: Long): File =
        File(dir, name).apply { writeText("x"); setLastModified(now - hoursAgo * 60 * 60 * 1000) }

    @Test fun copiesOlderThanADayAreDeletedAndNewerOnesKept() {
        val now = System.currentTimeMillis()
        val old = aged("old.mp4", 25, now)
        val fresh = aged("fresh.ttf", 23, now)
        assertEquals(1, prunePickedCopies(dir, emptyList(), now))
        assertTrue(!old.exists() && fresh.exists())
    }

    @Test fun aCopyASettingStillPointsToIsKeptAndUnreadableSettingsKeepEverything() {
        val now = System.currentTimeMillis()
        val font = aged("font.ttf", 100, now)
        val config = aged("models.json", 100, now)
        val other = aged("other.srt", 100, now)
        assertEquals(0, prunePickedCopies(dir, null, now))
        assertTrue(other.exists())
        // A saved path may be spelled another way; it is compared after resolving.
        assertEquals(1, prunePickedCopies(dir, listOf(font.path, "${dir.path}/../${dir.name}/models.json"), now))
        assertTrue(font.exists() && config.exists() && !other.exists())
        assertEquals(0, prunePickedCopies(File(dir, "missing"), emptyList(), now))
    }

    @Test fun onlyFilesInTheCopiesFolderAreTemporary() {
        assertTrue(isPickedCopy(dir, File(dir, "1.ttf").path))
        assertTrue(!isPickedCopy(dir, File(dir.parentFile, "font.ttf").path))
        assertTrue(!isPickedCopy(dir, "${dir.path}/../font.ttf"))
    }
}
