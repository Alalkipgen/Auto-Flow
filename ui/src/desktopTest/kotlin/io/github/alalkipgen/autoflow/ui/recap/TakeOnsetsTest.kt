package io.github.alalkipgen.autoflow.ui.recap

import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.model.ArtifactKind
import io.github.alalkipgen.autoflow.core.model.Mode
import io.github.alalkipgen.autoflow.core.recap.BlockTake
import io.github.alalkipgen.autoflow.core.recap.RecapV2
import io.github.alalkipgen.autoflow.core.recap.TakeSource
import io.github.alalkipgen.autoflow.core.store.ArtifactStore
import io.github.alalkipgen.autoflow.core.store.ProjectStore
import io.github.alalkipgen.autoflow.media.audio.PcmWav
import io.github.alalkipgen.autoflow.ui.projects.CurrentProject
import io.github.alalkipgen.autoflow.ui.projects.ProjectIndex
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import kotlin.test.*

/** Take onset: takes saved without it are measured once from their WAV and saved; measured takes stay as they are. */
class TakeOnsetsTest {
    private val fs = InMemoryFileSystem()
    private val store = ProjectStore(fs)
    private val session = ProjectSession(fs, store, ProjectIndex(fs, "/h/projects.json"), CurrentProject())

    /** 1 s at 16 kHz: 300 ms of silence, 500 ms of voice, then silence. */
    private val wav = PcmWav.encode(16_000, FloatArray(16_000) { if (it in 4_800 until 12_800) 0.5f else 0f })

    @Test fun anUnmeasuredTakeGetsItsLeadAndSpeechOnce() {
        val p = (store.create("/p/R.autoflow", "R", Mode.MOVIE_RECAP) as CoreResult.Ok).value
        val audio = (ArtifactStore(fs, "/p/R.autoflow").put(wav, ArtifactKind.AUDIO, "wav") as CoreResult.Ok).value.id
        val old = BlockTake("b1", audio, TakeSource.TTS, durationMs = 1_000, spokenHash = "h")
        val done = old.copy(block = "b2", leadMs = 10, speechMs = 900)
        store.save("/p/R.autoflow", p.copy(recap = RecapV2(rightsConfirmed = true, takes = listOf(old, done))))
        assertTrue(TakeOnsets.scan(session, fs, "/p/R.autoflow", p.id))
        val takes = session.projectAt("/p/R.autoflow")!!.recap!!.takes
        assertEquals(listOf(300L to 500L, 10L to 900L), takes.map { it.leadMs to it.spokenMs })
        // Nothing left to measure.
        assertFalse(TakeOnsets.scan(session, fs, "/p/R.autoflow", p.id))
        // A file that is not a WAV keeps the whole take.
        assertEquals(0L to 1_000L, TakeOnsets.measured(old, byteArrayOf(1, 2, 3)).let { it.leadMs to it.spokenMs })
    }
}
