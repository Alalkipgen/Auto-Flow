package io.github.alalkipgen.autoflow.ui.subtitles

import io.github.alalkipgen.autoflow.core.config.ToolsConfig
import io.github.alalkipgen.autoflow.core.dubbing.DubRules
import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.model.Mode
import io.github.alalkipgen.autoflow.core.store.ProjectStore
import io.github.alalkipgen.autoflow.media.probe.MediaInfo
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.projects.CurrentProject
import io.github.alalkipgen.autoflow.ui.projects.DashboardModel
import io.github.alalkipgen.autoflow.ui.projects.ProjectIndex
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import io.github.alalkipgen.autoflow.ui.projects.StepClock
import io.github.alalkipgen.autoflow.ui.settings.FakePicker
import io.github.alalkipgen.autoflow.ui.settings.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A dub past `dubbing.maxSourceMs` (docs/specs/dubbing.md, Rules): the length card instead of a refusal, Cancel makes
 * and copies nothing, too little disk is refused with both sizes before anything is made, a length read only after the
 * copy asks then and Cancel deletes the copy, and a set `customMaxMs` still refuses. A Subtitles video, or a dub whose
 * length is read only after the copy, checks the copy's disk before anything is made.
 */
class DubLengthImportTest {
    private class FreeFs(val inner: InMemoryFileSystem = InMemoryFileSystem(), var free: Long? = null) : FileSystem by inner {
        override fun freeBytes(path: String): Long? = free
    }

    private val fs = FreeFs()
    private val store = ProjectStore(fs)
    private val index = ProjectIndex(fs, "/app/projects.json", StepClock())
    private val current = CurrentProject()
    private val session = ProjectSession(fs, store, index, current)
    private val picker = FakePicker()
    private val home = "/ext/projects"
    private val dashboard = DashboardModel(fs, store, index, SettingsStore(fs, "/app/settings.json"), picker, current, projectsHome = home)
    private val twoHours = MediaInfo(durationMs = 7_200_000, width = 1920, height = 1080, fps = 25.0, videoCodec = "h264", audioCodec = "aac")
    private val from = "/dl/Film.mp4"

    init {
        fs.createDirectories("/dl")
        fs.writeDurably(from, "video-bytes".encodeToByteArray())
        picker.files = listOf(from)
    }

    private fun model(scope: CoroutineScope, config: ToolsConfig.Dubbing = ToolsConfig().dubbing, probe: (String) -> MediaInfo?) =
        SubtitlesModel(session, fs, dashboard, picker, scope, probe = { probe(it) }, dubbingConfig = config, phone = true)

    @Test fun overTenMinutesShowsTheCardAndContinueRecordsTheConsent() = runTest {
        val m = model(this) { twoHours }
        var opened = 0
        val job = m.start(dubbing = true) { opened++ }!!
        runCurrent()
        val card = assertNotNull(m.state.value.length, "the card, not a refusal")
        assertNull(m.state.value.dir)
        assertNull(m.state.value.notice)
        assertEquals(7_200_000, card.durationMs)
        assertEquals(684L, card.edge.lines.low, "57 lines a 10 minutes")
        assertTrue(card.phone && card.canContinue)
        assertTrue(index.entries.value.isEmpty(), "nothing is made while the card waits")
        assertFalse(fs.exists(home))

        m.continueLength()
        job.join()
        val open = current.state.value!!
        assertEquals(1, opened)
        assertEquals(Mode.DUBBING, open.project.mode)
        val video = open.project.subtitles!!.video!!
        assertEquals(DubRules.videoKey(video), open.project.dubbing?.lengthOk, "the consent is bound to this video")
        assertEquals(0L, DubRules.limitMs(open.project.dubbing, video, ToolsConfig().dubbing), "no limit for it")
        assertTrue(m.state.value.ok)
        assertNull(m.state.value.length)
    }

