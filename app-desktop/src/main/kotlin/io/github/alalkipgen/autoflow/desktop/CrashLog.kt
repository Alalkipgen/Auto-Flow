package io.github.alalkipgen.autoflow.desktop

import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * Crash log: an error nothing caught is written to `logs/crash-<time>.txt` in the app folder before the usual error
 * box, so a crash on the computer leaves its stack trace behind. Only the newest [KEEP] logs stay. It never throws:
 * a log that cannot be written is skipped.
 */
internal class CrashLog(private val appRoot: String, private val build: String = "",
    private val now: () -> LocalDateTime = LocalDateTime::now) {
    private var last: Throwable? = null

    /** Writes [error] once (the same error reported again by a second handler is skipped); the file, or null. */
    @Synchronized
    fun write(error: Throwable, thread: String = Thread.currentThread().name): File? = runCatching {
        if (error === last) return null
        last = error
        val dir = File(appRoot, DIR).apply { mkdirs() }
        val time = now()
        val second = time.format(NAME)
        // After the highest number of this second, not the first free name: a pruned name must not come back as older.
        val n = 1 + (dir.listFiles { f -> f.isFile && f.name.startsWith("crash-$second") && f.name.endsWith(".txt") }.orEmpty()
            .filter { stamp(it) == second }.maxOfOrNull(::number) ?: 0)
        val file = File(dir, if (n == 1) "crash-$second.txt" else "crash-$second-$n.txt")
        file.writeText(buildString {
            appendLine("Auto Flow crash ${time.format(DateTimeFormatter.ISO_LOCAL_DATE_TIME)}")
            if (build.isNotBlank()) appendLine("Build: $build")
            appendLine("System: ${System.getProperty("os.name")} ${System.getProperty("os.version")} (${System.getProperty("os.arch")}) · Java ${System.getProperty("java.version")}")
            appendLine("Thread: $thread")
            appendLine()
            append(error.stackTraceToString())
        })
        prune(dir)
        file
    }.getOrNull()

    /** Newest first by time, then by the same second's number (`crash-<time>.txt` is 1, `-2`, … `-10`; not by name). */
    private fun prune(dir: File) {
        dir.listFiles { f -> f.isFile && f.name.startsWith("crash-") && f.name.endsWith(".txt") }
            ?.sortedWith(compareByDescending<File> { stamp(it) }.thenByDescending { number(it) })?.drop(KEEP)?.forEach { it.delete() }
    }

    private fun stem(f: File) = f.name.removePrefix("crash-").removeSuffix(".txt")
    private fun stamp(f: File) = stem(f).take(STAMP_LENGTH)
    private fun number(f: File) = stem(f).drop(STAMP_LENGTH).removePrefix("-").toIntOrNull() ?: 1

    companion object {
        const val DIR = "logs"
        const val KEEP = 10
        private val NAME = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")
        private const val STAMP_LENGTH = 15 // yyyyMMdd-HHmmss
    }
}
