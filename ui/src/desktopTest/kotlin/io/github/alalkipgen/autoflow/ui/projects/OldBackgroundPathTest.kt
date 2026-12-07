package io.github.alalkipgen.autoflow.ui.projects

import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.model.Mode
import io.github.alalkipgen.autoflow.core.recap.FrameBackground
import io.github.alalkipgen.autoflow.core.recap.RecapV2
import io.github.alalkipgen.autoflow.core.recap.RecapVisual
import io.github.alalkipgen.autoflow.core.store.ProjectStore
import io.github.alalkipgen.autoflow.ui.settings.FakePicker
import io.github.alalkipgen.autoflow.ui.settings.SettingsStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A recap background picture that an older version saved as a full path into the project's `library/` is
 * `library/<name>` again once the project opens (also after the folder moved); other paths stay as they were.
 */
class OldBackgroundPathTest {
    private val fs = InMemoryFileSystem()
    private val store = ProjectStore(fs)
    private val current = CurrentProject()
    private val model = DashboardModel(fs, store, ProjectIndex(fs, "/h/.autoflow/projects.json"),
        SettingsStore(fs, "/h/.autoflow/settings.json"), FakePicker(), current)

    private fun project(dir: String, background: String) {
        val p = (store.create(dir, "R", Mode.MOVIE_RECAP) as CoreResult.Ok).value
        val recap = RecapV2(visual = RecapVisual(background = FrameBackground.IMAGE, backgroundImageFile = background))
        store.save(dir, p.copy(recap = recap))
    }

    private fun saved(dir: String) = (store.open(dir) as CoreResult.Ok).value.recap!!.visual.backgroundImageFile

    @Test fun aFullPathIntoTheMovedProjectsLibraryIsRepairedOnOpen() {
        project("/new/R.autoflow", "/old/home/R.autoflow/library/sky.png")
        fs.createDirectories("/new/R.autoflow/library")
        fs.writeDurably("/new/R.autoflow/library/sky.png", byteArrayOf(1))
        assertTrue(model.open("/new/R.autoflow"))
        assertEquals("library/sky.png", saved("/new/R.autoflow"))
        assertEquals("library/sky.png", current.state.value!!.project.recap!!.visual.backgroundImageFile)
    }

    @Test fun otherBackgroundPathsAreLeftAsTheyWere() {
        project("/a/R.autoflow", "/old/home/Pictures/sky.png")
        assertTrue(model.open("/a/R.autoflow"))
        assertEquals("/old/home/Pictures/sky.png", saved("/a/R.autoflow"))
        project("/b/R.autoflow", "/old/home/R.autoflow/library/gone.png")
        assertTrue(model.open("/b/R.autoflow"))
        assertEquals("/old/home/R.autoflow/library/gone.png", saved("/b/R.autoflow"))
    }
}
