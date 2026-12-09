package io.github.alalkipgen.autoflow.media.render

import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.media.FfmpegBenchmark
import io.github.alalkipgen.autoflow.media.tool.ToolExec
import io.github.alalkipgen.autoflow.media.tool.ToolRunner
import kotlinx.coroutines.CancellationException

/**
 * Runs one compiled render ([RenderCompiler.Compiled.Ok.args]) with progress: adds
 * `-progress pipe:1 -nostats -benchmark`, turns the output into [FfmpegProgress.Progress] and the end into an
 * [Outcome] value. Cancelling the caller stops ffmpeg (the [ToolRunner] contract). With [files], a filter graph too long
 * for the command line is passed in a file ([FilterGraphFile]).
 */
class FfmpegRunner(private val tools: ToolRunner, private val ffmpeg: String, private val files: FileSystem? = null) {
    sealed interface Outcome {
        data class Rendered(val wallMs: Long, val maxRssKb: Long?) : Outcome

        /** ffmpeg ran and failed (or ran past the timeout); [tail] holds its last lines for the error screen / report. */
        data class Failed(val exitCode: Int, val timedOut: Boolean, val tail: List<String>) : Outcome

        data class CannotStart(val message: String) : Outcome
    }

    suspend fun render(
        args: List<String>,
        workDir: String,
        durationMs: Long,
        timeoutMs: Long = timeoutFor(durationMs),
        onProgress: (FfmpegProgress.Progress) -> Unit = {},
    ): Outcome = try {
        FilterGraphFile.withFiles(files, workDir, args) { graphs ->
            val first = run(FilterGraphFile.use(args, graphs), workDir, durationMs, timeoutMs, onProgress)
            if (graphs.isNotEmpty() && first is Outcome.Failed && FilterGraphFile.unknownForm(first.tail)) {
                run(FilterGraphFile.use(args, graphs, old = true), workDir, durationMs, timeoutMs, onProgress)
            } else {
                first
            }
        }
    } catch (e: FilterGraphFile.CannotWrite) {
        Outcome.CannotStart(e.message ?: "cannot write the filter graph")
    }

    private suspend fun run(
        args: List<String>,
        workDir: String,
        durationMs: Long,
        timeoutMs: Long,
        onProgress: (FfmpegProgress.Progress) -> Unit,
    ): Outcome {
        val progress = FfmpegProgress(durationMs)
        val log = ArrayDeque<String>()
        val command = listOf(ffmpeg, "-progress", "pipe:1", "-nostats", "-benchmark") + args
        val r = tools.run(command, workDir, timeoutMs, keepOutput = false) { line ->
            progress.feed(line)?.let(onProgress)
            // The progress blocks would push the real error lines out of the tail.
            if (!ProgressKey.containsMatchIn(line)) {
                log.addLast(line)
                if (log.size > TAIL_LINES) log.removeFirst()
            }
        }
        return when (r) {
            is ToolExec.CannotStart -> Outcome.CannotStart(r.message)
            is ToolExec.Done ->
                if (r.exitCode == 0 && !r.timedOut) {
                    Outcome.Rendered(r.wallMs, FfmpegBenchmark.maxRssKb(log.joinToString("\n")))
                } else {
                    Outcome.Failed(r.exitCode, r.timedOut, log.toList())
                }
        }
    }

    /**
     * Runs ffmpeg for a loudnorm pass-1 measurement (audio only, no output file): collects every stderr line
     * and returns them as a string so [io.github.alalkipgen.autoflow.media.audio.AudioFilters.parseMeasurement]
     * can extract the JSON block. Silently returns an empty string on error (the caller falls back to single-pass);
     * a cancel is not an error and stops the caller too.
     */
    suspend fun measure(args: List<String>, workDir: String, durationMs: Long): String = try {
        FilterGraphFile.withFiles(files, workDir, args) { graphs ->
            val first = measureOnce(FilterGraphFile.use(args, graphs), workDir, durationMs)
            if (graphs.isNotEmpty() && FilterGraphFile.unknownForm(first.lines())) {
                measureOnce(FilterGraphFile.use(args, graphs, old = true), workDir, durationMs)
            } else {
                first
            }
        }
    } catch (_: FilterGraphFile.CannotWrite) {
        "" // the caller falls back to single-pass
    }

    private suspend fun measureOnce(args: List<String>, workDir: String, durationMs: Long): String {
        val buf = StringBuilder()
        val command = listOf(ffmpeg, "-nostats") + args
        try {
            tools.run(command, workDir, timeoutFor(durationMs), keepOutput = false) { buf.appendLine(it) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // the caller falls back to single-pass
        }
        return buf.toString()
    }

    companion object {
        /** 30 min plus 20× the output length: generous for slow phones, still ends a hung ffmpeg. */
        fun timeoutFor(durationMs: Long): Long = 30 * 60_000L + 20 * durationMs

        const val TAIL_LINES = 30

        private val ProgressKey = Regex("""^\s*[a-z_0-9]+=""")
    }
}
