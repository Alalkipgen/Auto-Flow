package io.github.alalkipgen.autoflow.ui.recap

import io.github.alalkipgen.autoflow.core.ondevice.ModelState
import io.github.alalkipgen.autoflow.core.ondevice.SpeechShare
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/** The share of speech heard on the device — six spans, no sound = 0 %, and never a model download. */
class SpeechShareCheckTest {
    @Test fun theVadHearsSixSpansSpreadOverTheFilm() = runBlocking {
        val f = SpeechShareFake(share = 0.1)
        assertEquals(0.1, f.check.share("/p/movie.mp4", 600_000, hasAudio = true, "/p/.cache")!!, 1e-9)
        assertEquals(SpeechShare.spans(600_000), f.read)
        f.share = 0.6
        assertEquals(0.6, f.check.share("/p/movie.mp4", 600_000, hasAudio = true, "/p/.cache")!!, 1e-9)
    }

    @Test fun aFilmWithNoSoundIsNoSpeechWithNoVad() = runBlocking {
        val f = SpeechShareFake(vadReady = false)
        assertEquals(0.0, f.check.share("/p/movie.mp4", 600_000, hasAudio = false, "/p/.cache"))
        assertTrue(f.read.isEmpty())
        assertEquals(0, f.downloads)
    }

    @Test fun withoutTheVadModelNothingIsHeardAndNothingIsDownloaded() = runBlocking {
        val f = SpeechShareFake(vadReady = false)
        assertNull(f.check.share("/p/movie.mp4", 600_000, hasAudio = true, "/p/.cache"))
        assertTrue(f.read.isEmpty(), "no span is read")
        assertEquals(0, f.downloads, "no model is fetched for a suggestion")
        assertTrue(f.store.state(f.vad) != ModelState.READY)
    }

    @Test fun aSpanThatCannotBeReadGivesNoShare() = runBlocking {
        val f = SpeechShareFake()
        f.fail = true
        assertNull(f.check.share("/p/movie.mp4", 600_000, hasAudio = true, "/p/.cache"))
        assertEquals(1, f.read.size, "it stops at the first span not read")
        assertNull(SpeechShareFake().check.share("/p/movie.mp4", 0, hasAudio = true, "/p/.cache"), "no length, nothing to hear")
    }

    @Test fun aVadThatCannotLoadGivesNoShareInsteadOfAnError() = runBlocking {
        val f = SpeechShareFake()
        f.vadFails = true
        assertNull(f.check.share("/p/movie.mp4", 600_000, hasAudio = true, "/p/.cache"))
        assertTrue(f.read.isEmpty(), "no span is read without a VAD")
    }
}
