package io.github.alalkipgen.autoflow.ui.recap

import io.github.alalkipgen.autoflow.ai.fake.FakeTtsProvider
import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.model.Mode
import io.github.alalkipgen.autoflow.core.recap.FitStatus
import io.github.alalkipgen.autoflow.core.recap.Look
import io.github.alalkipgen.autoflow.core.recap.Recap
import io.github.alalkipgen.autoflow.core.recap.RecapV2
import io.github.alalkipgen.autoflow.core.recap.RecapFit
import io.github.alalkipgen.autoflow.core.recap.RecapMovie
import io.github.alalkipgen.autoflow.core.recap.RecapScene
import io.github.alalkipgen.autoflow.core.store.ProjectStore
import io.github.alalkipgen.autoflow.media.render.BatteryReader
import io.github.alalkipgen.autoflow.media.render.BatteryReading
import io.github.alalkipgen.autoflow.core.recap.ExportQuality
import io.github.alalkipgen.autoflow.media.render.Quality
import io.github.alalkipgen.autoflow.media.render.RenderJob
import io.github.alalkipgen.autoflow.media.render.RenderQueue
import io.github.alalkipgen.autoflow.media.render.RenderState
import io.github.alalkipgen.autoflow.core.ondevice.ModelFetch
import io.github.alalkipgen.autoflow.core.ondevice.ModelFile
import io.github.alalkipgen.autoflow.core.ondevice.ModelFiles
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceCatalog
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModel
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModelStore
import io.github.alalkipgen.autoflow.media.audio.VoiceRemovalJob
import io.github.alalkipgen.autoflow.ui.export.ExportModel
import io.github.alalkipgen.autoflow.ui.i18n.UiNotice
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.ondevice.VoiceRemovals
import io.github.alalkipgen.autoflow.ui.projects.CurrentProject
import io.github.alalkipgen.autoflow.ui.projects.OpenProject
import io.github.alalkipgen.autoflow.ui.projects.ProjectIndex
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import io.github.alalkipgen.autoflow.ui.settings.SettingsStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest

/** Movie Recap slice (d): fit-check settings and the recap render from the Export screen. */
class RecapExportTest {
    private val fs = InMemoryFileSystem()
    private val store = ProjectStore(fs)
    private val current = CurrentProject()
    private val session = ProjectSession(fs, store, ProjectIndex(fs, "/h/projects.json"), current)
    private val settings = SettingsStore(fs, "/a/settings.json")
    private val tts = FakeTtsProvider()
    private val dir = "/p/R.autoflow"

    private class Queue : RenderQueue {
        val jobs = mutableListOf<RenderJob>()
        val states = mutableMapOf<String, MutableStateFlow<RenderState>>()
        override fun enqueue(job: RenderJob): String { jobs += job; return "job${jobs.size}" }
        override fun observe(id: String): Flow<RenderState> = states.getOrPut(id) { MutableStateFlow(RenderState.Queued) }
        override fun cancel(id: String) {}
    }

    private val queue = Queue()

    private fun recap() = current.state.value!!.project.recap!!

    private fun recapModel(scope: kotlinx.coroutines.CoroutineScope) = RecapModel(session, fs, null, null, scope, tts = tts)

    private fun exportModel(scope: kotlinx.coroutines.CoroutineScope) =
        ExportModel(session, settings, fs, queue, null, BatteryReader { BatteryReading(80, charging = true) }, scope)

    private fun open(m: RecapModel) {
        val p = (store.create(dir, "R", Mode.MOVIE_RECAP) as CoreResult.Ok).value
        val scenes = listOf(RecapScene(0, 4_000, picked = true), RecapScene(4_000, 9_000, picked = true))
        current.set(OpenProject(dir, p.copy(recap = RecapV2(rightsConfirmed = true, movie = RecapMovie("source/movie.mp4", 9, 9_000), scenes = scenes))))
        m.refresh()
        assertTrue(m.writeManually())
        m.saveSegment(0, "ကောင်လေး စောင့်နေတယ်")
        m.saveSegment(1, "သူငယ်ချင်း ရောက်လာတယ်")
    }

    @Test
    fun fitSettingsAreSaved() = runTest {
        val m = recapModel(this)
        open(m)
        m.setMovieVolume(0.0)
        assertEquals(0.0, recap().movieVolume)
        m.toggleLook(Look.WARM)
        m.toggleLook(Look.MIRROR)
        assertEquals(listOf(Look.MIRROR, Look.WARM), recap().looks, "fixed order")
        m.toggleLook(Look.WARM)
        assertEquals(listOf(Look.MIRROR), recap().looks)
        m.setBurnCaptions(false)
        assertFalse(recap().burnCaptions)
    }

