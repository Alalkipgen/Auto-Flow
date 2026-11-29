package io.github.alalkipgen.autoflow.ui.recap

import io.github.alalkipgen.autoflow.media.playback.MoviePhase
import io.github.alalkipgen.autoflow.media.playback.MovieRequest
import io.github.alalkipgen.autoflow.media.playback.MovieSnapshot
import kotlin.test.*

class OnVideoFramePrimeTest {
    private val request = MovieRequest(3500, 1)
    private fun snapshot(at: Long, phase: MoviePhase = MoviePhase.PLAYING) =
        MovieSnapshot(positionMs = at, durationMs = 10_000, phase = phase)

    @Test fun playingAndOldFramesCannotAcknowledgeTheQueuedSeek() {
        val prime = LayerEditFramePrime(request)
        assertFalse(prime.acceptsFrame(request))
        assertFalse(prime.observe(snapshot(80), request).acceptsFrame(request))
        assertFalse(prime.observe(snapshot(3499), request).acceptsFrame(request))
        assertFalse(prime.observe(snapshot(3500), request).acceptsFrame(request), "setTime can report its target before decoded pixels catch up")
        val acknowledged = prime.observe(snapshot(3501), request)
        assertFalse(acknowledged.acceptsFrame(request), "the source acknowledgement is not a decoded frame")
        assertTrue(acknowledged.delivered(request).acceptsFrame(request), "a subsequent warming frame may request Pause, never expose output")
        assertEquals(LayerEditFramePrime.Stage.PAUSING, acknowledged.pausing().stage)
    }

    @Test fun aNewSeekOrRateCannotReuseAnOldFrameAcknowledgement() {
        val prime = LayerEditFramePrime(request).observe(snapshot(3501), request).delivered(request)
        assertFalse(prime.acceptsFrame(request.copy(seekRevision = 2)))
        assertFalse(prime.acceptsFrame(request.copy(sourceMs = 6500)))
        assertFalse(prime.acceptsFrame(request.copy(rate = .8f)))
        val next = request.copy(sourceMs = 6500, seekRevision = 2)
        assertFalse(prime.observe(snapshot(3500), next).acceptsFrame(next))
        assertFalse(prime.observe(snapshot(6501), next).acceptsFrame(next), "a new request clears the old frame")
        assertTrue(prime.observe(snapshot(6501), next).delivered(next).acceptsFrame(next))
    }

    @Test fun onlyRealProgressCanFinishWarmingAndNoFrameCanFinishPausing() {
        for (phase in listOf(MoviePhase.OPENING, MoviePhase.PAUSED, MoviePhase.FAILED, MoviePhase.CLOSED)) {
            assertFalse(LayerEditFramePrime(request).observe(snapshot(3501, phase), request).acceptsFrame(request))
        }
        val pausing = LayerEditFramePrime(request).pausing()
        assertFalse(pausing.observe(snapshot(4001), request).acceptsFrame(request))
        assertFalse(pausing.isPaused(snapshot(4001)))
        assertTrue(pausing.isPaused(snapshot(4001, MoviePhase.PAUSED)))
    }

    @Test fun onlyAFreshMatchingPausedSeekFrameCanExposeOutput() {
        val next = request.copy(seekRevision = 2)
        val seeking = LayerEditFramePrime(request).pausing().seeking(next)
        assertFalse(seeking.acceptsFrame(next), "the warming frame must stay hidden")
        assertFalse(seeking.observe(snapshot(4000, MoviePhase.PAUSED), next).acceptsFrame(next))
        assertFalse(seeking.observe(snapshot(3500), next).acceptsFrame(next))
        val ready = seeking.observe(snapshot(3500, MoviePhase.PAUSED), next)
        assertFalse(ready.acceptsFrame(request), "the pre-pause seek revision is stale")
        assertFalse(ready.acceptsFrame(next), "the paused clock alone is not a newly decoded frame")
        assertTrue(ready.delivered(next).acceptsFrame(next), "only a newly delivered paused-seek frame completes the handshake")
    }

