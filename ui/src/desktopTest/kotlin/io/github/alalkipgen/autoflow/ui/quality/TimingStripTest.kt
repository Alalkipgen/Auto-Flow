package io.github.alalkipgen.autoflow.ui.quality

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import io.github.alalkipgen.autoflow.core.audio.TimingView
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.lyrics.LyricLine
import io.github.alalkipgen.autoflow.ui.BurmeseTestFont
import io.github.alalkipgen.autoflow.ui.i18n.*
import io.github.alalkipgen.autoflow.ui.input.LyricTimingStripBody
import io.github.alalkipgen.autoflow.ui.subtitles.SubtitlesFixture
import io.github.alalkipgen.autoflow.ui.subtitles.SubtitlesFixture.Line
import io.github.alalkipgen.autoflow.ui.subtitles.SubtitlesScreen
import io.github.alalkipgen.autoflow.ui.textFitProblems
import io.github.alalkipgen.autoflow.ui.theme.LocalUiFontFamily
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlin.test.*

/** P11-13 (D-160): the timing strip in the Subtitles line editor and MV lyrics timing, only while the flag is on. */
@OptIn(ExperimentalTestApi::class, ExperimentalCoroutinesApi::class)
class TimingStripTest {
    @BeforeTest fun setupDispatcher() { Dispatchers.setMain(Dispatchers.Unconfined) }
    @AfterTest fun resetDispatcher() { Dispatchers.resetMain() }

    /** 20 ms frames of the asked window: sound from 1.5 s to 3.0 s of the whole file, quiet elsewhere. */
    private val reads = mutableListOf<TimingView.Window>()
    private val sound: suspend (String, TimingView.Window) -> FloatArray? = { _, w ->
        reads += w
        FloatArray((w.lengthMs / 20).toInt()) { i -> if (w.startMs + i * 20L in 1_500L until 3_000L) -12f else -60f }
    }

    @Test fun oneReadPerWindowAndNoneWithoutTheFile() = runBlocking {
        val fs = InMemoryFileSystem().apply { createDirectories("/m"); writeDurably("/m/song.mp3", ByteArray(9)) }
        val strips = TimingStrips(fs, null, "/cache", sound)
        val line = listOf(TimingView.Line(1_000, 3_000, current = true))
        val v = strips.view("/m/song.mp3", TimingView.window(1_000, 3_000), line)!!
        assertEquals(500L, v.startOffsetMs)
        strips.view("/m/song.mp3", TimingView.window(1_100, 3_100), line) // a nudge inside the same whole seconds
        assertEquals(1, reads.size)
        strips.view("/m/song.mp3", TimingView.window(4_000, 6_000), line)
        assertEquals(2, reads.size)
        assertNull(strips.view("/m/gone.mp3", TimingView.window(1_000, 3_000), line))
        assertEquals(2, reads.size)
        // No ffmpeg: nothing to show, never a made-up strip.
        assertNull(TimingStrips(fs, null, "/cache").view("/m/song.mp3", TimingView.window(1_000, 3_000), line))
    }

    @Test fun notesSayWhereTheSoundIsInBothLanguages() {
        val v = TimingView.view(TimingView.Window(0, 5_000), FloatArray(250) { if (it in 75 until 150) -12f else -60f }, 20,
            listOf(TimingView.Line(1_000, 3_400, current = true)))
        assertEquals(listOf(UiText.TIMING_START_LATE.text(UiLanguage.ENGLISH, "s" to 0.5), UiText.TIMING_END_EARLY.text(UiLanguage.ENGLISH, "s" to 0.4)),
            timingNotes(v, UiLanguage.ENGLISH))
        assertEquals("အသံသည် စာကြောင်းစချိန်ထက် 0.5 စက္ကန့် နောက်ကျမှ စသည်။", timingNotes(v, UiLanguage.BURMESE).first())
        val quiet = TimingView.view(TimingView.Window(0, 5_000), FloatArray(250) { -60f }, 20, listOf(TimingView.Line(1_000, 2_000, current = true)))
        assertEquals(listOf(UiText.TIMING_NO_SOUND.text(UiLanguage.ENGLISH)), timingNotes(quiet, UiLanguage.ENGLISH))
    }

