package io.github.alalkipgen.autoflow.ui.export

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.model.Mode
import io.github.alalkipgen.autoflow.core.model.ProjectSettings
import io.github.alalkipgen.autoflow.core.model.Shot
import io.github.alalkipgen.autoflow.core.store.ProjectStore
import io.github.alalkipgen.autoflow.media.render.Quality
import io.github.alalkipgen.autoflow.media.render.RenderJob
import io.github.alalkipgen.autoflow.media.render.RenderQueue
import io.github.alalkipgen.autoflow.media.render.RenderResult
import io.github.alalkipgen.autoflow.media.render.RenderState
import io.github.alalkipgen.autoflow.media.render.SyncCheck
import io.github.alalkipgen.autoflow.ui.i18n.LocalUiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.UiLanguage
import io.github.alalkipgen.autoflow.ui.projects.CurrentProject
import io.github.alalkipgen.autoflow.ui.projects.OpenProject
import io.github.alalkipgen.autoflow.ui.projects.ProjectIndex
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import io.github.alalkipgen.autoflow.ui.settings.SettingsStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

/** Sync check: a video out of step shows a warning from its record, live and after a restart; one in step shows none. */
@OptIn(ExperimentalTestApi::class)
class ExportSyncWarningTest {
    private val fs = InMemoryFileSystem()
    private val store = ProjectStore(fs)
    private val current = CurrentProject()
    private val session = ProjectSession(fs, store, ProjectIndex(fs, "/h/projects.json"), current)
    private val dir = "/p/Rain.autoflow"
    private val late = SyncCheck(SyncCheck.Status.WARN, 1_464, 1_440, 61_000, 61_000, 300)

    private class Queue : RenderQueue {
        val states = mutableMapOf<String, MutableStateFlow<RenderState>>()
        override fun enqueue(job: RenderJob): String = "job${states.size + 1}".also { states[it] = MutableStateFlow(RenderState.Queued) }
        override fun observe(id: String): Flow<RenderState> = states.getValue(id)
        override fun cancel(id: String) {}
    }

    private fun finished(name: String, sync: SyncCheck?) {
        fs.createDirectories("$dir/exports")
        fs.writeDurably("$dir/exports/$name.mp4", ByteArray(100))
        fs.writeDurably("$dir/exports/$name.result.json", RenderResult("$name.mp4", 61_000, 9_000, 100, null, sync).encode())
    }

    private fun model(queue: RenderQueue) = ExportModel(session, SettingsStore(fs, "/a/settings.json"), fs, queue, null, null, CoroutineScope(Dispatchers.Unconfined))

    private fun open() {
        val p = (store.create(dir, "Rain", Mode.MUSIC_VIDEO, ProjectSettings()) as CoreResult.Ok).value
        current.set(OpenProject(dir, p))
        session.save((store.open(dir) as CoreResult.Ok).value.copy(shots = listOf(Shot(1, 0, 5_000))))
    }

    @Test fun theWarningIsTheRecordsNumbersInBothLanguages() {
        val en = SyncWarnings.notice(late)!!.text(UiLanguage.ENGLISH)
        assertTrue("1440 frames where 1464" in en && "61.0 s of 61.0 s" in en && "300 ms" in en, en)
        assertTrue("1464" in SyncWarnings.notice(late)!!.text(UiLanguage.BURMESE))
        assertNull(SyncWarnings.notice(late.copy(status = SyncCheck.Status.PASS)))
        assertNull(SyncWarnings.notice(null))
        // The ends right and a drift probe off: how far inside, in both languages.
        val drifted = SyncCheck(SyncCheck.Status.PASS, 1464, 1464, 61_000, 61_000, 0).withDrift(250)
        assertTrue("250 ms" in SyncWarnings.notice(drifted)!!.text(UiLanguage.ENGLISH))
        assertTrue("250 ms" in SyncWarnings.notice(drifted)!!.text(UiLanguage.BURMESE))
    }

    @Test fun aRecordOutOfStepWarnsAfterARestartAndLive() = runDesktopComposeUiTest(width = 900, height = 1600) {
        open()
        finished("export", late)
        finished("preview", late.copy(status = SyncCheck.Status.PASS))
        val q = Queue()
        val m = model(q)
        setContent { CompositionLocalProvider(LocalUiLanguage provides UiLanguage.BURMESE) { ExportScreen(m) } }
        assertEquals(1, onAllNodesWithTag("export-last-sync").fetchSemanticsNodes().size, "only the export out of step warns")
        m.render(Quality.EXPORT)
        q.states.getValue("job1").value = RenderState.Done("$dir/exports/export.mp4", 9_000, 61_000, null)
        waitForIdle()
        val text = onNodeWithTag("export-sync").fetchSemanticsNode().config[SemanticsProperties.Text].joinToString()
        assertEquals(SyncWarnings.notice(late)!!.text(UiLanguage.BURMESE).replace("\u200B", ""), text.replace("\u200B", ""))
    }
}
