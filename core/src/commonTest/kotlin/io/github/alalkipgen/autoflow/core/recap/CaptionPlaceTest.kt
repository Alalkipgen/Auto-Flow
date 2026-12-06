package io.github.alalkipgen.autoflow.core.recap

import io.github.alalkipgen.autoflow.core.model.CoreJson
import io.github.alalkipgen.autoflow.core.model.LyricPosition
import io.github.alalkipgen.autoflow.core.model.ProjectSettings
import io.github.alalkipgen.autoflow.core.model.SubtitlesTool
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CaptionPlaceTest {
    /** The tool's own place writes nothing; a chosen place keeps only what was chosen, and reads back the same. */
    @Test
    fun theDefaultWritesNothingAndAPlaceReadsBack() {
        assertEquals("{}", CoreJson.encodeToString(CaptionPlace.serializer(), CaptionPlace()))
        val top = CaptionPlace(LyricPosition.TOP, dx = .02f)
        val json = CoreJson.encodeToString(CaptionPlace.serializer(), top)
        assertEquals(setOf("position", "dx"), CoreJson.parseToJsonElement(json).let { (it as kotlinx.serialization.json.JsonObject).keys })
        assertEquals(top, CoreJson.decodeFromString(CaptionPlace.serializer(), json))
        // Projects saved before positions have none, and a project that never moves its captions writes none.
        assertNull(CoreJson.decodeFromString(RecapV2.serializer(), CoreJson.encodeToString(RecapV2.serializer(), RecapV2())).captionPlace)
        assertFalse("captionPlace" in CoreJson.encodeToString(RecapV2.serializer(), RecapV2()))
        assertFalse("lyricPlace" in CoreJson.encodeToString(ProjectSettings.serializer(), ProjectSettings()))
        assertFalse("shortsPlace" in CoreJson.encodeToString(ProjectSettings.serializer(), ProjectSettings()))
        assertFalse("burnPlace" in CoreJson.encodeToString(SubtitlesTool.serializer(), SubtitlesTool()))
    }

    /** One arrow tap is 1 % of the frame; a nudge is kept to 0.1 %, at most half the frame, and back at zero it is the default. */
    @Test
    fun nudgesAreRoundedAndBounded() {
        assertEquals(CaptionPlace(dx = .01f, dy = -.01f), CaptionPlace().nudged(CaptionPlace.STEP, -CaptionPlace.STEP))
        assertEquals(CaptionPlace(dx = .012f), CaptionPlace().nudged(.0123f, 0f))
        assertEquals(CaptionPlace(dx = .5f, dy = -.5f), CaptionPlace().nudged(.9f, -.9f))
        val back = CaptionPlace().nudged(.01f, .03f).nudged(-.01f, -.03f)
        assertTrue(back.isDefault, back.toString())
        assertEquals(CaptionPlace(LyricPosition.MIDDLE, .01f), CaptionPlace(dx = .01f).at(LyricPosition.MIDDLE))
    }

    /** A drag that ends within 1.5 % of the place snaps to it, across and down on their own; farther it stays where it ended. */
    @Test
    fun aDragNearThePlaceSnapsToIt() {
        assertEquals(CaptionPlace(LyricPosition.TOP), CaptionPlace(LyricPosition.TOP).nudged(.012f, -.014f).snapped())
        assertEquals(CaptionPlace(dx = .2f), CaptionPlace().nudged(.2f, .01f).snapped())
        assertEquals(CaptionPlace(dx = -.016f, dy = .3f), CaptionPlace(dx = -.016f, dy = .3f).snapped())
    }

    /** File names: nothing for the default; else the position's letter and the nudge in 0.1 %, so another place is another file. */
    @Test
    fun keysNameThePlace() {
        assertEquals("", CaptionPlace().key())
        assertEquals("-at-b12x-30", CaptionPlace(LyricPosition.BOTTOM, .012f, -.03f).key())
        assertEquals("-at-a10x0", CaptionPlace(dx = .01f).key())
        assertEquals("-at-t0x0", CaptionPlace(LyricPosition.TOP).key())
    }
}