    @Test
    fun exportWaitsForAVoiceThenRendersTheRecap() = runTest {
        val m = recapModel(this)
        open(m)
        val e = exportModel(backgroundScope)
        val waiting = assertNotNull(e.state.value.recap)
        assertEquals("Approve the script first", waiting.blocker)
        assertFalse(e.state.value.canRender)
        e.render(Quality.PREVIEW)
        assertTrue(queue.jobs.isEmpty())

        assertTrue(m.approveScript())
        m.speak(0)!!.join()
        // v2 rows: by block id, the take that plays.
        val rows = RecapFit.rows(recap(), m.state.value.story!!)
        assertEquals(FitStatus.NO_VOICE, rows[1].status)
        assertEquals(io.github.alalkipgen.autoflow.ui.i18n.My.NO_VOICE, rows[1].label(io.github.alalkipgen.autoflow.ui.i18n.UiLanguage.BURMESE))
        assertTrue(fitFooter(recap(), rows, io.github.alalkipgen.autoflow.ui.i18n.UiLanguage.BURMESE).endsWith("· 2 ခုအနက် 1 ခု အသံပါ"))

        e.refresh()
        val ready = assertNotNull(e.state.value.recap)
        assertNull(ready.blocker)
        assertEquals(2, ready.segments)
        assertEquals(1, ready.voiced)
        assertTrue(e.state.value.canRender)

        e.render(Quality.EXPORT)
        val job = queue.jobs.single()
        assertEquals("exports/export", job.outputName)
        assertEquals(listOf("source/movie.mp4", "source/movie.mp4"), job.graph.clips.map { it.source })
        val cue = job.graph.voice!!.cues.single()
        assertTrue(cue.file.startsWith("artifacts/"), cue.file)
        assertEquals(RecapFit.LEAD_MS, cue.startMs)
        assertTrue(job.graph.overlays.isEmpty(), "no Burmese font set: .srt only")
        assertTrue(job.srt!!.contains("ကောင်လေး စောင့်နေတယ်"))
        assertNull(current.state.value!!.project.timeline, "a recap does not replace the music-video timeline")
    }

    /**
     * Remove the movie's voices runs the `voice-removal` task first, then the recap reads its music &
     * effects as the movie's sound; where removal cannot run, the movie keeps its own sound and the run says why.
     */
    /** Voice removal on this device, with its models not downloaded yet (download() fetches fake files). */
    private fun removals(scope: kotlinx.coroutines.CoroutineScope): VoiceRemovals {
        val sha = "b".repeat(64)
        val catalog = OnDeviceCatalog(models = listOf(
            OnDeviceModel("spleeter", OnDeviceModel.SEPARATION, files = listOf(ModelFile("vocals.int8.onnx", "https://x/v", 4, sha),
                ModelFile("accompaniment.int8.onnx", "https://x/a", 4, sha))),
            OnDeviceModel("uvr", OnDeviceModel.SEPARATION, files = listOf(ModelFile("UVR_MDXNET_9482.onnx", "https://x/u", 6, sha))),
            OnDeviceModel("vad", OnDeviceModel.VAD, files = listOf(ModelFile("silero_vad.onnx", "https://x/s", 2, sha)))))
        val files = object : ModelFiles {
            override suspend fun download(url: String, to: String, bytes: Long, sha256: String, progress: (Long) -> Unit): ModelFetch {
                fs.writeDurably(to, ByteArray(bytes.toInt())); return ModelFetch.Done
            }
            override fun deleteDir(dir: String) = true
        }
        return VoiceRemovals(OnDeviceModelStore(fs, "/app/models", files), { catalog }, null, scope)
    }

