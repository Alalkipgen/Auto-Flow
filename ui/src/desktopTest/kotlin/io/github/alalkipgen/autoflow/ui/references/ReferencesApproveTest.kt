package io.github.alalkipgen.autoflow.ui.references

import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.model.Mode
import io.github.alalkipgen.autoflow.core.model.Shot
import io.github.alalkipgen.autoflow.core.store.ProjectStore
import io.github.alalkipgen.autoflow.platform.PlatformResult
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.projects.CurrentProject
import io.github.alalkipgen.autoflow.ui.projects.OpenProject
import io.github.alalkipgen.autoflow.ui.projects.ProjectIndex
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import io.github.alalkipgen.autoflow.ui.settings.FakePicker
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Approving a reference that cannot be saved says so on the References screen and the shot sheet. */
class ReferencesApproveTest {
    @Test fun aFailedApprovalIsShownNotSwallowed() = runBlocking {
        val fs = InMemoryFileSystem()
        val store = ProjectStore(fs)
        val current = CurrentProject()
        val session = ProjectSession(fs, store, ProjectIndex(fs, "/app/projects.json"), current)
        val project = (store.create("/p", "P", Mode.MUSIC_VIDEO) as CoreResult.Ok).value
        current.set(OpenProject("/p", project))
        session.save(project.copy(shots = listOf(Shot(1, 0, 8000))))
        val model = ReferencesModel(session, { PlatformResult.Ok(Unit) }, { PlatformResult.Ok(Unit) }, FakePicker())
        model.importRefBytes(session.open!!.project, session.open!!.project.shots.single(), byteArrayOf(1, 2, 3), "png")
        fs.failWhen = { op, path -> op != "read" && path.endsWith("project.json.tmp") }
        val said = assertNotNull(model.approveRef(1))
        fs.failWhen = { _, _ -> false }
        assertTrue(said.startsWith("Save failed"), said)
        assertEquals(UiText.SAVE_FAILED, model.state.first().notice?.key)
        assertFalse(session.open!!.project.shots.single().approvals.ref)
    }
}
