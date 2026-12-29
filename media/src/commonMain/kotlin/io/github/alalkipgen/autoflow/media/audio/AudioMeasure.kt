package io.github.alalkipgen.autoflow.media.audio

import io.github.alalkipgen.autoflow.core.audio.AudioMetrics
import io.github.alalkipgen.autoflow.core.audio.PcmScanner
import io.github.alalkipgen.autoflow.core.config.AudioCheckConfig
import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.core.io.joinPath
import io.github.alalkipgen.autoflow.media.tool.ToolExec
import io.github.alalkipgen.autoflow.media.tool.ToolRunner
import kotlin.math.ceil

/**
 * AudioCheck's measurements with the ffmpeg every platform already uses: one audio-only
 * pass for the pauses (`silencedetect`) and the loudness (`loudnorm` pass 1, the same JSON as two-pass loudness),
 * then mono 16-bit PCM in windows of [WINDOW_SEC] for the clipping and last-frame scan ([PcmScanner]), so a long
 * export never sits in memory at once. Nothing is written next to the input; the PCM goes to one scratch file in the
 * work folder. The rules that turn [AudioMetrics] into findings are `core.audio.AudioCheck`.
 */
class AudioMeasure(private val tools: ToolRunner, private val ffmpeg: String, private val fs: FileSystem) {
    sealed interface Result {
        data class Measured(val metrics: AudioMetrics) : Result
        data class Failed(val reason: String) : Result
    }

    suspend fun measure(input: String, workDir: String, timeoutMs: Long, config: AudioCheckConfig = AudioCheckConfig(),
        syllables: Int? = null, slotSec: Double? = null): Result {
        val log = StringBuilder()
        val pass = tools.run(listOf(ffmpeg) + analyzeArgs(input, config), workDir, timeoutMs, keepOutput = false) { log.appendLine(it) }
        failure(pass, "measuring the sound")?.let { return it }
        val text = log.toString()
        val scanner = PcmScanner(RATE)
        val total = AudioFilters.parseInputDuration(text)
        val windows = ceil((total ?: WINDOW_SEC.toDouble()) / WINDOW_SEC).toInt().coerceIn(1, MAX_WINDOWS)
        // Longer than the windows reach: the last one stops too. An unknown length (one window) is read to the end.
        val capped = total != null && total > MAX_WINDOWS * WINDOW_SEC
        val scratch = joinPath(workDir, SCRATCH)
        try {
            for (w in 0 until windows) {
                val length = if (w == windows - 1 && !capped) null else WINDOW_SEC
                val decode = tools.run(listOf(ffmpeg) + pcmArgs(input, scratch, w * WINDOW_SEC, length), workDir, timeoutMs, keepOutput = false) {}
                failure(decode, "reading the samples")?.let { return it }
                scanner.feed(fs.read(scratch))
            }
        } finally {
            runCatching { fs.writeDurably(scratch, ByteArray(0)) } // the scratch stays, empty: FileSystem has no delete
        }
        return Result.Measured(metrics(text, scanner, config, syllables, slotSec, capped))
    }

    private fun failure(r: ToolExec, step: String): Result.Failed? = when (r) {
        is ToolExec.CannotStart -> Result.Failed("ffmpeg cannot start ($step): ${r.message}")
        is ToolExec.Done -> when {
            r.timedOut -> Result.Failed("ffmpeg took too long ($step)")
            r.exitCode != 0 -> Result.Failed("ffmpeg failed ($step, exit ${r.exitCode}): ${r.tail.lastOrNull { it.isNotBlank() }.orEmpty()}")
            else -> null
        }
    }

    companion object {
        const val RATE = 48_000
        const val WINDOW_SEC = 60
        /** Three hours of windows at most; a longer input is scanned only that far. */
        const val MAX_WINDOWS = 180
        const val SCRATCH = "audio-check.pcm"

        /** The measuring pass: every pause of at least `minPauseMs` below `silenceDb`, then loudness; nothing is written. */
        fun analyzeArgs(input: String, c: AudioCheckConfig = AudioCheckConfig()): List<String> =
            listOf("-hide_banner", "-nostdin", "-nostats", "-i", input, "-vn", "-af",
                "silencedetect=n=${c.silenceDb}dB:d=${secs(c.minPauseMs / 1000.0)},${AudioFilters.loudnormMeasure()}", "-f", "null", "-")

        /**
         * [lengthSec] seconds from [startSec] (null = to the end) as raw mono s16le at [rate] Hz at [output]. A video's
         * sound that does not start with its picture ([leadMs], Source sound alignment) is read on the picture's timeline.
         */
        fun pcmArgs(input: String, output: String, startSec: Int, lengthSec: Int?, rate: Int = RATE, leadMs: Long = 0): List<String> =
            listOf("-hide_banner", "-y", "-nostdin") + SourceSound.input(leadMs) + (if (startSec > 0) listOf("-ss", startSec.toString()) else emptyList()) +
                listOf("-i", input) + (lengthSec?.let { listOf("-t", it.toString()) } ?: emptyList()) +
                listOf("-vn", "-ac", "1", "-ar", rate.toString()) + SourceSound.align(leadMs) + listOf("-c:a", "pcm_s16le", "-f", "s16le", output)

        /**
         * The measuring pass's log + the scanned samples → metrics (the scan's length is the exact duration). A [capped]
         * scan stopped before the end: the length is the container's, and nothing is known about the last samples.
         */
        fun metrics(log: String, scan: PcmScanner, c: AudioCheckConfig = AudioCheckConfig(), syllables: Int? = null, slotSec: Double? = null,
            capped: Boolean = false): AudioMetrics {
            val duration = scan.durationSec.takeIf { it > 0 && !capped } ?: AudioFilters.parseInputDuration(log) ?: 0.0
            val edge = 0.001
            var lead = 0.0; var tail = 0.0; var inner = 0.0; var all = 0.0
            for (s in AudioFilters.parseSilences(log)) {
                val end = (s.end ?: duration).coerceAtMost(duration)
                val length = (end - s.start).coerceAtLeast(0.0)
                all += length
                when {
                    s.start <= edge && end >= duration - edge -> { lead = length; tail = length }
                    s.start <= edge -> lead = length
                    end >= duration - edge -> tail = length
                    else -> inner = maxOf(inner, length)
                }
            }
            val loud = AudioFilters.parseMeasurement(log)
            return AudioMetrics(duration, lead, tail, inner, all.coerceAtMost(duration), loud?.inputI, loud?.inputTp, loud?.inputLra,
                scan.clippedRuns, !capped && scan.endsInSignal(c.silenceDb.toDouble()), syllables, slotSec)
        }

        private fun secs(v: Double): String {
            val us = kotlin.math.round(maxOf(0.0, v) * 1_000_000).toLong()
            return "${us / 1_000_000}.${(us % 1_000_000).toString().padStart(6, '0')}"
        }
    }
}