    /**
     * The recap render follows its voice removal whichever project is open when the removal ends, and a render started in
     * another project meanwhile does not stop it.
     */
    @Test
    fun theRecapRenderStartsAfterItsVoiceRemovalEvenFromAnotherProject() = runTest {
        val m = recapModel(this)
        open(m)
        assertTrue(m.approveScript())
        m.speak(0)!!.join()
        m.setAudio { it.copy(removeVoices = true) }
        val removals = removals(backgroundScope)
        removals.download()!!.join()
        val e = ExportModel(session, settings, fs, queue, null, BatteryReader { BatteryReading(80, charging = true) }, backgroundScope, removals = removals)
        e.render(Quality.EXPORT)
        val removalId = "job${queue.jobs.size}"
        assertNotNull(queue.jobs.last().mediaTask)
        testScheduler.runCurrent()

        // Another project is opened and renders while the removal runs.
        val other = "/p/Other.autoflow"
        val mv = (store.create(other, "Other", Mode.MUSIC_VIDEO) as CoreResult.Ok).value
        current.set(OpenProject(other, mv))
        val video = (session.artifacts()!!.put(byteArrayOf(1, 2, 3), io.github.alalkipgen.autoflow.core.model.ArtifactKind.VIDEO, "mp4", 1) as CoreResult.Ok).value.id
        session.save(mv.copy(shots = listOf(io.github.alalkipgen.autoflow.core.model.Shot(1, 0, 4_000, acceptedVideo = video))))
        e.refresh()
        assertNull(e.state.value.run)
        e.render(Quality.PREVIEW)
        val otherId = "job${queue.jobs.size}"
        assertEquals(other, e.state.value.run!!.projectDir)
        testScheduler.runCurrent()

        queue.states.getValue(removalId).value = RenderState.Done(queue.jobs[removalId.removePrefix("job").toInt() - 1].mediaTask!!.output, 1_000, 9_000, null)
        testScheduler.runCurrent()
        val recap = queue.jobs.last()
        assertEquals("exports/export", recap.outputName, "the recap render started with another project open")
        assertNull(recap.mediaTask)
        assertEquals(otherId, e.state.value.run!!.id, "the open project still shows its own run")

        current.set(OpenProject(dir, (store.open(dir) as CoreResult.Ok).value))
        e.refresh()
        val run = assertNotNull(e.state.value.run)
        assertEquals("job${queue.jobs.size}", run.id)
        assertFalse(run.removing)
        assertTrue(e.state.value.busy)
    }

    @Test
    fun removeVoicesRunsVoiceRemovalFirstThenTheRecapReadsItsMusic() = runTest {
        val m = recapModel(this)
        open(m)
        assertTrue(m.approveScript())
        m.speak(0)!!.join()
        m.setAudio { it.copy(removeVoices = true) }
        val battery = BatteryReader { BatteryReading(80, charging = true) }

        val plain = exportModel(backgroundScope)
        assertTrue(plain.state.value.recap!!.removeVoices)
        plain.render(Quality.EXPORT)
        assertNull(queue.jobs.single().graph.voice!!.clipsSound, "no engine: the movie's own sound")
        assertEquals(UiNotice(UiText.RECAP_REMOVE_NO_ENGINE), plain.state.value.run!!.removeFallback)

        val removals = removals(backgroundScope)
        val notYet = ExportModel(session, settings, fs, queue, null, battery, backgroundScope, removals = removals)
        notYet.render(Quality.EXPORT)
        assertEquals(UiNotice(UiText.RECAP_REMOVE_NO_MODELS), notYet.state.value.run!!.removeFallback)
        assertNull(queue.jobs.last().graph.voice!!.clipsSound)

        removals.download()!!.join()
        val e = ExportModel(session, settings, fs, queue, null, battery, backgroundScope, removals = removals)
        e.render(Quality.EXPORT)
        val task = assertNotNull(queue.jobs.last().mediaTask)
        assertEquals(VoiceRemovalJob.KIND, task.kind)
        assertEquals("source/movie.mp4", VoiceRemovalJob.parse(task.args)!!.source)
        val removalId = "job${queue.jobs.size}"
        assertTrue(e.state.value.run!!.removing && e.state.value.busy)
        testScheduler.runCurrent()
        queue.states.getValue(removalId).value = RenderState.Running(0.4, null)
        testScheduler.runCurrent()
        assertEquals(RenderState.Running(0.4, null), e.state.value.run!!.state)
        assertEquals("job${queue.jobs.size}", removalId, "the recap waits for the removal")

        queue.states.getValue(removalId).value = RenderState.Done(task.output, 1_000, 9_000, null)
        testScheduler.runCurrent()
        val recap = queue.jobs.last()
        assertNull(recap.mediaTask)
        assertEquals(task.output, recap.graph.voice!!.clipsSound, "the movie's sound is its music & effects")
        assertEquals("exports/export", recap.outputName)
        val run = e.state.value.run!!
        assertFalse(run.removing)
        assertNull(run.removeFallback)
        assertEquals(RenderState.Queued, run.state)
    }

    @Test
    fun setRecapQualitySavesAndUpdatesState() = runTest {
        val m = recapModel(this)
        open(m)
        val e = exportModel(backgroundScope)
        // default is AUTO
        assertEquals(ExportQuality.AUTO, e.state.value.recap?.quality)

        e.setRecapQuality(ExportQuality.P1080)
        assertEquals(ExportQuality.P1080, recap().quality)
        assertEquals(ExportQuality.P1080, e.state.value.recap?.quality)

        e.setRecapQuality(ExportQuality.P720)
        assertEquals(ExportQuality.P720, recap().quality)

        // label helper
        assertEquals("Auto", ExportModel.label(ExportQuality.AUTO))
        assertEquals("1080p", ExportModel.label(ExportQuality.P1080))
    }
}
