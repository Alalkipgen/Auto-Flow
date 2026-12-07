package io.github.alalkipgen.autoflow.ui.recap

import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.model.Mode
import io.github.alalkipgen.autoflow.core.recap.FrameBackground
import io.github.alalkipgen.autoflow.core.recap.RecapMovie
import io.github.alalkipgen.autoflow.core.recap.RecapV2
import io.github.alalkipgen.autoflow.core.store.ProjectStore
import io.github.alalkipgen.autoflow.ui.i18n.UiNotice
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.projects.CurrentProject
import io.github.alalkipgen.autoflow.ui.projects.OpenProject
import io.github.alalkipgen.autoflow.ui.projects.ProjectIndex
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import io.github.alalkipgen.autoflow.ui.settings.FakePicker
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.test.runTest

/**
 * Custom caption colour / size: a typo changes nothing and says why (the colour or size already chosen stays),
 * a comma works as the decimal point, a size outside 0.5–3 says which value was used; a background picture is
 * stored inside the project folder (`library/<name>`), never as a full path.
 */
class RecapCaptionInputTest {
    private val fs = InMemoryFileSystem()
    private val store = ProjectStore(fs)
    private val current = CurrentProject()
    private val session = ProjectSession(fs, store, ProjectIndex(fs, "/h/projects.json"), current)
    private val picker = FakePicker()

    private fun open(scope: CoroutineScope = MainScope()): RecapModel {
        val p = (store.create("/p/R.autoflow", "R", Mode.MOVIE_RECAP) as CoreResult.Ok).value
        val recap = RecapV2(rightsConfirmed = true, movie = RecapMovie("source/movie.mp4", 9, 9_000, width = 1600, height = 900))
        current.set(OpenProject("/p/R.autoflow", (store.save("/p/R.autoflow", p.copy(recap = recap)) as CoreResult.Ok).value))
        return RecapModel(session, fs, null, picker, scope).also { it.refresh() }
    }

    private fun saved() = (store.open("/p/R.autoflow") as CoreResult.Ok).value.recap!!

    @Test fun aWrongColourKeepsTheChosenOneAndSaysWhy() {
        val model = open()
        assertTrue(model.setCaptionCustomColour("ffd400"))
        assertEquals("#ffd400", saved().captionStyle.customColour)
        assertFalse(model.setCaptionCustomColour("#ffd4"))
        assertEquals("#ffd400", saved().captionStyle.customColour)
        assertEquals(UiNotice(UiText.CUSTOM_COLOUR_INVALID, "value" to "#ffd4"), model.state.value.notice)
        assertTrue(model.setCaptionCustomColour("  "))
        assertEquals(null, saved().captionStyle.customColour)
    }

    @Test fun aSizeReadsACommaAndSaysWhenItIsOutOfRange() {
        val model = open()
        assertTrue(model.setCaptionCustomSizeText("1,5"))
        assertEquals(1.5f, saved().captionStyle.customSizeFactor)
        for (bad in listOf("big", "NaN", "Infinity", "1.5x")) {
            assertFalse(model.setCaptionCustomSizeText(bad), bad)
            assertEquals(1.5f, saved().captionStyle.customSizeFactor, bad)
            assertEquals(UiNotice(UiText.CUSTOM_SIZE_INVALID, "value" to bad), model.state.value.notice, bad)
        }
        assertFalse(model.setCaptionCustomSize(Float.NaN))
        assertEquals(1.5f, saved().captionStyle.customSizeFactor)
        assertTrue(model.setCaptionCustomSizeText("၂"))
        assertEquals(2f, saved().captionStyle.customSizeFactor)
        assertTrue(model.setCaptionCustomSizeText("9"))
        assertEquals(3f, saved().captionStyle.customSizeFactor)
        assertEquals(UiNotice(UiText.CUSTOM_SIZE_LIMITED, "value" to "3.0"), model.state.value.notice)
        assertTrue(model.setCaptionCustomSizeText(""))
        assertEquals(null, saved().captionStyle.customSizeFactor)
    }

    @Test fun aBackgroundPictureIsStoredInsideTheProjectFolder() = runTest {
        val model = open(this)
        fs.createDirectories("/pictures")
        fs.writeDurably("/pictures/sky.png", byteArrayOf(1, 2, 3))
        picker.files = listOf("/pictures/sky.png")
        model.importBackgroundImage()!!.join()
        assertEquals("library/sky.png", saved().visual.backgroundImageFile)
        assertEquals(FrameBackground.IMAGE, saved().visual.background)
        assertTrue(fs.exists("/p/R.autoflow/library/sky.png"))
    }
}
