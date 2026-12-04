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
        var file = File(dir, "crash-${time.format(NAME)}.txt")
        var n = 2
        while (file.exists()) file = File(dir, "crash-${time.format(NAME)}-${n++}.txt")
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

    private fun prune(dir: File) {
        dir.listFiles { f -> f.isFile && f.name.startsWith("crash-") && f.name.endsWith(".txt") }
            ?.sortedByDescending { it.name }?.drop(KEEP)?.forEach { it.delete() }
    }

    companion object {
        const val DIR = "logs"
        const val KEEP = 10
        private val NAME = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")
    }
}
