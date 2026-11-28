package io.github.alalkipgen.autoflow.core.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** P10-2 (D-114): scenes by language, the missing ones, and the out-of-date mark after an edit. */
class SceneTextTest {
    private val burmeseFirst = ShotSpec(shot = 1, sceneMy = "မိုးထဲမှာ လမ်းလျှောက်", sceneAltMy = "She walks in the rain")
    private val englishFirst = ShotSpec(shot = 1, sceneMy = "She walks in the rain", sceneLang = SceneLang.ENGLISH)

    @Test
    fun scenesAreFoundByLanguageWhicheverFieldHoldsThem() {
        assertEquals("She walks in the rain", SceneText.of(burmeseFirst, SceneLang.ENGLISH))
        assertEquals("She walks in the rain", SceneText.of(englishFirst, SceneLang.ENGLISH))
        assertEquals("", SceneText.of(englishFirst, SceneLang.BURMESE))
        assertEquals(listOf(SceneLang.BURMESE), SceneText.missing(englishFirst, SceneLang.BOTH))
        assertEquals(emptyList(), SceneText.missing(englishFirst, SceneLang.ENGLISH))
        assertEquals("မိုး", SceneText.with(englishFirst, SceneLang.BURMESE, "မိုး").sceneAltMy)
        assertEquals(SceneLang.ENGLISH, SceneText.with(ShotSpec(shot = 2), SceneLang.ENGLISH, "x").sceneLang, "a first scene sets the language")
        assertNull(SceneText.with(ShotSpec(shot = 2), SceneLang.BURMESE, "မိုး").sceneLang, "Burmese stays the unwritten default")
    }

    @Test
    fun editingOneSceneMarksTheOtherOutOfDateUntilItIsEditedToo() {
        val edited = SceneText.edit(burmeseFirst, burmeseFirst.copy(sceneMy = "ညမှာ လမ်းလျှောက်"))
        assertEquals(SceneLang.ENGLISH, edited.sceneOutOfDate)
        assertNull(SceneText.edit(edited, edited.copy(sceneAltMy = "She walks at night")).sceneOutOfDate, "the out-of-date one edited")
        assertEquals(SceneLang.ENGLISH, SceneText.edit(edited, edited.copy(subjectEn = "a woman")).sceneOutOfDate, "other edits keep the mark")
        assertNull(SceneText.edit(burmeseFirst, burmeseFirst.copy(sceneMy = "a", sceneAltMy = "b")).sceneOutOfDate, "both edited")
        assertNull(SceneText.edit(englishFirst, englishFirst.copy(sceneMy = "Night")).sceneOutOfDate, "one language: nothing to re-sync")
    }

    @Test
    fun oldSpecsKeepTheirBytes() {
        val json = CoreJson.encodeToString(ShotSpec.serializer(), ShotSpec(shot = 1, sceneMy = "မိုး"))
        assertFalse("sceneAltMy" in json || "sceneLang" in json || "sceneOutOfDate" in json, json)
        assertTrue("\"en\"" in CoreJson.encodeToString(ShotSpec.serializer(), englishFirst))
    }
}