    @Test fun cancelOnTheCardMakesAndCopiesNothing() = runTest {
        val m = model(this) { twoHours }
        var opened = false
        val job = m.start(dubbing = true) { opened = true }!!
        runCurrent()
        assertNotNull(m.state.value.length)
        m.cancelLength()
        job.join()
        assertFalse(opened)
        assertTrue(index.entries.value.isEmpty())
        assertFalse(fs.exists(home), "no project folder, no copy")
        assertNull(m.state.value.length)
        assertNull(m.state.value.notice)
    }

    @Test fun tooLittleDiskIsRefusedWithBothSizesBeforeAnythingIsMade() = runTest {
        fs.free = 1_000_000_000
        val m = model(this) { twoHours }
        m.start(dubbing = true) {}!!.join()
        val notice = assertNotNull(m.state.value.notice)
        assertEquals(UiText.DUB_DISK_LOW, notice.key)
        assertEquals("2.1 GB, 1.0 GB", "${notice.arguments["need"]} GB, ${notice.arguments["free"]} GB", "the copy, windows, sound and margin")
        assertNull(m.state.value.length, "refused, not asked")
        assertTrue(index.entries.value.isEmpty())
        assertFalse(fs.exists(home))

        fs.free = 50_000_000_000
        val job = m.start(dubbing = true) {}!!
        runCurrent()
        assertTrue(assertNotNull(m.state.value.length).enoughDisk, "with room the card asks")
        m.cancelLength()
        job.join()
    }

    @Test fun aLengthReadOnlyAfterTheCopyAsksThenAndCancelDeletesTheCopy() = runTest {
        val m = model(this) { path -> if (path == from) null else twoHours }
        val job = m.start(dubbing = true) {}!!
        // The copy runs on Dispatchers.Default: wait for it in real time.
        repeat(2_000) {
            if (m.state.value.length != null || !job.isActive) return@repeat
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { kotlinx.coroutines.delay(5) }
            runCurrent()
        }
        val dir = current.state.value!!.dir
        val card = assertNotNull(m.state.value.length)
        assertTrue(card.copied)
        assertEquals(dir, m.state.value.dir, "asked on the new project")
        assertTrue(fs.exists("$dir/source/movie.mp4"))
        m.cancelLength()
        job.join()
        assertFalse(fs.exists("$dir/source/movie.mp4"), "the copy is deleted")
        assertEquals(UiText.DUB_LENGTH_NOT_ADDED, m.state.value.notice?.key)
        assertNull(current.state.value!!.project.subtitles?.video)
    }

    @Test fun tooLittleDiskForTheCopyIsRefusedBeforeASubtitlesProjectIsMade() = runTest {
        fs.free = 400_000_000
        model(this) { twoHours }.let { m ->
            m.start(dubbing = false) {}!!.join()
            assertEquals(UiText.MOVIE_DISK_LOW, m.state.value.notice?.key)
            assertEquals("0.6 GB, 0.4 GB", "${m.state.value.notice?.arguments?.get("need")} GB, ${m.state.value.notice?.arguments?.get("free")} GB")
        }
        model(this) { path -> if (path == from) null else twoHours }.let { m ->
            m.start(dubbing = true) {}!!.join()
            assertEquals(UiText.MOVIE_DISK_LOW, m.state.value.notice?.key, "a dub of unknown length checks the copy too")
        }
        assertTrue(index.entries.value.isEmpty())
        assertFalse(fs.exists(home), "no project folder, no copy")
    }

    @Test fun aSetCeilingStillRefusesWithItsMinutes() = runTest {
        val m = model(this, ToolsConfig().dubbing.copy(customMaxMs = 3_600_000)) { twoHours }
        m.start(dubbing = true) {}!!.join()
        assertEquals(UiText.DUB_LIMIT, m.state.value.notice?.key)
        assertEquals(60L, m.state.value.notice?.arguments?.get("minutes"))
        assertNull(m.state.value.length)
        assertTrue(index.entries.value.isEmpty())
    }
}
