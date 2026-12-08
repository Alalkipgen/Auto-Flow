package io.github.alalkipgen.autoflow.platform

import io.github.alalkipgen.autoflow.platform.ProcessRunner.Exec
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking

/** Child processes are small single-file Java programs, so the test runs the same on Linux and Windows. */
class ProcessRunnerTest {
    private val dir: File = Files.createTempDirectory("af-process").toFile()
    private val java = File(System.getProperty("java.home"), "bin/" + if (File.separatorChar == '\\') "java.exe" else "java").path

    /** Best effort: on Windows a child that is still exiting may hold a file a little longer. */
    @AfterTest fun deleteTheFolder() { dir.deleteRecursively() }

    private fun program(name: String, body: String): List<String> {
        val f = File(dir, "$name.java")
        f.writeText("public class $name { public static void main(String[] a) throws Exception { $body } }")
        return listOf(java, f.path)
    }

    @Test
    fun linesEndAtCrOrLfAndProgressCollapsesInTheTail() = runBlocking {
        val cmd = program("Out", """System.out.print("frame=1\rframe=2\rframe=3\nbench: maxrss=10KiB\nlast"); System.out.flush(); System.exit(3);""")
        val lines = mutableListOf<String>()
        val r = assertIs<Exec.Done>(ProcessRunner.run(cmd, dir, 60_000, keepOutput = true) { lines += it })
        assertEquals(3, r.exitCode)
        assertEquals(false, r.timedOut)
        assertEquals(listOf("frame=1", "frame=2", "frame=3", "bench: maxrss=10KiB", "last"), lines)
        assertEquals(listOf("frame=3", "bench: maxrss=10KiB", "last"), r.tail)
        assertEquals("frame=1\nframe=2\nframe=3\nbench: maxrss=10KiB\nlast\n", r.output)
    }

    @Test
    fun aTimeoutKillsTheProcess() = runBlocking {
        val cmd = program("Sleep", "Thread.sleep(60000);")
        val r = assertIs<Exec.Done>(ProcessRunner.run(cmd, dir, timeoutMs = 3_000))
        assertTrue(r.timedOut)
        assertTrue(r.wallMs < 30_000, "took ${r.wallMs} ms")
    }

    @Test
    fun cancellingTheCallerKillsTheProcess() = runBlocking {
        val cmd = program("Sleep2", """System.out.println("started"); Thread.sleep(60000);""")
        val started = System.nanoTime()
        val job = async(Dispatchers.Default) { ProcessRunner.run(cmd, dir, timeoutMs = 120_000) }
        delay(3_000)
        job.cancel()
        runCatching { job.await() }
        assertTrue((System.nanoTime() - started) / 1_000_000 < 30_000, "cancel did not stop the process")
    }

    /** Nothing writes to a tool's input, so a tool that reads it sees its end at once instead of waiting for the timeout. */
    @Test
    fun aToolReadingItsInputGetsItsEndAtOnce() = runBlocking {
        val cmd = program("ReadIn", "System.out.println(\"read \" + System.in.read());")
        val lines = mutableListOf<String>()
        val r = assertIs<Exec.Done>(ProcessRunner.run(cmd, dir, timeoutMs = 60_000) { lines += it })
        assertEquals(false, r.timedOut, "took ${r.wallMs} ms")
        assertEquals(0, r.exitCode)
        assertEquals(listOf("read -1"), lines)
    }

    /** A timeout too long to count in nanoseconds used to wrap around and end the run at its first check. */
    @Test
    fun aVeryLongTimeoutDoesNotEndTheRunAtOnce() = runBlocking {
        val cmd = program("Short", "Thread.sleep(800); System.out.println(\"done\");")
        val lines = mutableListOf<String>()
        val r = assertIs<Exec.Done>(ProcessRunner.run(cmd, dir, timeoutMs = Long.MAX_VALUE) { lines += it })
        assertEquals(false, r.timedOut)
        assertEquals(0, r.exitCode)
        assertEquals(listOf("done"), lines)
        assertEquals(Long.MAX_VALUE / 2, ProcessRunner.budgetNanos(Long.MAX_VALUE))
        assertEquals(3_000_000_000L, ProcessRunner.budgetNanos(3_000))
        assertTrue(ProcessRunner.budgetNanos(Long.MAX_VALUE / 1_000_000) > 0)
    }

    @Test
    fun aMissingBinaryCannotStart() = runBlocking {
        val r = ProcessRunner.run(listOf(File(dir, "no-such-binary").path), dir, 5_000)
        assertTrue(assertIs<Exec.CannotStart>(r).message.startsWith("IOException"), r.toString())
    }

    @Test
    fun commandLineQuotesOnlyWhatNeedsIt() {
        assertEquals(
            "/x/libffmpeg.so -i /in/a.mp4 -filter_complex '[0:v]null[v]' 'it'\\''s'",
            ProcessRunner.commandLine(listOf("/x/libffmpeg.so", "-i", "/in/a.mp4", "-filter_complex", "[0:v]null[v]", "it's")),
        )
    }

    @Test
    fun aSleepOfTheComputerDoesNotCountTowardATimeout() {
        val s = 1_000_000_000L
        val start = Long.MAX_VALUE - 5 * s // nanoTime may wrap while it runs
        val d = ProcessRunner.ToolDeadline(start, 10 * s)
        assertEquals(false, d.expired(start + 9 * s))
        // Asleep for an hour: the gap is left out, the tool has its last second still.
        assertEquals(false, d.expired(start + 9 * s + 3_600 * s))
        assertEquals(false, d.expired(start + 9 * s + 3_600 * s + s / 5 * 4))
        assertEquals(true, d.expired(start + 9 * s + 3_600 * s + s + s / 5))
        // Without a sleep the deadline is as before.
        val plain = ProcessRunner.ToolDeadline(0, 10 * s)
        assertEquals(false, plain.expired(10 * s))
        assertEquals(true, plain.expired(10 * s + 1))
    }
}
