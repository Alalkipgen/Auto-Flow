package io.github.alalkipgen.autoflow.desktop

import java.io.File
import java.nio.file.Files
import java.time.LocalDateTime
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CrashLogTest {
    private val root = Files.createTempDirectory("crash-log").toFile()
    private var time = LocalDateTime.of(2026, 12, 4, 18, 30, 5)
    private val log = CrashLog(root.path, build = "1.0.1 abc1234", now = { time })

    @AfterTest fun deleteTheFolder() { root.deleteRecursively() }

    @Test fun writesTheStackTraceIntoTheLogsFolder() {
        val file = assertNotNull(log.write(IllegalArgumentException("Can't represent a width of 0"), "AWT-EventQueue-0"))
        assertEquals(File(root, "logs/crash-20261204-183005.txt"), file)
        val text = file.readText()
        assertTrue(text.startsWith("Auto Flow crash 2026-12-04T18:30:05"))
        assertTrue("Build: 1.0.1 abc1234" in text)
        assertTrue("Thread: AWT-EventQueue-0" in text)
        assertTrue("java.lang.IllegalArgumentException: Can't represent a width of 0" in text)
        assertTrue("at io.github.alalkipgen.autoflow.desktop.CrashLogTest" in text)
    }

    @Test fun theSameErrorFromASecondHandlerIsWrittenOnce() {
        val error = IllegalStateException("once")
        assertNotNull(log.write(error))
        assertNull(log.write(error))
        assertEquals(1, File(root, "logs").listFiles()!!.size)
    }

    @Test fun twoErrorsInOneSecondGetTwoFiles() {
        assertNotNull(log.write(IllegalStateException("a")))
        assertEquals("crash-20261204-183005-2.txt", assertNotNull(log.write(IllegalStateException("b"))).name)
    }

    @Test fun keepsOnlyTheNewestLogs() {
        repeat(CrashLog.KEEP + 3) { i ->
            time = LocalDateTime.of(2026, 12, 4, 18, 30, i)
            log.write(IllegalStateException("crash $i"))
        }
        val names = File(root, "logs").listFiles()!!.map { it.name }.sorted()
        assertEquals(CrashLog.KEEP, names.size)
        assertEquals("crash-20261204-183003.txt", names.first())
        assertEquals("crash-20261204-183012.txt", names.last())
    }

    @Test fun manyErrorsInOneSecondKeepTheNewestNotTheFirstByName() {
        repeat(CrashLog.KEEP + 2) { log.write(IllegalStateException("crash $it")) }
        val names = File(root, "logs").listFiles()!!.map { it.name }.toSet()
        assertEquals(CrashLog.KEEP, names.size)
        assertTrue("crash-20261204-183005-12.txt" in names && "crash-20261204-183005-10.txt" in names, names.toString())
        assertTrue("crash-20261204-183005.txt" !in names && "crash-20261204-183005-2.txt" !in names, "the two oldest went")
    }

    @Test fun aFolderThatCannotBeWrittenIsSkipped() {
        val blocked = File(root, "file").apply { writeText("not a folder") }
        assertNull(CrashLog(blocked.path).write(IllegalStateException("x")))
    }
}
