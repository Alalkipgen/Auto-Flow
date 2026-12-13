package io.github.alalkipgen.autoflow.media.link

import io.github.alalkipgen.autoflow.media.probe.MediaInfo
import kotlin.math.abs

/** Link import's merge and its check (docs/specs/link-import.md, Downloads). */
object LinkMerge {
    /** How far the merged length may be from the length the site states. */
    const val LENGTH_SLACK_MS = 1_000L

    /**
     * ffmpeg arguments (after the binary) that put [picture]'s first video stream and [sound]'s first audio stream
     * into [out] as they are (stream copy, nothing re-encoded); an MP4 gets its index first for quick opening.
     */
    fun args(picture: String, sound: String, out: String): List<String> = buildList {
        addAll(listOf("-hide_banner", "-nostdin", "-y", "-i", picture, "-i", sound, "-map", "0:v:0", "-map", "1:a:0", "-c", "copy"))
        if (out.lowercase().endsWith(".mp4")) addAll(listOf("-movflags", "+faststart"))
        add(out)
    }

    /**
     * Whether the downloaded video is right: a picture, a sound track (unless [needsSound] is false: a direct file link
     * may be a silent video), and, when the site states a length, the file's length within [LENGTH_SLACK_MS] of it.
     */
    fun check(info: MediaInfo, statedMs: Long?, needsSound: Boolean = true): Boolean =
        info.hasVideo && (info.hasAudio || !needsSound) && info.durationMs > 0 && (statedMs == null || abs(info.durationMs - statedMs) <= LENGTH_SLACK_MS)
}
