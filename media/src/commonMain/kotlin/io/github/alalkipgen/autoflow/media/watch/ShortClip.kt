package io.github.alalkipgen.autoflow.media.watch

import io.github.alalkipgen.autoflow.media.audio.VideoSound
import io.github.alalkipgen.autoflow.media.render.MediaTaskJob
import io.github.alalkipgen.autoflow.media.render.RenderCompiler

/**
 * Save clip of Shorts ideas: one ffmpeg command that copies a stretch of the source film into the
 * project's [DIR] — picture and sound copied as they are (`-c copy`, no re-encode), so it is quick and the same on
 * Android, Windows and Linux. A copy can only start on a key frame: the clip starts at the key frame at or before
 * [args]' start (a moment early, never late) and ends at the asked end. Subtitle and data streams are left out.
 */
object ShortClip {
    const val KIND = "short-clip"
    const val DIR = "shorts"

    /** ffmpeg's arguments for [source] (relative to the project) from [startMs] to [endMs] into [MediaTaskJob.PART]. */
    fun args(source: String, startMs: Long, endMs: Long): List<String> {
        val ext = VideoSound.videoExt(source.substringAfterLast('.', ""))
        return listOf("-hide_banner", "-y", "-nostdin", "-ss", secs(startMs), "-i", source, "-t", secs(endMs - startMs),
            "-map", "0:v:0", "-map", "0:a?", "-c", "copy", "-avoid_negative_ts", "make_zero") +
            (if (ext == "mkv") listOf("-f", "matroska") else listOf("-movflags", "+faststart", "-f", "mp4")) + MediaTaskJob.PART
    }

    /** `shorts/<film>-<start s>-<end s>.<mp4|mkv>`: the same clip of the same film always gets the same name. */
    fun output(source: String, startMs: Long, endMs: Long): String {
        val name = source.substringAfterLast('/').substringAfterLast('\\').substringBeforeLast('.')
            .map { if (it.isLetterOrDigit() || it.code in 0x1000..0x109F) it else '-' }.joinToString("").trim('-').ifEmpty { "movie" }.take(60)
        return "$DIR/$name-${startMs / 1000}-${(endMs + 999) / 1000}.${VideoSound.videoExt(source.substringAfterLast('.', ""))}"
    }

    /** The media task: [args] into [output], [endMs] − [startMs] long for the progress. */
    fun task(source: String, startMs: Long, endMs: Long): MediaTaskJob =
        MediaTaskJob(KIND, args(source, startMs, endMs), output(source, startMs, endMs), endMs - startMs)

    private fun secs(ms: Long) = RenderCompiler.sec(maxOf(0, ms))
}
