package io.github.alalkipgen.autoflow.media.render

import io.github.alalkipgen.autoflow.media.probe.StreamTimes
import kotlin.math.abs
import kotlin.math.roundToLong
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Sync check: a finished video read back with ffprobe against the length it was made for. The picture must have
 * `round(total × fps)` ±1 frames, the sound must last the total ±1 frame, and the sound must start within 2 frames of
 * the picture. A check that fails is recorded ([RenderResult.syncCheck]) and shown as a warning; the export is never
 * blocked.
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class SyncCheck(
    val status: Status,
    val expectedFrames: Long,
    val frames: Long,
    /** The length the video was made for. */
    val totalMs: Long,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val audioMs: Long? = null,
    /** Sound start − picture start. */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val startDiffMs: Long? = null,
    /** The largest drift the probes measured inside the video; null = not measured. */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val maxDriftMs: Long? = null,
) {
    @Serializable
    enum class Status {
        @SerialName("PASS") PASS,
        @SerialName("WARN") WARN,
    }

    val warns: Boolean get() = status == Status.WARN

    companion object {
        /**
         * [s] against [totalMs] at [fps] (the output's rate; null = the file's own). Null when the file has no
         * picture or no rate, so nothing can be said.
         */
        fun of(s: StreamTimes, totalMs: Long, fps: Double?): SyncCheck? {
            val rate = fps?.takeIf { it > 0 } ?: s.fps?.takeIf { it > 0 } ?: return null
            val frameMs = 1000.0 / rate
            val expected = (totalMs * rate / 1000).roundToLong()
            val frames = s.frames ?: s.videoMs?.let { (it * rate / 1000).roundToLong() } ?: return null
            val diff = if (s.audioStartMs != null && s.videoStartMs != null) s.audioStartMs - s.videoStartMs else null
            val ok = abs(frames - expected) <= 1 &&
                (s.audioMs == null || abs(s.audioMs - totalMs) <= frameMs + 1) &&
                (diff == null || abs(diff) <= 2 * frameMs + 1)
            return SyncCheck(if (ok) Status.PASS else Status.WARN, expected, frames, totalMs, s.audioMs, diff)
        }
    }
}
