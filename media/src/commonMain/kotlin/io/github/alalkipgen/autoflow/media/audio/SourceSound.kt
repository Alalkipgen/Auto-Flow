package io.github.alalkipgen.autoflow.media.audio

import io.github.alalkipgen.autoflow.media.render.RenderCompiler

/**
 * Source sound alignment: a source video's sound placed on the video's own timeline, whose zero is the first video
 * frame. A file's sound may start after its picture (`start_time` 0.278 s) or before it; decoded as it is, the sound
 * then lands that much early or late against the picture, the captions and every voice placed in ms.
 *
 * Every ffmpeg command that decodes a source video's sound puts [input] before the source's `-ss` / `-i` and [ALIGN]
 * first on its audio: sound that starts late is padded with silence from zero, sound that starts early is cut back to
 * the first video frame (the input is moved so the picture starts at zero, and the sound before it falls below zero).
 * A command that copies the picture and opens the source with [input] keeps the picture on that same timeline.
 */
object SourceSound {
    /** Pads a late start with silence and drops what is below zero, so the sound starts exactly at the timeline's zero. */
    const val ALIGN = "aresample=async=1:first_pts=0"

    /** The source's input options before its `-ss` / `-i`: moves it back by the time its sound starts before the picture. */
    fun input(leadMs: Long): List<String> = if (leadMs < 0) listOf("-itsoffset", RenderCompiler.sec(leadMs)) else emptyList()

    /**
     * How long to read for [ms] of sound: an input's own `-t` counts from the file's first sound, so sound that starts
     * before the picture needs that much more; [ALIGN] and a trim to [ms] keep exactly [ms].
     */
    fun readMs(ms: Long, leadMs: Long): Long = ms + maxOf(0L, -leadMs)

    /** `-af` [ALIGN] for a sound that does not start with its picture; nothing for one that does (its samples start at zero). */
    fun align(leadMs: Long): List<String> = if (leadMs != 0L) listOf("-af", ALIGN) else emptyList()

    /**
     * Sound in package: ffmpeg arguments that write [video]'s first sound track to [out] as [PACKAGE_RATE] Hz mono FLAC,
     * read as transcribe reads it ([input], [ALIGN]). Its zero is the picture's zero, so it is read with lead 0.
     */
    fun packageArgs(video: String, out: String, leadMs: Long): List<String> =
        listOf("-hide_banner", "-y", "-nostdin") + input(leadMs) + listOf("-i", video, "-map", "0:a:0", "-vn", "-af", ALIGN,
            "-ac", "1", "-ar", PACKAGE_RATE.toString(), "-c:a", "flac", "-f", "flac", out)

    /** What on-device transcribe and Find speakers read. */
    const val PACKAGE_RATE = 16_000

    /**
     * MPEG-TS and MPEG-PS ([MediaInfo.container][io.github.alalkipgen.autoflow.media.probe.MediaInfo.container]
     * `mpegts`, `mpeg`): a command that reads only such a file's sound starts the file at its first sound, so a sound
     * that starts after the picture loses its lead there. A video in one is rewrapped once as Matroska ([rewrapArgs]).
     */
    fun needsRewrap(container: String?): Boolean = container?.split(',')?.any { it.trim() in REWRAP_CONTAINERS } == true

    /**
     * ffmpeg arguments (after the binary) that rewrap [from] as Matroska [to]: the first picture and every sound copied
     * as they are, or the sound as FLAC when [flac] (Blu-ray PCM cannot go into Matroska as it is). Each stream keeps
     * its start, so the lead stays.
     */
    fun rewrapArgs(from: String, to: String, flac: Boolean): List<String> =
        listOf("-hide_banner", "-y", "-nostdin", "-i", from, "-map", "0:v:0", "-map", "0:a?", "-c:v", "copy") +
            (if (flac) listOf("-c:a", "flac") else listOf("-c:a", "copy")) + listOf("-f", "matroska", to)

    private val REWRAP_CONTAINERS = setOf("mpegts", "mpeg")

    /** Audio start − video start in ms (ffprobe `start_time` of each stream), 0 when either is unknown. */
    fun leadMs(audioStartSec: Double?, videoStartSec: Double?): Long =
        if (audioStartSec == null || videoStartSec == null || !audioStartSec.isFinite() || !videoStartSec.isFinite()) 0
        else kotlin.math.round((audioStartSec - videoStartSec) * 1000).toLong()
}
