package io.github.alalkipgen.autoflow.core.lyrics

import io.github.alalkipgen.autoflow.core.model.Shot
import kotlin.test.Test
import kotlin.test.assertEquals

/** P10-11 (D-123): translations by original line — only new or changed lines are missing; captions in 1 or 2 languages. */
class LyricTranslationsTest {
    private val lyrics = "[Verse]\nRain on the window\nI wait for you\n\n[Chorus]\nRain on the window"

    @Test fun linesAreTheSungLinesOnceAndOnlyNewOrChangedLinesAreMissing() {
        val shots = listOf(Shot(2, 8_000, 8_000, lyricsMy = "I wait for you\nStill here"), Shot(1, 0, 8_000, lyricsMy = " Rain on the window "))
        assertEquals(listOf("Rain on the window", "I wait for you", "Still here"), LyricTranslations.lines(lyrics, shots))
        val have = listOf(LyricTranslation("Rain on the window", "ပြတင်းပေါ် မိုးရွာ"), LyricTranslation("I wait for you", ""))
        assertEquals(listOf("I wait for you", "Still here"), LyricTranslations.missing(lyrics, shots, have), "a blank translation counts as none")
        // A lyric change: the changed line is missing, the kept line keeps its Burmese.
        assertEquals(listOf("Rain on my window", "I wait for you", "Still here"),
            LyricTranslations.missing(lyrics.replace("Rain on the window", "Rain on my window"), shots.drop(1).map { it.copy(lyricsMy = "") } + shots.take(1), have))
        val merged = LyricTranslations.merge(have, listOf(LyricTranslation("I wait for you", "မင်းကို စောင့်နေတယ်")))
        assertEquals(listOf(LyricTranslation("Rain on the window", "ပြတင်းပေါ် မိုးရွာ"), LyricTranslation("I wait for you", "မင်းကို စောင့်နေတယ်")), merged)
    }

    @Test fun captionsShowTheOriginalBothOrTheTranslationAndKeepAnUntranslatedLine() {
        val map = mapOf("Rain on the window" to "ပြတင်းပေါ် မိုးရွာ")
        val text = "Rain on the window\nStill here"
        assertEquals(text, LyricTranslations.caption(text, CaptionLangs.ORIGINAL, map))
        assertEquals("Rain on the window\nပြတင်းပေါ် မိုးရွာ\nStill here", LyricTranslations.caption(text, CaptionLangs.BOTH, map))
        assertEquals("ပြတင်းပေါ် မိုးရွာ\nStill here", LyricTranslations.caption(text, CaptionLangs.TRANSLATION, map))
    }
}
