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

    /** Audio start − video start in ms (ffprobe `start_time` of each stream), 0 when either is unknown. */
    fun leadMs(audioStartSec: Double?, videoStartSec: Double?): Long =
        if (audioStartSec == null || videoStartSec == null || !audioStartSec.isFinite() || !videoStartSec.isFinite()) 0
        else kotlin.math.round((audioStartSec - videoStartSec) * 1000).toLong()
}
