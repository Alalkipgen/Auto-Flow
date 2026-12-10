package io.github.alalkipgen.autoflow.media.audio

import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.core.io.joinPath
import io.github.alalkipgen.autoflow.media.tool.ToolExec
import io.github.alalkipgen.autoflow.media.tool.ToolRunner

/**
 * One span of a video's sound as mono 16-bit samples (the speaker pass): a single ffmpeg run from [fromMs] to
 * [toMs] at [RATE] Hz into a scratch file of the work folder, read back whole (a part is at most about a minute).
 */
class SpanPcm(private val tools: ToolRunner, private val ffmpeg: String, private val fs: FileSystem) {
    sealed interface Result {
        class Read(val samples: ShortArray, val rate: Int) : Result
        data class Failed(val reason: String) : Result
    }

    suspend fun read(movie: String, fromMs: Long, toMs: Long, workDir: String, rate: Int = RATE, leadMs: Long = 0): Result {
        if (toMs <= fromMs) return Result.Failed("empty span")
        fs.createDirectories(workDir)
        val out = joinPath(workDir, SCRATCH)
        val timeout = 60_000L + (toMs - fromMs)
        return when (val r = tools.run(listOf(ffmpeg) + args(movie, out, fromMs, toMs, rate, leadMs), workDir, timeout, keepOutput = false) {}) {
            is ToolExec.CannotStart -> Result.Failed("ffmpeg cannot start: ${r.message}")
            is ToolExec.Done -> when {
                r.timedOut -> Result.Failed("ffmpeg took longer than ${timeout / 1000} s")
                r.exitCode != 0 -> Result.Failed(r.tail.lastOrNull { it.isNotBlank() } ?: "ffmpeg exit ${r.exitCode}")
                else -> {
                    val b = runCatching { fs.read(out) }.getOrNull() ?: return Result.Failed("no sound was written")
                    fs.writeDurably(out, ByteArray(0)) // the scratch stays, empty: FileSystem has no delete
                    Result.Read(ShortArray(b.size / 2) { i -> ((b[2 * i].toInt() and 0xFF) or (b[2 * i + 1].toInt() shl 8)).toShort() }, rate)
                }
            }
        }
    }

    companion object {
        const val RATE = 16_000
        const val SCRATCH = "span.pcm"

        /**
         * [fromMs]–[toMs] of [movie]'s first audio stream, on the picture's timeline (Source sound alignment: [leadMs]
         * from the probe), as raw mono s16le at [rate] Hz at [out].
         */
        fun args(movie: String, out: String, fromMs: Long, toMs: Long, rate: Int = RATE, leadMs: Long = 0): List<String> {
            val length = toMs - fromMs.coerceAtLeast(0)
            return listOf("-hide_banner", "-y", "-nostdin") + SourceSound.input(leadMs) +
                listOf("-ss", SceneAudio.secs(fromMs.coerceAtLeast(0)), "-t", SceneAudio.secs(SourceSound.readMs(length, leadMs)),
                    "-i", movie, "-map", "0:a:0", "-vn", "-af", SourceSound.ALIGN, "-t", SceneAudio.secs(length),
                    "-ac", "1", "-ar", rate.toString(), "-c:a", "pcm_s16le", "-f", "s16le", out)
        }
    }
}
