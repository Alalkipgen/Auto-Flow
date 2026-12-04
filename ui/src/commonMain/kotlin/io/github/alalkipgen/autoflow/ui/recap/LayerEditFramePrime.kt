package io.github.alalkipgen.autoflow.ui.recap

import io.github.alalkipgen.autoflow.media.playback.MoviePhase
import io.github.alalkipgen.autoflow.media.playback.MovieRequest
import io.github.alalkipgen.autoflow.media.playback.MovieSnapshot
import androidx.compose.ui.graphics.ImageBitmap
import kotlin.math.abs

/** UI-only handshake: PLAYING and setTime's reported target can both precede the new decoded pixels. */
internal data class LayerEditFramePrime(
    val request: MovieRequest,
    val stage: Stage = Stage.WARMING,
    val sourceAcknowledged: Boolean = false,
    val frameReceived: Boolean = false,
    /**
     * Paused seek, SEEKING: [print] of the paused picture from before the seek. The same picture again (a decoder showing its
     * old picture, or a copy taken before the seek reached it) is not the seek's frame.
     */
    val stale: Int? = null,
    /** Paused seek, SEEKING: how long the source has stood at the target with only [stale]-looking pictures. */
    val heldMs: Long = 0,
) {
    enum class Stage { WARMING, PAUSING, SEEKING }
    val warming get() = stage == Stage.WARMING

    fun observe(snapshot: MovieSnapshot, current: MovieRequest, elapsedMs: Long = 0): LayerEditFramePrime {
        val acknowledged = when (stage) {
            Stage.WARMING -> snapshot.phase == MoviePhase.PLAYING && snapshot.positionMs > current.sourceMs
            Stage.PAUSING -> false
            // Same paused-source contract already measured by DesktopMoviePlayerTest; not a test-window change.
            Stage.SEEKING -> snapshot.phase == MoviePhase.PAUSED && abs(snapshot.positionMs - current.sourceMs) < 250
        }
        val same = request == current
        return copy(request = current, sourceAcknowledged = acknowledged, frameReceived = frameReceived && same,
            heldMs = if (stage == Stage.SEEKING && acknowledged && same) heldMs + elapsedMs.coerceAtLeast(0) else 0)
    }

    // Warming frames are NEVER exposed: first pause the working decoder, then issue a fresh paused seek.
    // A paused seek can deliver its only bitmap BEFORE the next 40 ms snapshot; accept either event order.
    fun delivered(current: MovieRequest, print: Int? = null): LayerEditFramePrime {
        val fresh = stage != Stage.SEEKING || stale == null || print == null || print != stale
        return if (request == current) { if (fresh) copy(frameReceived = true) else this }
        else copy(request = current, sourceAcknowledged = false, frameReceived = fresh, heldMs = 0)
    }
    fun acceptsFrame(current: MovieRequest) = sourceAcknowledged && frameReceived && request == current
    /** A target that really looks like the paused picture (a still shot): shown after [HOLD_MS] at the target. */
    fun acceptsHeldFrame(current: MovieRequest, hasFrame: Boolean) =
        stage == Stage.SEEKING && hasFrame && sourceAcknowledged && request == current && heldMs >= HOLD_MS
    fun pausing() = copy(stage = Stage.PAUSING, sourceAcknowledged = false, frameReceived = false)
    fun isPaused(snapshot: MovieSnapshot) = stage == Stage.PAUSING && snapshot.phase == MoviePhase.PAUSED
    fun seeking(current: MovieRequest, stale: Int? = null) = LayerEditFramePrime(current, Stage.SEEKING, stale = stale)

    // A fitted EOF hold has no subsequent frame after ENDED; its real terminal frame is the requested one.
    fun acceptsEndedFrame(snapshot: MovieSnapshot, hasFrame: Boolean) = hasFrame &&
        snapshot.phase == MoviePhase.ENDED && snapshot.durationMs > 0 && request.sourceMs >= snapshot.durationMs - 1

    companion object {
        /** Longer than the desktop decoder's own re-seeks (3 × 300 ms) before a same-looking picture is trusted. */
        const val HOLD_MS = 1_200L

        /** Size and pixels of a decoded picture, for the [stale] comparison (only read while a paused seek waits). */
        fun print(bitmap: ImageBitmap): Int {
            val pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.readPixels(pixels)
            return 31 * (31 * bitmap.width + bitmap.height) + pixels.contentHashCode()
        }
    }
}
