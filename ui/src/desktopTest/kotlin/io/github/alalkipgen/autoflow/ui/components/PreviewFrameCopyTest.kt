package io.github.alalkipgen.autoflow.ui.components

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The Android preview copies the TextureView picture only for a new frame, not 25 times a second while paused. */
class PreviewFrameCopyTest {
    private fun PreviewFrameCopy.check(stamp: Long?, playing: Boolean = false, positionMs: Long = 1_000, width: Int = 640, height: Int = 360) =
        shouldCopy(wanted = true, available = true, stamp = stamp, width = width, height = height, playing = playing, positionMs = positionMs)

    @Test
    fun aPausedPreviewCopiesTheSameFrameOnlyOnce() {
        val copies = PreviewFrameCopy()
        val results = List(25) { copies.check(stamp = 5_000_000) }
        assertEquals(listOf(true) + List(24) { false }, results, "one second paused = one copy, not 25")
    }

    @Test
    fun everyNewFrameIsCopied() {
        val copies = PreviewFrameCopy()
        assertTrue(copies.check(stamp = 1_000, playing = true, positionMs = 0))
        assertTrue(copies.check(stamp = 41_000, playing = true, positionMs = 40))
        assertFalse(copies.check(stamp = 41_000, playing = true, positionMs = 40), "no new frame yet")
        assertTrue(copies.check(stamp = 81_000, playing = true, positionMs = 80))
    }

    @Test
    fun aFrameArrivingAfterASeekWhilePausedIsCopied() {
        val copies = PreviewFrameCopy()
        assertTrue(copies.check(stamp = 1_000, positionMs = 1_000))
        assertFalse(copies.check(stamp = 1_000, positionMs = 9_000), "the seek's frame has not arrived yet")
        assertTrue(copies.check(stamp = 9_000_000, positionMs = 9_000))
        assertFalse(copies.check(stamp = 9_000_000, positionMs = 9_000))
    }

    @Test
    fun aNewCopySizeCopiesAgain() {
        val copies = PreviewFrameCopy()
        assertTrue(copies.check(stamp = 1_000))
        assertTrue(copies.check(stamp = 1_000, width = 360, height = 640))
        assertFalse(copies.check(stamp = 1_000, width = 360, height = 640))
    }

    @Test
    fun nothingIsCopiedWhenNobodyShowsItOrTheSurfaceIsNotReady() {
        val copies = PreviewFrameCopy()
        assertFalse(copies.shouldCopy(wanted = false, available = true, stamp = 1, width = 640, height = 360, playing = true, positionMs = 0))
        assertFalse(copies.shouldCopy(wanted = true, available = false, stamp = 1, width = 640, height = 360, playing = true, positionMs = 0))
        assertTrue(copies.check(stamp = 1), "the first frame once both are ready")
    }

    /** Some phones always report 0 as the frame time: copy while playing and a few times after the position moved. */
    @Test
    fun withoutFrameTimesItCopiesWhilePlayingAndJustAfterASeek() {
        val copies = PreviewFrameCopy()
        assertEquals(List(5) { true }, List(5) { copies.check(stamp = 0, playing = true, positionMs = it * 40L)})
        val paused = List(6) { copies.check(stamp = 0, positionMs = 200) }
        assertEquals(List(PreviewFrameCopy.LATE_FRAME_COPIES) { true } + List(6 - PreviewFrameCopy.LATE_FRAME_COPIES) { false }, paused,
            "a few copies for the late frame, then it stops while paused")
        assertTrue(copies.check(stamp = null, positionMs = 30_000), "a seek while paused copies again")
        assertEquals(List(PreviewFrameCopy.LATE_FRAME_COPIES - 1) { true } + false,
            List(PreviewFrameCopy.LATE_FRAME_COPIES) { copies.check(stamp = null, positionMs = 30_000) })
    }
}