    private fun fixture() = SubtitlesFixture(listOf(Line(1_000, 3_000, "We have to leave tonight.", "ဒီည ထွက်သွားရမယ်"),
        Line(4_000, 6_000, "Third line")), 12_000).apply { fs.writeDurably("$dir/source/movie.mp4", ByteArray(9)) }

    private fun ComposeUiTest.openLine(f: SubtitlesFixture, strips: TimingStrips?, font: Float = 1f, language: UiLanguage = UiLanguage.ENGLISH) {
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, font), LocalUiLanguage provides language,
                LocalUiFontFamily provides BurmeseTestFont.family, LocalTimingStrips provides strips) {
                SubtitlesScreen(f.model, f.session, f.editor, player = f.paused, onBack = {})
            }
        }
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("subtitles-cues").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("subtitles-cues").performScrollToKey("c1")
        onNodeWithTag("subtitles-cue-edit-c1").performScrollTo().performMouseInput { click() }
        onNodeWithTag("subtitles-edit-panel").assertExists()
    }

    @Test fun theSubtitlesLineEditorShowsTheSoundUnderTheOpenLine() = runDesktopComposeUiTest(width = 1440, height = 1000) {
        val f = fixture()
        openLine(f, TimingStrips(f.fs, null, "/cache", sound))
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("timing-strip-ready").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(listOf(TimingView.Window(0, 5_000)), reads)
        onNodeWithText(UiText.TIMING_START_LATE.text(UiLanguage.ENGLISH, "s" to 0.5), useUnmergedTree = true).assertExists()
        onNodeWithTag("timing-strip-ready").assertContentDescriptionContains(UiText.TIMING_LEGEND.text(UiLanguage.ENGLISH), substring = true)
    }

    /** The strip and its notes fit a phone and a desktop window at font 1.0 / 2.0 in both languages. */
    @Test fun theStripFitsInBothLanguages() {
        for (width in listOf(360, 1440)) for (font in listOf(1f, 2f)) for (language in UiLanguage.entries) {
            runDesktopComposeUiTest(width = width, height = 1000) {
                val f = fixture()
                openLine(f, TimingStrips(f.fs, null, "/cache", sound), font, language)
                waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("timing-strip-ready").fetchSemanticsNodes().isNotEmpty() }
                onNodeWithTag("timing-strip-note-0").performScrollTo()
                assertEquals(emptyList(), textFitProblems(width, font, strict = true), "$width × $font × $language")
            }
        }
    }

    @Test fun flagOffShowsNoStrip() = runDesktopComposeUiTest(width = 1440, height = 1000) {
        val f = fixture()
        openLine(f, null)
        onNodeWithTag("timing-strip").assertDoesNotExist()
        assertTrue(reads.isEmpty())
    }

    @Test fun mvLyricsTimingStepsThroughTheSavedLines() = runDesktopComposeUiTest(width = 412, height = 900) {
        val fs = InMemoryFileSystem().apply { createDirectories("/m"); writeDurably("/m/song.mp3", ByteArray(9)) }
        val lines = listOf(LyricLine("One", 1_000, 3_000), LyricLine("Two", 4_000, 6_000))
        setContent {
            CompositionLocalProvider(LocalTimingStrips provides TimingStrips(fs, null, "/cache", sound)) { LyricTimingStripBody(lines, "/m/song.mp3") }
        }
        onNodeWithTag("lyric-timing-strip-line").assertTextEquals("1 / 2 · One")
        onNodeWithTag("lyric-timing-strip-prev").assertIsNotEnabled()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("timing-strip-ready").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("lyric-timing-strip-next").performMouseInput { click() }
        onNodeWithTag("lyric-timing-strip-line").assertTextEquals("2 / 2 · Two")
        onNodeWithTag("lyric-timing-strip-next").assertIsNotEnabled()
        waitUntil(timeoutMillis = 5_000) { reads.size == 2 }
        assertEquals(TimingView.Window(2_000, 8_000), reads.last())
    }
}
