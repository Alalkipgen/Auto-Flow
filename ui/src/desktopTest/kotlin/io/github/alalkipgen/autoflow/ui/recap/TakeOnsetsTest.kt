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

/**
 * Take onset: takes saved without it are measured once from their WAV and saved; measured takes stay as they are. A
 * shown project measures them in memory: the preview gets the lead the first render will cut, and only the next save
 * writes it.
 */
class TakeOnsetsTest {
    private val fs = InMemoryFileSystem()
    private val store = ProjectStore(fs)
    private val current = CurrentProject()
    private val session = ProjectSession(fs, store, ProjectIndex(fs, "/h/projects.json"), current)
    private val dir = "/p/R.autoflow"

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

    /** A Recap project with one take saved without its onset, open. */
    private fun openOld(): io.github.alalkipgen.autoflow.core.model.Project {
        val p = (store.create(dir, "R", Mode.MOVIE_RECAP) as CoreResult.Ok).value
        val audio = (ArtifactStore(fs, dir).put(wav, ArtifactKind.AUDIO, "wav") as CoreResult.Ok).value.id
        val saved = (store.save(dir, p.copy(recap = RecapV2(rightsConfirmed = true,
            takes = listOf(BlockTake("b1", audio, TakeSource.TTS, durationMs = 1_000, spokenHash = "h"))))) as CoreResult.Ok).value
        current.set(io.github.alalkipgen.autoflow.ui.projects.OpenProject(dir, saved))
        return saved
    }

    private fun shownTake() = current.state.value!!.project.recap!!.takes.single()
    private fun savedTake() = session.projectAt(dir)!!.recap!!.takes.single()

    @Test fun aShownProjectGetsItsOnsetsInMemoryAndTheNextSaveWritesThem() {
        val p = openOld()
        val file = fs.read("$dir/project.json")
        session.rememberOnsets(dir, p.id, TakeOnsets.measure(fs, dir, p.recap!!.takes))
        assertEquals(300L to 500L, shownTake().let { it.leadMs to it.spokenMs }, "shown at once")
        assertContentEquals(file, fs.read("$dir/project.json"), "nothing written")
        assertNull(savedTake().speechMs)

        // A save that reads the file again keeps them on screen and writes them.
        session.update(dir, p.id) { it.copy(name = "R2") }
        assertEquals(300L to 500L, savedTake().let { it.leadMs to it.spokenMs })
        assertEquals(savedTake(), shownTake())
    }

    @Test fun thePreviewHasTheLeadTheFirstRenderCuts() {
        val p = openOld()
        session.rememberOnsets(dir, p.id, TakeOnsets.measure(fs, dir, p.recap!!.takes))
        val preview = shownTake()
        assertTrue(TakeOnsets.scan(session, fs, dir, p.id), "the render's own measure")
        assertEquals(preview, savedTake())
        assertEquals(preview, shownTake())
    }

    @Test fun theFirstRenderSavesTheOnsetsTheEditorShowsAndTheSecondWritesNothing() {
        val p = openOld()
        session.rememberOnsets(dir, p.id, TakeOnsets.measure(fs, dir, p.recap!!.takes))
        val preview = shownTake()
        val frames = io.github.alalkipgen.autoflow.ui.export.RecapFrames(session,
            io.github.alalkipgen.autoflow.ui.settings.SettingsStore(fs, "/h/settings.json"), fs)
        // The shown project already has the onset; the saved file has none, so the render saves it.
        assertEquals(preview, frames.withOnsets(current.state.value!!).project.recap!!.takes.single())
        assertEquals(preview, savedTake(), "the first render saves what the preview showed")
        val file = fs.read("$dir/project.json")
        frames.withOnsets(current.state.value!!)
        assertContentEquals(file, fs.read("$dir/project.json"), "a second render writes nothing")
    }

    @Test fun theRecapEditorMeasuresOffTheMainThreadWithoutWriting() = kotlinx.coroutines.test.runTest {
        openOld()
        val file = fs.read("$dir/project.json")
        val m = RecapModel(session, fs, null, null, this)
        repeat(2_000) {
            if (shownTake().speechMs != null) return@repeat
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { kotlinx.coroutines.delay(5) }
            testScheduler.runCurrent()
        }
        assertEquals(300L to 500L, shownTake().let { it.leadMs to it.spokenMs })
        assertEquals(300L, m.state.value.recap!!.takes.single().leadMs, "the editor's state has it")
        assertContentEquals(file, fs.read("$dir/project.json"), "opening writes nothing")
    }
}
