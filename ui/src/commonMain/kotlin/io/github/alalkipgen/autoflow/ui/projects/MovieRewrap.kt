package io.github.alalkipgen.autoflow.ui.projects

import io.github.alalkipgen.autoflow.media.audio.SourceSound
import io.github.alalkipgen.autoflow.media.probe.MediaProbe
import io.github.alalkipgen.autoflow.media.tool.ToolExec
import io.github.alalkipgen.autoflow.ui.media.MediaTools
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Source sound alignment for an MPEG-TS/PS video ([SourceSound.needsRewrap]): right after its copy into `source/`,
 * [ProjectSession.settleMovie] rewraps it as Matroska, so every command that reads only its sound keeps the sound's lead.
 */
interface MovieRewrap {
    /** True when [path] is an MPEG-TS/PS video; false when it is not, or cannot be read here. */
    suspend fun needed(path: String): Boolean

    /** Writes [from] rewrapped as Matroska to [to]; false when it cannot (the caller deletes what is left). */
    suspend fun write(from: String, to: String): Boolean

    companion object {
        private const val TIMEOUT_MS = 30 * 60_000L

        /** With the app's ffprobe and ffmpeg: streams copied, else the sound as FLAC. No tools = nothing to rewrap. */
        fun with(media: MediaTools): MovieRewrap = object : MovieRewrap {
            override suspend fun needed(path: String): Boolean = withContext(Dispatchers.Default) {
                val runner = media.runner ?: return@withContext false
                val ffprobe = media.ffprobe() ?: return@withContext false
                val info = (MediaProbe(runner, ffprobe).probe(path, MediaTools.parentOf(path)) as? MediaProbe.Result.Ok)?.info
                info != null && info.hasVideo && SourceSound.needsRewrap(info.container)
            }

            override suspend fun write(from: String, to: String): Boolean = withContext(Dispatchers.Default) {
                val runner = media.runner ?: return@withContext false
                val ffmpeg = media.ffmpeg() ?: return@withContext false
                listOf(false, true).any { flac ->
                    val r = runner.run(listOf(ffmpeg) + SourceSound.rewrapArgs(from, to, flac), MediaTools.parentOf(from), TIMEOUT_MS, keepOutput = false) {}
                    (r as? ToolExec.Done)?.exitCode == 0
                }
            }
        }
    }
}
