package io.github.alalkipgen.autoflow.ui.projects

import io.github.alalkipgen.autoflow.ai.usage.DubLengthEstimate
import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.ui.dubbing.DubLengthAsk
import io.github.alalkipgen.autoflow.ui.i18n.UiNotice
import io.github.alalkipgen.autoflow.ui.i18n.UiText

/**
 * The disk check before a movie or video is copied into a project (Movie Recap, Subtitles): the copy is as large as the
 * picked file, plus the margin the app keeps for its work files. Refused before anything is copied or made.
 */
object MovieDisk {
    /** The bytes a copy of a [sourceBytes] file needs where the project is. */
    fun need(sourceBytes: Long): Long = sourceBytes.coerceAtLeast(0) + DubLengthEstimate.DISK_MARGIN_BYTES

    /** Why a [sourceBytes] copy does not start when [free] bytes (null = unknown) are fewer than it needs; null = enough. */
    fun refusal(sourceBytes: Long, free: Long?): UiNotice? {
        val need = need(sourceBytes)
        return if (free == null || free >= need) null
        else UiNotice(UiText.MOVIE_DISK_LOW, "need" to DubLengthAsk.gb(need), "free" to freeGb(free))
    }

    /** The refusal for copying [from] into a project at (or to be made in) [where]; an unreadable size or free space passes. */
    fun refusal(fs: FileSystem, from: String, where: String?): UiNotice? {
        val bytes = runCatching { fs.size(from) }.getOrNull() ?: return null
        return refusal(bytes, where?.let { runCatching { fs.freeBytes(it) }.getOrNull() })
    }

    /** Free bytes in GB with one decimal, rounded down (a full disk says 0.0). */
    internal fun freeGb(bytes: Long): String {
        val tenths = bytes.coerceAtLeast(0) / 100_000_000
        return "${tenths / 10}.${tenths % 10}"
    }
}
