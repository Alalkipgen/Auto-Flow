package io.github.alalkipgen.autoflow.ui.components

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SongPlayerLevelsTest {
    @Test
    fun volumeIsKeptInRangeAndANonNumberChangesNothing() {
        assertEquals(0.18f, SongPlayerLevels.volume(0.18f))
        assertEquals(0f, SongPlayerLevels.volume(-1f))
        assertEquals(1f, SongPlayerLevels.volume(3f))
        assertNull(SongPlayerLevels.volume(Float.NaN))
        assertNull(SongPlayerLevels.volume(Float.POSITIVE_INFINITY))
        assertNull(SongPlayerLevels.volume(Float.NEGATIVE_INFINITY))
    }

    @Test
    fun speedIsKeptInRangeAndANonNumberChangesNothing() {
        assertEquals(1.25f, SongPlayerLevels.speed(1.25f))
        assertEquals(0.5f, SongPlayerLevels.speed(0.1f))
        assertEquals(2f, SongPlayerLevels.speed(9f))
        assertNull(SongPlayerLevels.speed(Float.NaN))
        assertNull(SongPlayerLevels.speed(Float.POSITIVE_INFINITY))
    }
}
