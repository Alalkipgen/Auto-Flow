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

    /** One output frame in ms, from the planned length and frame count. */
    private val frameMs: Double get() = if (expectedFrames > 0) totalMs.toDouble() / expectedFrames else 0.0

    /** The checks at the video's ends: frame count, the sound's length and where it starts. */
    val endsOk: Boolean get() = abs(frames - expectedFrames) <= 1 &&
        (audioMs == null || abs(audioMs - totalMs) <= frameMs + 1) &&
        (startDiffMs == null || abs(startDiffMs) <= 2 * frameMs + 1)

    /** A drift probe inside the video found the picture more than 2 frames from where it was planned. */
    val drifted: Boolean get() = (maxDriftMs ?: 0) > 2 * frameMs + 1

    /** This check with the drift probes' largest drift [ms] (null = none could tell). */
    fun withDrift(ms: Long?): SyncCheck = copy(maxDriftMs = ms).judged()

    private fun judged(): SyncCheck = copy(status = if (endsOk && !drifted) Status.PASS else Status.WARN)

    companion object {
        /**
         * [s] against [totalMs] at [fps] (the output's rate; null = the file's own). Null when the file has no
         * picture or no rate, so nothing can be said.
         */
        fun of(s: StreamTimes, totalMs: Long, fps: Double?): SyncCheck? {
            val rate = fps?.takeIf { it > 0 } ?: s.fps?.takeIf { it > 0 } ?: return null
            val expected = (totalMs * rate / 1000).roundToLong()
            val frames = s.frames ?: s.videoMs?.let { (it * rate / 1000).roundToLong() } ?: return null
            val diff = if (s.audioStartMs != null && s.videoStartMs != null) s.audioStartMs - s.videoStartMs else null
            return SyncCheck(Status.PASS, expected, frames, totalMs, s.audioMs, diff).judged()
        }
    }
}
