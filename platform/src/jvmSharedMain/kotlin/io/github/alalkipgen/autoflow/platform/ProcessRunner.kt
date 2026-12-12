package io.github.alalkipgen.autoflow.platform

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Runs an external binary (the bundled ffmpeg on Android; ffmpeg on desktop, 1D) with `ProcessBuilder`:
 * a refused exec and the exit code become values, never exceptions. stdout and stderr are merged.
 */
object ProcessRunner {
    sealed interface Exec {
        /** [output] is the whole output when asked for, else empty; [tail] the last lines (progress lines collapsed). */
        data class Done(val exitCode: Int, val output: String, val tail: List<String>, val wallMs: Long, val timedOut: Boolean) : Exec

        /** Android refused to start the binary (noexec mount, SELinux, missing file): the Media3 fallback trigger. */
        data class CannotStart(val message: String) : Exec
    }

    /** [onLine] runs on an IO thread for every line; cancelling the caller kills the process. */
    suspend fun run(
        command: List<String>,
        workDir: File,
        timeoutMs: Long,
        keepOutput: Boolean = false,
        onLine: (String) -> Unit = {},
    ): Exec = run(command, workDir, timeoutMs, emptyMap(), keepOutput, onLine)

    /** [run] with [env] added to the process's environment. */
    suspend fun run(
        command: List<String>,
        workDir: File,
        timeoutMs: Long,
        env: Map<String, String>,
        keepOutput: Boolean = false,
        onLine: (String) -> Unit = {},
    ): Exec = withContext(Dispatchers.IO) {
        val started = System.nanoTime()
        val process = try {
            ProcessBuilder(command).directory(workDir).redirectErrorStream(true)
                .also { it.environment()["TMPDIR"] = workDir.path; it.environment()["HOME"] = workDir.path; it.environment().putAll(env) }
                .start()
        } catch (e: IOException) {
            return@withContext Exec.CannotStart("${e::class.simpleName}: ${e.message}")
        } catch (e: SecurityException) {
            return@withContext Exec.CannotStart("SecurityException: ${e.message}")
        }
        // Nothing is ever written to a tool's input: a tool that reads it gets its end at once (ffmpeg runs with -nostdin).
        runCatching { process.outputStream.close() }
        val all = StringBuilder()
        val tail = ArrayDeque<String>()
        var timedOut = false
        try {
            coroutineScope {
                launch {
                    readLines(process.inputStream) { line ->
                        if (keepOutput) all.append(line).append('\n')
                        val progress = line.startsWith("frame=") || line.startsWith("size=")
                        if (progress && tail.lastOrNull()?.let { it.startsWith("frame=") || it.startsWith("size=") } == true) tail.removeLast()
                        tail.addLast(line)
                        while (tail.size > TAIL_LINES) tail.removeFirst()
                        onLine(line)
                    }
                }
                // Killing the process on cancel/timeout also ends the blocking read above, so this scope can finish.
                try {
                    val deadline = ToolDeadline(System.nanoTime(), budgetNanos(timeoutMs))
                    while (process.isAlive) {
                        if (deadline.expired(System.nanoTime())) {
                            timedOut = true
                            break
                        }
                        delay(POLL_MS)
                    }
                } finally {
                    // Cancel / timeout: kill it and wait until it is really gone, so the caller's clean-up of
                    // the files it was writing runs after its last write and no ffmpeg is left behind.
                    if (process.isAlive) {
                        process.destroyForcibly()
                        process.waitFor(KILL_WAIT_MS, TimeUnit.MILLISECONDS)
                    }
                }
            }
            val code = if (process.waitFor(KILL_WAIT_MS, TimeUnit.MILLISECONDS)) process.exitValue() else KILLED_BUT_ALIVE
            Exec.Done(code, all.toString(), tail.toList(), (System.nanoTime() - started) / 1_000_000, timedOut)
        } finally {
            // The pipes are file descriptors: many tool runs on Android must not keep them open.
            runCatching { process.inputStream.close() }
            runCatching { process.errorStream.close() }
        }
    }

    /**
     * A tool's timeout that leaves out the time the computer slept: the loop checks every [POLL_MS], so a much longer
     * gap between two checks means the machine was asleep (Windows' clock goes on through sleep), and the deadline
     * moves on by that gap; a render then goes on after wake instead of ending as timed out. Times are
     * [System.nanoTime], which may wrap, so only differences are compared.
     */
    internal class ToolDeadline(start: Long, budget: Long) {
        private var deadline = start + budget
        private var last = start

        fun expired(now: Long): Boolean {
            val gap = now - last
            if (gap > SLEEP_GAP_NANOS) deadline += gap
            last = now
            return now - deadline > 0
        }
    }

    /** [timeoutMs] in nanoseconds; a timeout too long to count in nanoseconds means about 146 years, not an overflow. */
    internal fun budgetNanos(timeoutMs: Long): Long =
        if (timeoutMs >= Long.MAX_VALUE / NANOS_PER_MS / 2) Long.MAX_VALUE / 2 else timeoutMs.coerceAtLeast(0) * NANOS_PER_MS

    /**
     * ffmpeg ends progress lines with `\r`, so both `\r` and `\n` end a line. Read as UTF-8 on every system (a Burmese
     * file name in ffmpeg's output), never the Windows code page.
     */
    private fun readLines(input: InputStream, onLine: (String) -> Unit) {
        val reader = input.bufferedReader(Charsets.UTF_8)
        val buf = CharArray(8192)
        val line = StringBuilder()
        while (true) {
            val n = try { reader.read(buf) } catch (_: IOException) { -1 }
            if (n < 0) break
            for (i in 0 until n) {
                val c = buf[i]
                if (c == '\n' || c == '\r') {
                    if (line.isNotEmpty()) { onLine(line.toString()); line.setLength(0) }
                } else {
                    line.append(c)
                }
            }
        }
        if (line.isNotEmpty()) onLine(line.toString())
    }

    /** A copy-pasteable shell line for the report. */
    fun commandLine(command: List<String>): String = command.joinToString(" ") { a ->
        if (a.isNotEmpty() && a.all { it.isLetterOrDigit() || it in "-_./:=+,@%" }) a else "'" + a.replace("'", "'\\''") + "'"
    }

    private const val TAIL_LINES = 30
    private const val POLL_MS = 200L
    private const val KILL_WAIT_MS = 5_000L
    private const val NANOS_PER_MS = 1_000_000L
    /** A gap this long between two timeout checks (each [POLL_MS]) is a sleep of the machine, not tool time. */
    internal const val SLEEP_GAP_NANOS = 30_000L * NANOS_PER_MS
    /** Exit code when the process outlived the kill and the wait after it. */
    private const val KILLED_BUT_ALIVE = -1
}