    @Test fun thePausedSeekBitmapMayArriveBeforeItsAcknowledgementSnapshot() {
        val seeking = LayerEditFramePrime(request, LayerEditFramePrime.Stage.SEEKING)
        val delivered = seeking.delivered(request)
        assertFalse(delivered.acceptsFrame(request), "the bitmap alone is not the paused-source acknowledgement")
        assertTrue(delivered.observe(snapshot(3500, MoviePhase.PAUSED), request).acceptsFrame(request))
        assertFalse(delivered.observe(snapshot(4000, MoviePhase.PAUSED), request).acceptsFrame(request))
        assertFalse(delivered.observe(snapshot(3500, MoviePhase.PAUSED), request.copy(seekRevision = 2)).acceptsFrame(request.copy(seekRevision = 2)))
    }

    @Test fun theOldPausedPictureShownAgainCannotCompleteThePausedSeek() {
        // D-134: libVLC can report the target while still showing the picture from before the seek.
        val next = request.copy(seekRevision = 2)
        val seeking = LayerEditFramePrime(request).pausing().seeking(next, stale = 7)
        val old = seeking.delivered(next, 7).observe(snapshot(3500, MoviePhase.PAUSED), next, 40)
        assertFalse(old.frameReceived)
        assertFalse(old.acceptsFrame(next), "the same picture as before the seek is not the seek's frame")
        assertTrue(old.delivered(next, 8).acceptsFrame(next), "a different picture is")
        assertTrue(seeking.delivered(next, null).frameReceived, "no print (no old picture to compare) keeps the old rule")
        assertTrue(LayerEditFramePrime(next, LayerEditFramePrime.Stage.SEEKING).delivered(next, 7).frameReceived)
        assertTrue(LayerEditFramePrime(request).delivered(request, 7).frameReceived, "only a paused seek compares pictures")
    }

    @Test fun aStillShotIsShownAfterHoldingAtTheTarget() {
        val seeking = LayerEditFramePrime(request, LayerEditFramePrime.Stage.SEEKING, stale = 7).delivered(request, 7)
        val paused = snapshot(3500, MoviePhase.PAUSED)
        val early = seeking.observe(paused, request, 600)
        assertFalse(early.acceptsHeldFrame(request, hasFrame = true))
        val held = early.observe(paused, request, 600)
        assertEquals(1_200, held.heldMs)
        assertTrue(held.acceptsHeldFrame(request, hasFrame = true))
        assertFalse(held.acceptsHeldFrame(request, hasFrame = false))
        assertEquals(0, held.observe(snapshot(4000, MoviePhase.PAUSED), request, 600).heldMs, "away from the target the wait restarts")
        val other = request.copy(seekRevision = 2)
        assertFalse(held.observe(paused, other, 600).acceptsHeldFrame(other, hasFrame = true), "a new seek waits again")
        assertFalse(LayerEditFramePrime(request).pausing().observe(paused, request, 5_000).acceptsHeldFrame(request, true))
    }

    @Test fun picturePrintsTellPicturesApart() {
        val a = androidx.compose.ui.graphics.ImageBitmap(4, 3)
        val b = androidx.compose.ui.graphics.ImageBitmap(4, 3)
        assertEquals(LayerEditFramePrime.print(a), LayerEditFramePrime.print(b))
        androidx.compose.ui.graphics.Canvas(b).drawRect(0f, 0f, 2f, 2f, androidx.compose.ui.graphics.Paint().apply { color = androidx.compose.ui.graphics.Color.Green })
        assertNotEquals(LayerEditFramePrime.print(a), LayerEditFramePrime.print(b))
        assertNotEquals(LayerEditFramePrime.print(a), LayerEditFramePrime.print(androidx.compose.ui.graphics.ImageBitmap(3, 4)))
    }

    @Test fun eofHoldRequiresTheRealTerminalFrameAndAnActualEofRequest() {
        val ended = snapshot(9960, MoviePhase.ENDED)
        assertFalse(LayerEditFramePrime(request).acceptsEndedFrame(ended, true))
        val tail = LayerEditFramePrime(request.copy(sourceMs = 9999))
        assertFalse(tail.acceptsEndedFrame(ended, false))
        assertFalse(tail.acceptsEndedFrame(snapshot(9999), true))
        assertFalse(tail.acceptsEndedFrame(ended.copy(durationMs = 0), true))
        assertTrue(tail.acceptsEndedFrame(ended, true))
    }
}