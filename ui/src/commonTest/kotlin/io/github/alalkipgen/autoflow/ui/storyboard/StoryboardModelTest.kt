package io.github.alalkipgen.autoflow.ui.storyboard

import io.github.alalkipgen.autoflow.ai.fake.FakeTextProvider
import io.github.alalkipgen.autoflow.ai.storyboard.StoryboardGenerator
import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.model.Mode
import io.github.alalkipgen.autoflow.core.model.ProjectSettings
import io.github.alalkipgen.autoflow.core.store.ProjectStore
import io.github.alalkipgen.autoflow.core.workflow.SongBeats
import io.github.alalkipgen.autoflow.ui.i18n.UiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.UiNotice
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.projects.CurrentProject
import io.github.alalkipgen.autoflow.ui.projects.OpenProject
import io.github.alalkipgen.autoflow.ui.projects.ProjectIndex
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

class StoryboardModelTest {
    private val fs = InMemoryFileSystem()
    private val store = ProjectStore(fs)
    private val current = CurrentProject()
    private val session = ProjectSession(fs, store, ProjectIndex(fs, "/h/projects.json"), current)
    private val service = StoryboardService(session, StoryboardGenerator(FakeTextProvider()))

    private suspend fun TestScope.model(): Pair<StoryboardModel, StoryboardJobs> {
        val dir = "/p/Rain.autoflow"
        val p = (store.create(dir, "Rain", Mode.MUSIC_VIDEO, ProjectSettings(durationMs = 30_000, clipMs = 8_000)) as CoreResult.Ok).value
        current.set(OpenProject(dir, p))
        session.writeLyrics("မိုးတွေရွာနေတယ်")
        service.generateAll()
        val jobs = StoryboardJobs(service, backgroundScope)
        return StoryboardModel(session, service, jobs) to jobs
    }

    @Test
    fun cardsShowTimecodesScenesVersionsAndApprovals() = runTest {
        val (m, _) = model()
        val s = m.state.first()
        assertEquals("Rain", s.projectName)
        assertEquals(listOf("0:00–0:08", "0:08–0:16", "0:16–0:24", "0:24–0:30"), s.cards.map { it.timecode })
        assertTrue(s.cards.all { it.spec!!.sceneMy.isNotBlank() && it.tag == "v1" && !it.approved && !it.stale && !it.hasDownstream })
        assertEquals(listOf("v1"), s.versions.map { it.label })

        assertTrue(m.approve(2))
        assertEquals(listOf(false, true, false, false), m.current().cards.map { it.approved })
        assertTrue(m.approveAll())
        assertEquals(4, m.current().approvedCount)

        assertTrue(m.edit(3) { it.copy(sceneMy = "ကော်ဖီဆိုင်ထဲမှာ") })
        val edited = m.current().cards[2]
        assertEquals("ကော်ဖီဆိုင်ထဲမှာ", edited.spec!!.sceneMy)
        assertEquals("v1 · edited", edited.tag)
        assertFalse(edited.approved, "a changed spec needs approval again")
        assertNull(m.message.value)
        assertFalse(m.edit(9) { it }, "unknown shot")
        // Said in the UI language when it is shown, not kept as English text.
        assertEquals(UiText.STORYBOARD_NO_SCENE.text(UiLanguage.ENGLISH), m.message.value?.message(UiLanguage.ENGLISH))
        assertEquals(UiText.STORYBOARD_NO_SCENE.text(UiLanguage.BURMESE), m.message.value?.message(UiLanguage.BURMESE))
    }

    @Test
    fun aiActionsRunAsJobsAndVersionsCanBeSwitched() = runTest {
        val (m, jobs) = model()
        val v1 = m.current().versions.single().id
        assertTrue(m.regenerate(1, keepScene = false))
        assertEquals(StoryboardModel.regenerateLabel(1), jobs.state.value.running)
        assertEquals("Regenerating shot #01", jobs.state.value.running)
        runCurrent()
        assertEquals(StoryboardResult.Done, jobs.state.value.last)

        val p = session.open!!.project
        session.save(p.copy(settings = p.settings.copy(durationMs = 16_000)))
        assertTrue(m.regenerateAll())
        runCurrent()
        val s = m.current()
        assertEquals(listOf("v1", "v2"), s.versions.map { it.label })
        assertTrue(s.versions[1].current)
        assertTrue(s.cards.all { it.tag == "v2" })

        assertEquals(2, s.cards.size)
        assertTrue(m.switchVersion(v1))
        assertTrue(m.current().versions[0].current)
        assertEquals(4, m.current().cards.size)
        assertTrue(m.current().cards.all { it.tag == "v1" })
        // A refusal from the service is said in the UI language too.
        assertFalse(m.switchVersion(io.github.alalkipgen.autoflow.core.model.ArtifactId("sb-gone")))
        assertEquals(UiText.STORYBOARD_VERSION_UNKNOWN.text(UiLanguage.BURMESE), m.message.value?.message(UiLanguage.BURMESE))
    }

