package io.github.alalkipgen.autoflow.ui.jobs

import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.model.Mode
import io.github.alalkipgen.autoflow.core.recap.AiJobKind
import io.github.alalkipgen.autoflow.core.store.ProjectStore
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.projects.CurrentProject
import io.github.alalkipgen.autoflow.ui.projects.DashboardModel
import io.github.alalkipgen.autoflow.ui.projects.OpenProject
import io.github.alalkipgen.autoflow.ui.projects.ProjectIndex
import io.github.alalkipgen.autoflow.ui.settings.FakePicker
import io.github.alalkipgen.autoflow.ui.settings.SettingsStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** A job's Open checks the project in its folder first: another project there is said and never opened. */
class JobOpenIdentityTest {
    private val fs = InMemoryFileSystem()
    private val store = ProjectStore(fs)
    private val current = CurrentProject()
    private val dashboard = DashboardModel(fs, store, ProjectIndex(fs, "/app/projects.json"), SettingsStore(fs, "/app/s.json"), FakePicker(), current)

    @Test fun aFolderThatNowHoldsAnotherProjectIsNotOpened() {
        val a = (store.create("/p/A.autoflow", "A", Mode.MOVIE_RECAP) as CoreResult.Ok).value
        val b = (store.create("/p/B.autoflow", "B", Mode.MOVIE_RECAP) as CoreResult.Ok).value
        current.set(OpenProject("/p/B.autoflow", b))
        val row = JobRow(JobSource.AI, "Transcribe", projectDir = "/p/A.autoflow", projectIdentity = "another-project", aiKind = AiJobKind.TRANSCRIBE)
        assertNull(openJobProject(row, dashboard, current))
        assertEquals("/p/B.autoflow", current.state.value!!.dir, "the project in that folder was not opened")
        assertEquals(UiText.JOB_PROJECT_REPLACED, dashboard.state.value.notice?.key)

        assertNull(openJobProject(row.copy(projectDir = "/p/B.autoflow"), dashboard, current), "the open project is not the job's either")
        assertEquals(UiText.JOB_PROJECT_REPLACED, dashboard.state.value.notice?.key)

        assertNotNull(openJobProject(row.copy(projectIdentity = a.id), dashboard, current))
        assertEquals(a.id, current.state.value!!.project.id)
    }
}
