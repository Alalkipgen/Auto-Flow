package io.github.alalkipgen.autoflow.ui.subtitles

import io.github.alalkipgen.autoflow.core.store.ProjectStore
import io.github.alalkipgen.autoflow.media.probe.MediaInfo
import io.github.alalkipgen.autoflow.platform.JvmFs
import io.github.alalkipgen.autoflow.ui.link.LinkImport
import io.github.alalkipgen.autoflow.ui.projects.CurrentProject
import io.github.alalkipgen.autoflow.ui.projects.DashboardModel
import io.github.alalkipgen.autoflow.ui.projects.ProjectIndex
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import io.github.alalkipgen.autoflow.ui.settings.FakePicker
import io.github.alalkipgen.autoflow.ui.settings.SettingsStore
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking

/** Link import keeps the link in the project (`SourceVideo.link`); a picked file has none. */
class VideoLinkTest {
    private val tmp: File = Files.createTempDirectory("af-video-link").toFile()
    private val root = tmp.path.replace('\\', '/')
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @AfterTest
    fun cleanup() { scope.cancel(); tmp.deleteRecursively() }

    private fun imported(file: File): io.github.alalkipgen.autoflow.core.model.SourceVideo? = runBlocking {
        val fs = JvmFs()
        val store = ProjectStore(fs)
        val current = CurrentProject()
        val index = ProjectIndex(fs, "$root/projects-${file.name}.json")
        val settings = SettingsStore(fs, "$root/settings.json")
        val picker = FakePicker(files = listOf(file.path))
        val dashboard = DashboardModel(fs, store, index, settings, picker, current, projectsHome = "$root/projects-${file.name}")
        val session = ProjectSession(fs, store, index, current)
        val info = MediaInfo(12_000, 640, 360, 25.0, "h264", "aac")
        SubtitlesModel(session, fs, dashboard, picker, scope, probe = { info }).start(dubbing = true) {}!!.join()
        session.open?.project?.subtitles?.video
    }

    @Test
    fun aDownloadedVideoKeepsItsLink() {
        val link = File(tmp, "link-1.mp4").apply { writeBytes(ByteArray(64) { 1 }) }
        File(link.path + LinkImport.LINK_SUFFIX).writeText("https://www.youtube.com/watch?v=dQw4w9WgXcQ")
        assertEquals("https://www.youtube.com/watch?v=dQw4w9WgXcQ", assertNotNull(imported(link)).link)
        val picked = File(tmp, "film.mp4").apply { writeBytes(ByteArray(64) { 2 }) }
        assertNull(assertNotNull(imported(picked)).link)
    }
}
