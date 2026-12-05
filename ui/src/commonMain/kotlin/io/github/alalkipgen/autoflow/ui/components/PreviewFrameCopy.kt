package io.github.alalkipgen.autoflow.ui.components

/**
 * Decides when the Android preview copies the player's picture out of its TextureView: only when a new frame has
 * arrived (the SurfaceTexture frame time changed) or the copy size changed, not 25 times a second while paused.
 *
 * Some phones report no frame time (0). Then it copies while playing, and for a few more checks after the
 * position moved, because the frame after a seek can arrive a little later than the new position.
 */
internal class PreviewFrameCopy {
    private var lastStamp: Long? = null
    private var lastWidth = -1
    private var lastHeight = -1
    private var lastPositionMs: Long? = null
    private var lateCopies = 0

    /**
     * True when a copy is due now. [wanted]: someone shows the frames; [available]: the TextureView has its surface;
     * [stamp]: `SurfaceTexture.timestamp` (null or 0 when unknown); [width] × [height]: the copy size.
     */
    fun shouldCopy(wanted: Boolean, available: Boolean, stamp: Long?, width: Int, height: Int, playing: Boolean, positionMs: Long): Boolean {
        if (!wanted || !available) return false
        val resized = width != lastWidth || height != lastHeight
        lastWidth = width
        lastHeight = height
        if (positionMs != lastPositionMs) {
            lastPositionMs = positionMs
            lateCopies = LATE_FRAME_COPIES
        }
        if (stamp != null && stamp != 0L) {
            val fresh = stamp != lastStamp
            lastStamp = stamp
            return fresh || resized
        }
        if (playing || resized) return true
        if (lateCopies > 0) {
            lateCopies--
            return true
        }
        return false
    }

    companion object {
        /** Copies after the position moved, on a phone without frame times. */
        const val LATE_FRAME_COPIES = 3
    }
}
