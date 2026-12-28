package io.github.alalkipgen.autoflow.ui.recap

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runComposeUiTest
import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.model.Mode
import io.github.alalkipgen.autoflow.core.recap.FrameBackground
import io.github.alalkipgen.autoflow.core.recap.RecapMovie
import io.github.alalkipgen.autoflow.core.recap.RecapV2
import io.github.alalkipgen.autoflow.core.store.ProjectStore
import io.github.alalkipgen.autoflow.platform.FilePicker
import io.github.alalkipgen.autoflow.platform.PlatformResult
import io.github.alalkipgen.autoflow.ui.i18n.UiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.uiLabel
import io.github.alalkipgen.autoflow.ui.projects.CurrentProject
import io.github.alalkipgen.autoflow.ui.projects.OpenProject
import io.github.alalkipgen.autoflow.ui.projects.ProjectIndex
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import io.github.alalkipgen.autoflow.ui.settings.FakePicker
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

/**
 * The Background card: the first tap on Image opens the picture picker (cancelling keeps the background as it was);
 * once a picture is set, choosing Image uses it without asking.
 */
@OptIn(ExperimentalTestApi::class)
class RecapBackgroundPickerTest {
    private val fs = InMemoryFileSystem()
    private val store = ProjectStore(fs)
    private val current = CurrentProject()
    private val session = ProjectSession(fs, store, ProjectIndex(fs, "/h/projects.json"), current)
    private val files = FakePicker()
    private var picks = 0
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val picker = object : FilePicker by files {
        override suspend fun pickFiles(title: String, extensions: Set<String>, multiple: Boolean, startDir: String?): PlatformResult<List<String>> {
            picks++
            return files.pickFiles(title, extensions, multiple, startDir)
        }
    }

    private fun open(): RecapModel {
        val p = (store.create("/p/R.autoflow", "R", Mode.MOVIE_RECAP) as CoreResult.Ok).value
        val recap = RecapV2(rightsConfirmed = true, movie = RecapMovie("source/movie.mp4", 9, 9_000, width = 1600, height = 900))
        current.set(OpenProject("/p/R.autoflow", (store.save("/p/R.autoflow", p.copy(recap = recap)) as CoreResult.Ok).value))
        return RecapModel(session, fs, null, picker, scope).also { it.refresh() }
    }

    @AfterTest fun stop() = scope.cancel()

    private fun visual() = current.state.value!!.project.recap!!.visual

    @Test fun theFirstTapOnImageOpensThePicker() = runComposeUiTest {
        val m = open()
        setContent {
            val open by current.state.collectAsState()
            Column(Modifier.verticalScroll(rememberScrollState())) { open?.project?.recap?.let { RecapPictureControls(it, idle = true, model = m) } }
        }
        fun tap(background: FrameBackground) =
            onNode(hasText(background.uiLabel(UiLanguage.ENGLISH)) and hasClickAction()).performScrollTo().performClick()

        tap(FrameBackground.IMAGE) // cancelled: no files picked
        waitUntil(timeoutMillis = 5_000) { picks == 1 }
        waitForIdle()
        assertEquals(FrameBackground.BARS, visual().background)
        assertNull(visual().backgroundImageFile)

        fs.createDirectories("/pictures")
        fs.writeDurably("/pictures/sky.png", byteArrayOf(1, 2, 3))
        files.files = listOf("/pictures/sky.png")
        tap(FrameBackground.IMAGE)
        waitUntil(timeoutMillis = 5_000) { visual().background == FrameBackground.IMAGE }
        assertEquals("library/sky.png", visual().backgroundImageFile)

        tap(FrameBackground.BARS)
        waitForIdle()
        tap(FrameBackground.IMAGE)
        waitForIdle()
        assertEquals(FrameBackground.IMAGE, visual().background)
        assertEquals(2, picks, "a set picture is used without asking again")
    }
}