    @Test
    fun quickActionsWaitForARunningJob() = runTest {
        val (m, jobs) = model()
        jobs.run("Regenerating shot #02", notice = UiNotice(UiText.REGENERATING_SHOT, "n" to 2)) { awaitCancellation() }
        assertFalse(m.approveAll())
        for (language in UiLanguage.entries) assertEquals(
            UiText.STORYBOARD_WAIT_FOR_JOB.text(language, "job" to UiText.REGENERATING_SHOT.text(language, "n" to 2)),
            m.message.value?.message(language), language.code)
        assertEquals("ဒါ အရင် ပြီးအောင် စောင့်ပါ: Shot 2 ပြန်ထုတ်နေသည်", m.message.value?.message(UiLanguage.BURMESE))
        assertEquals(0, m.current().approvedCount)
        assertFalse(m.regenerate(1, keepScene = true), "one job at a time")
        jobs.cancel()
        runCurrent()
        assertTrue(m.approveAll())
        assertNull(m.message.value)
    }

    @Test
    fun noShotsMeansNoSnapSummary() = runTest {
        val dir = "/p/Empty.autoflow"
        val p = (store.create(dir, "Empty", Mode.MUSIC_VIDEO, ProjectSettings(durationMs = 30_000, clipMs = 8_000)) as CoreResult.Ok).value
        current.set(OpenProject(dir, p))
        assertTrue(session.open!!.project.shots.isEmpty())
        val m = StoryboardModel(session, service, StoryboardJobs(service, backgroundScope))
        assertNull(m.snapSummary(emptyList()), "never \"0 of -1\"")
    }

    @Test
    fun snapToBeatMovesCutsOntoTheBeatsAndOffRestoresThem() = runTest {
        val (m, jobs) = model()
        fs.createDirectories("/c")
        fs.writeDurably("/c/s.mp3", byteArrayOf(1, 2, 3))
        session.importSong("/c/s.mp3")
        val starts = { session.open!!.project.shots.map { it.startMs } }

        assertTrue(m.setSnapToBeat(true))
        jobs.state.first { it.running == null }
        assertEquals(StoryboardResult.Failed(BeatFinder.NO_FFMPEG, UiNotice(UiText.V3_BEAT_NO_FFMPEG)), jobs.state.value.last,
            "no ffmpeg in this test and nothing cached")
        // The reason in the UI language.
        assertEquals(UiText.V3_BEAT_NO_FFMPEG.text(UiLanguage.BURMESE), jobs.state.value.last?.message(UiLanguage.BURMESE))
        assertEquals(BeatFinder.NO_FFMPEG, jobs.state.value.last?.message(UiLanguage.ENGLISH), "English reads as before")
        assertNull(m.snapped.value)
        assertFalse(m.current().snapToBeat)

        session.writeBeats(SongBeats(session.songSha256()!!, 119.6, listOf(7_800, 16_100, 24_400)))
        assertTrue(m.setSnapToBeat(true))
        jobs.state.first { it.running == null }
        assertEquals(StoryboardResult.Done, jobs.state.value.last)
        assertEquals(listOf(0L, 7_800L, 16_100L, 24_000L), starts(), "24 400 is outside ±250 ms")
        assertEquals(30_000, session.open!!.project.shots.last().let { it.startMs + it.durationMs })
        assertTrue(m.current().snapToBeat)
        assertEquals(SnapSummary(moved = 2, total = 3, bpm = 120), m.snapped.value)
        assertEquals("Cuts snapped to the beat: 2 of 3 moved · about 120 BPM.", m.snapped.value?.text(UiLanguage.ENGLISH))
        assertEquals(UiText.V3_SNAP_DONE.text(UiLanguage.BURMESE, "moved" to 2, "total" to 3) +
            UiText.V3_SNAP_BPM.text(UiLanguage.BURMESE, "bpm" to 120) + ".", m.snapped.value?.text(UiLanguage.BURMESE))
        assertNull(m.message.value, "the summary is not an English message any more")

        service.generateAll()
        assertEquals(listOf(0L, 7_800L, 16_100L, 24_000L), starts(), "a new version snaps too while the switch is on")

        assertTrue(m.setSnapToBeat(false))
        assertNull(m.snapped.value, "the next action clears the summary")
        assertEquals(listOf(0L, 8_000L, 16_000L, 24_000L), starts())
        assertFalse(m.current().snapToBeat)
    }
}
