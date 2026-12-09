package io.github.alalkipgen.autoflow.media.watch

import io.github.alalkipgen.autoflow.core.config.ToolsConfig
import io.github.alalkipgen.autoflow.core.hash.Sha256
import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.core.io.joinPath
import io.github.alalkipgen.autoflow.media.render.FfmpegProgress
import io.github.alalkipgen.autoflow.media.render.FfmpegRunner
import io.github.alalkipgen.autoflow.media.tool.ToolRunner
import kotlin.math.ceil
import kotlin.math.roundToLong
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Watch Mode's low-resolution copy of the movie: what is uploaded to the AI instead of the
 * movie itself. One ffmpeg graph for Android, Windows and Linux: the picture at [ToolsConfig.Watch.fps] (1 fps, or the
 * 0.5 fps option) with its short side at most [ToolsConfig.Watch.proxyShortSide] (never scaled up), H.264 at a low
 * bitrate; the first sound stream as mono AAC at [ToolsConfig.Watch.audioRate] Hz (no sound = no audio stream).
 *
 * The copy is cached in [cacheDir] under a name made of the source key and the settings, so the same movie with the
 * same settings is made once (a source key is the movie's size and length, like the other caches: a movie is too
 * large to hash). It is written to a temporary name and moved into place only when ffmpeg finished, so a killed
 * run never leaves a half copy that looks done.
 */
class WatchProxy(private val tools: ToolRunner, private val ffmpeg: String, private val fs: FileSystem) {
    sealed interface Result {
        /** The copy at [path] ([bytes] long); [cached] = it was there already and ffmpeg did not run. */
        data class Made(val path: String, val bytes: Long, val cached: Boolean) : Result

        data class Failed(val reason: String) : Result
    }

    /**
     * The proxy of [source] (length [durationMs], identity [sourceKey]) in [cacheDir], made now unless it is cached.
     * [onProgress] gets 0…1 while ffmpeg runs. Cancelling the caller stops ffmpeg.
     */
    suspend fun make(
        source: String,
        sourceKey: String,
        durationMs: Long,
        cacheDir: String,
        settings: ToolsConfig.Watch = ToolsConfig.Watch(),
        slow: Boolean = false,
        onProgress: (Double) -> Unit = {},
    ): Result {
        val out = joinPath(cacheDir, fileName(sourceKey, settings, slow))
        // One make per copy at a time (Watch Mode and a prefetch, a quick second tap): the second waits, then finds it made.
        return lockFor(out).withLock { makeLocked(source, out, durationMs, cacheDir, settings, slow, onProgress) }
    }

    private suspend fun makeLocked(source: String, out: String, durationMs: Long, cacheDir: String, settings: ToolsConfig.Watch,
        slow: Boolean, onProgress: (Double) -> Unit): Result {
        if (fs.exists(out)) {
            val size = runCatching { fs.size(out) }.getOrDefault(0L)
            if (size > 0) return Result.Made(out, size, cached = true)
        }
        fs.createDirectories(cacheDir)
        val tmp = "$out.tmp"
        val r = FfmpegRunner(tools, ffmpeg).render(args(source, tmp, settings, slow), cacheDir, durationMs) { p: FfmpegProgress.Progress ->
            onProgress(p.fraction)
        }
        return when (r) {
            is FfmpegRunner.Outcome.CannotStart -> Result.Failed("ffmpeg cannot start: ${r.message}")
            is FfmpegRunner.Outcome.Failed -> Result.Failed(
                if (r.timedOut) "ffmpeg took too long" else r.tail.lastOrNull { it.isNotBlank() } ?: "ffmpeg exit ${r.exitCode}")
            is FfmpegRunner.Outcome.Rendered -> {
                val size = runCatching { fs.size(tmp) }.getOrDefault(0L)
                if (size <= 0) Result.Failed("ffmpeg wrote no video")
                else {
                    fs.atomicMove(tmp, out)
                    Result.Made(out, size, cached = false)
                }
            }
        }
    }

    companion object {
        const val MIME = "video/mp4"

        private val locksLock = Mutex()
        private val locks = mutableMapOf<String, Mutex>()

        private suspend fun lockFor(out: String): Mutex = locksLock.withLock { locks.getOrPut(out) { Mutex() } }

        /** The frames per second of the copy: [ToolsConfig.Watch.fps], or [ToolsConfig.Watch.slowFps] with [slow]. */
        fun fps(settings: ToolsConfig.Watch, slow: Boolean): Double = if (slow) settings.slowFps else settings.fps

        /**
         * The ffmpeg arguments (without the binary) that write the proxy of [source] to [out] (mp4, named by `-f`, so
         * [out] may end in `.tmp`). Short side ≤ [ToolsConfig.Watch.proxyShortSide], even, aspect kept, never larger
         * than the source; a key frame every [KEY_FRAME_SECONDS] s; `0:a:0?` keeps a movie without sound working.
         */
        fun args(source: String, out: String, settings: ToolsConfig.Watch = ToolsConfig.Watch(), slow: Boolean = false): List<String> {
            val s = settings.proxyShortSide.coerceAtLeast(2).let { it - it % 2 }
            val fps = fps(settings, slow)
            val scale = "scale='if(gte(iw,ih),-2,trunc(min($s,iw)/2)*2)':'if(gte(iw,ih),trunc(min($s,ih)/2)*2,-2)'"
            val gop = ceil(KEY_FRAME_SECONDS * fps).toInt().coerceAtLeast(1)
            return listOf(
                "-hide_banner", "-y", "-nostdin", "-i", source,
                "-map", "0:v:0", "-map", "0:a:0?",
                "-vf", "fps=${number(fps)},$scale,format=yuv420p",
                "-c:v", "libx264", "-preset", "veryfast", "-b:v", "${settings.videoKbps}k",
                "-maxrate", "${settings.videoKbps * 3 / 2}k", "-bufsize", "${settings.videoKbps * 3}k", "-g", gop.toString(),
                "-c:a", "aac", "-b:a", "${settings.audioKbps}k", "-ac", "1", "-ar", settings.audioRate.toString(),
                "-movflags", "+faststart", "-f", "mp4", out,
            )
        }

        /**
         * About how many bytes the proxy of [durationMs] will be: both bitrates for the whole length plus
         * [OVERHEAD] for the container (the encoder keeps near its average; a still picture makes less).
         */
        fun estimateBytes(durationMs: Long, settings: ToolsConfig.Watch = ToolsConfig.Watch()): Long {
            val seconds = durationMs.coerceAtLeast(0) / 1000.0
            return (seconds * (settings.videoKbps + settings.audioKbps) * 1000 / 8 * OVERHEAD).roundToLong()
        }

        /** `proxy-<12 hex>.mp4`: the hash of the source key and every setting that changes the copy. */
        fun fileName(sourceKey: String, settings: ToolsConfig.Watch = ToolsConfig.Watch(), slow: Boolean = false): String {
            val id = listOf(VERSION, sourceKey, settings.proxyShortSide, number(fps(settings, slow)), settings.videoKbps,
                settings.audioKbps, settings.audioRate).joinToString("|")
            return "proxy-" + Sha256.hex(id.encodeToByteArray()).take(12) + ".mp4"
        }

        /** The graph's version in [fileName]: a changed graph makes a new copy instead of reusing an old one. */
        private const val VERSION = 1
        private const val KEY_FRAME_SECONDS = 10
        private const val OVERHEAD = 1.05

        /** `1.0` → "1", `0.5` → "0.5". */
        private fun number(v: Double): String = if (v == kotlin.math.floor(v)) v.toLong().toString() else v.toString()
    }
}
