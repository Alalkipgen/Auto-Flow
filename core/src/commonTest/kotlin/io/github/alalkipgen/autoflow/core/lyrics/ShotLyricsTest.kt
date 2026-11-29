package io.github.alalkipgen.autoflow.core.lyrics

import io.github.alalkipgen.autoflow.core.model.CoreJson
import io.github.alalkipgen.autoflow.core.model.Shot
import io.github.alalkipgen.autoflow.core.model.ShotSpec
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** P10-4 (D-115): "✎ Write it myself" attaches the original lyrics to empty shots without AI. */
class ShotLyricsTest {
    private val shots = listOf(Shot(number = 1, startMs = 0, durationMs = 8_000), Shot(number = 2, startMs = 8_000, durationMs = 8_000))

    @Test
    fun syncedLyricsArePlacedExactly() {
        val lyrics = "[Verse]\nRain on the window\nI miss you\nCome back"
        val timings = LyricTimings(lines = listOf(LyricLine("Rain on the window", 500, 3_000), LyricLine("I miss you", 7_000, 12_000),
            LyricLine("Come back", 12_500, 15_000)))
        val r = ShotLyrics.attach(shots, lyrics, timings, 16_000)
        assertFalse(r.estimated)
        assertEquals(mapOf(1 to "Rain on the window", 2 to "I miss you\nCome back"), r.byShot, "a line goes where it overlaps most")
    }

    @Test
    fun withoutSyncTheSongIsSharedByLineLengthAndMarkedEstimated() {
        val lyrics = "မိုးတွေရွာနေတယ်\nမင်းကိုသတိရတယ်"
        val stale = LyricTimings(lines = listOf(LyricLine("old line", 0, 1_000)))
        val r = ShotLyrics.attach(shots, lyrics, stale, 16_000)
        assertTrue(r.estimated, "timings made for other lyrics are not used")
        assertEquals(mapOf(1 to "မိုးတွေရွာနေတယ်", 2 to "မင်းကိုသတိရတယ်"), r.byShot, "original text, in order")
    }

    @Test
    fun noLyricsMeansEmptyShots() {
        assertEquals(ShotLyrics.Attached(emptyMap(), false), ShotLyrics.attach(shots, " \n[Intro]\n", null, 16_000))
    }

    @Test
    fun theEstimatedMarkIsNeverWrittenWhenFalse() {
        val json = CoreJson.encodeToString(ShotSpec.serializer(), ShotSpec(shot = 1, lyricsMy = "x"))
        assertFalse("lyricsEstimated" in json)
        val marked = CoreJson.encodeToString(ShotSpec.serializer(), ShotSpec(shot = 1, lyricsMy = "x", lyricsEstimated = true))
        assertTrue(CoreJson.decodeFromString(ShotSpec.serializer(), marked).lyricsEstimated)
    }
}
