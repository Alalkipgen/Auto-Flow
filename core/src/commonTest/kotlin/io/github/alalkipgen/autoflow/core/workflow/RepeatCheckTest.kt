package io.github.alalkipgen.autoflow.core.workflow

import io.github.alalkipgen.autoflow.core.model.ShotSpec
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RepeatCheckTest {
    private fun spec(n: Int, subject: String, action: String, setting: String, scene: String = "") =
        ShotSpec(shot = n, sceneMy = scene, subjectEn = subject, actionEn = action, settingEn = setting)

    @Test
    fun nearlyTheSameEnglishFieldsAreFlaggedBothWays() {
        val specs = mapOf(
            1 to spec(1, "{{HERO}}", "walks alone in the rain", "neon city street at night"),
            2 to spec(2, "a cat", "sleeps on a windowsill", "small bedroom"),
            7 to spec(7, "{{HERO}}", "walking alone in rain", "neon city street, night"),
        )
        assertEquals(mapOf(1 to 7, 7 to 1), RepeatCheck.similar(specs))
    }

    @Test
    fun theSceneLanguageDoesNotMatterAndEmptyEnglishIsNeverCompared() {
        val a = spec(1, "woman", "dances", "rooftop", scene = "ခေါင်မိုးပေါ် ကနေတယ်")
        val b = spec(2, "woman", "dances", "rooftop", scene = "She dances on the roof")
        val empty = mapOf(3 to spec(3, "", "", ""), 4 to spec(4, "", "", ""))
        assertEquals(mapOf(1 to 2, 2 to 1), RepeatCheck.similar(mapOf(1 to a, 2 to b)))
        assertTrue(RepeatCheck.similar(empty).isEmpty())
    }

    @Test
    fun aReturningMotifWithANewActionIsNotARepeat() {
        val specs = mapOf(
            3 to spec(3, "{{HERO}}", "holds a red umbrella", "bus stop"),
            9 to spec(9, "{{HERO}}", "gives the red umbrella to a stranger", "crowded train"),
        )
        assertTrue(RepeatCheck.similar(specs).isEmpty())
    }

    @Test
    fun theMostSimilarShotWinsAndTiesPickTheEarlierOne() {
        val base = spec(5, "man", "runs", "beach")
        val specs = mapOf(2 to base.copy(shot = 2), 5 to base, 8 to base.copy(shot = 8))
        assertEquals(2, RepeatCheck.similar(specs)[5])
    }
}
