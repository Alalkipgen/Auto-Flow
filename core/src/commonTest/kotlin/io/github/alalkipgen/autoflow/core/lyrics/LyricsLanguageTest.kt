package io.github.alalkipgen.autoflow.core.lyrics

import io.github.alalkipgen.autoflow.core.model.CoreJson
import io.github.alalkipgen.autoflow.core.model.ProjectSettings
import io.github.alalkipgen.autoflow.core.model.SceneLang
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** P10-1 (D-113): numbered lyric lines, the original lines back by number, and the scene language. */
class LyricsLanguageTest {
    private val lyrics = "  Rain falls on the city \n\nI still remember you\nမိုးတွေ ရွာနေတယ် ။\n"

    @Test
    fun linesAreNumberedAndComeBackAsWritten() {
        assertEquals("1: Rain falls on the city\n2: I still remember you\n3: မိုးတွေ ရွာနေတယ် ။", LyricsLanguage.numbered(lyrics))
        assertEquals("Rain falls on the city\nမိုးတွေ ရွာနေတယ် ။", LyricsLanguage.text(lyrics, listOf(3, 1, 3, 0, 9)))
        assertEquals("", LyricsLanguage.text(lyrics, emptyList()))
        assertEquals("", LyricsLanguage.text("", listOf(1)))
    }

    @Test
    fun sceneLanguageIsChosenElseBurmeseForOldStoryboardsElseByTheLyrics() {
        assertEquals(SceneLang.ENGLISH, LyricsLanguage.detect("Rain falls\nI remember"))
        assertEquals(SceneLang.BURMESE, LyricsLanguage.detect("မိုးတွေရွာနေတယ်\nmy love"))
        assertEquals(SceneLang.BURMESE, LyricsLanguage.detect(""))
        assertEquals(SceneLang.BOTH, LyricsLanguage.sceneLang(null, hasStoryboard = false, lyrics = "Rain falls"), "English song → Both (P10-2)")
        assertEquals(SceneLang.BURMESE, LyricsLanguage.sceneLang(null, hasStoryboard = false, lyrics = "မိုးတွေရွာနေတယ် OK"), "Burmese song → Burmese")
        assertEquals(SceneLang.BOTH, LyricsLanguage.defaultScene("မိုးတွေရွာနေတယ်\nI remember you, my love"), "mixed → Both")
        assertEquals(SceneLang.ENGLISH, LyricsLanguage.mainScene(SceneLang.BOTH, "Rain falls"))
        assertEquals(SceneLang.BURMESE, LyricsLanguage.mainScene(SceneLang.BOTH, "မိုးတွေရွာနေတယ်"))
        assertEquals(SceneLang.BURMESE, LyricsLanguage.sceneLang(null, hasStoryboard = true, lyrics = "Rain falls"), "old projects unchanged")
        assertEquals(SceneLang.ENGLISH, LyricsLanguage.sceneLang(SceneLang.ENGLISH, hasStoryboard = true, lyrics = "မိုး"))
    }

    @Test
    fun oldProjectSettingsOpenWithoutASceneLanguage() {
        val old = CoreJson.decodeFromString(ProjectSettings.serializer(), """{"ratio":"9:16","clipMs":8000}""")
        assertNull(old.sceneLang)
        val chosen = CoreJson.encodeToString(ProjectSettings.serializer(), ProjectSettings(sceneLang = SceneLang.ENGLISH))
        assertEquals(SceneLang.ENGLISH, CoreJson.decodeFromString(ProjectSettings.serializer(), chosen).sceneLang)
        assertEquals(true, Regex("\"sceneLang\": ?\"en\"").containsMatchIn(chosen))
    }
}
