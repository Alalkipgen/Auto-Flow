package io.github.alalkipgen.autoflow.core

import io.github.alalkipgen.autoflow.core.audio.LevelMeter
import io.github.alalkipgen.autoflow.core.audio.PcmScanner
import io.github.alalkipgen.autoflow.core.audio.Pitch
import io.github.alalkipgen.autoflow.core.audio.TimingView
import io.github.alalkipgen.autoflow.core.config.SpeechConfig
import io.github.alalkipgen.autoflow.core.io.MediaTypes
import io.github.alalkipgen.autoflow.core.lyrics.LyricTranslation
import io.github.alalkipgen.autoflow.core.lyrics.LyricTranslations
import io.github.alalkipgen.autoflow.core.ondevice.OcrLine
import io.github.alalkipgen.autoflow.core.ondevice.PpOcr
import io.github.alalkipgen.autoflow.core.ondevice.RgbImage
import io.github.alalkipgen.autoflow.core.ondevice.SpeechCuts
import io.github.alalkipgen.autoflow.core.ondevice.SubtitleLines
import io.github.alalkipgen.autoflow.core.ondevice.TextBox
import io.github.alalkipgen.autoflow.core.subtitles.OcrDedupe
import io.github.alalkipgen.autoflow.core.text.NumberSpeech
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Inputs no in-app caller sends today, which must still give an answer or a plain refusal, never a wrong one or a crash. */
class OddInputsTest {
    @Test fun speechCutsOfStretchesOutOfOrderOrOverlappingNeverReadBackwards() {
        val cuts = SpeechCuts.cuts(listOf(0 to 1_000, 100 to 200, 300 to 400, 5_000 to 4_000, 9_000 to 12_000), total = 10_000, rate = 16_000)
        assertTrue(cuts.all { it.readStart <= it.readEnd && it.vadStart < it.vadEnd }, "$cuts")
        assertEquals(listOf(0 to 1_000, 9_000 to 10_000), cuts.map { it.vadStart to it.vadEnd }, "joined, the empty one dropped, clipped to the sound")
        assertEquals(cuts.sortedBy { it.vadStart }, cuts)
    }

    @Test fun subtitleLinesWithoutLettersGiveNoLookEvenWhenTheTuningAllowsThem() {
        val digits = OcrLine("123", 10, 80, 110, 100, 20, 0.9f)
        assertNull(SubtitleLines.look(listOf(listOf(digits), listOf(digits)), 200, SubtitleLines.Tuning(minLetters = 0)))
    }

    @Test fun pitchAtARateTooLowToMeasureIsNull() {
        assertNull(Pitch.medianF0(FloatArray(10_000) { 0.5f }, 0))
        assertNull(Pitch.medianF0(FloatArray(10_000) { 0.5f }, -16_000))
        assertNull(Pitch.medianF0(FloatArray(10_000) { 0.5f }, 25))
    }

    @Test fun ocrStripSizesThatWouldWrapAreRefusedPlainly() {
        assertFailsWith<IllegalArgumentException> { OcrDedupe(70_000, 70_000) }
        assertFailsWith<IllegalArgumentException> { OcrDedupe.mask(ByteArray(10), 0, 70_000, 70_000) }
        assertFailsWith<IllegalArgumentException> { OcrDedupe(16, 16).add(ByteArray(300), Int.MAX_VALUE - 10) }
    }

    @Test fun theRecogniserInputOfAnEmptyOrVeryFlatBoxIsRefusedOrBounded() {
        val image = RgbImage(64, 16, ByteArray(64 * 16 * 3))
        assertFailsWith<IllegalArgumentException> { PpOcr.recInput(image, TextBox(0, 5, 64, 5, 0.9f)) }
        val (floats, w) = PpOcr.recInput(image, TextBox(0, 0, 64, 1, 0.9f))
        assertTrue(w <= PpOcr.MAX_REC_WIDTH && floats.size == 3 * PpOcr.REC_HEIGHT * w)
    }

    @Test fun anotherNameOfASoundFormatIsSound() {
        listOf("m4b", "M4B", "oga", "wave", "mpga").forEach { assertTrue(MediaTypes.isAudio(it), it) }
        assertTrue(MediaTypes.isVideo("mp4") && !MediaTypes.isAudio("mp4"), "mp4 stays a video")
        assertFalse(MediaTypes.isAudio("txt"))
    }

    @Test fun aCurrencyKeyOfSeveralLettersIsReadBeforeOrAfterTheNumber() {
        val speech = NumberSpeech(SpeechConfig.Numbers(currency = mapOf("$" to "ဒေါ်လာ", "Ks" to "ကျပ်")))
        val before = speech.analyze("Ks500").single()
        assertEquals(NumberSpeech.Kind.SAFE, before.kind, "$before")
        assertEquals("ငါးရာကျပ်", before.spoken)
        assertEquals("ငါးရာကျပ်", speech.analyze("500Ks").single().spoken)
        assertEquals(NumberSpeech.Kind.SKIP, speech.analyze("Kx500").single().kind, "an id stays an id")
        assertEquals(NumberSpeech.Kind.AMBIGUOUS, speech.analyze("Ks$500").single().kind, "two currencies")
    }

    @Test fun pcmFeedsRefuseARangeOutsideTheBytes() {
        assertFailsWith<IllegalArgumentException> { LevelMeter(16_000).feed(ByteArray(10), -1, 4) }
        assertFailsWith<IllegalArgumentException> { LevelMeter(16_000).feed(ByteArray(10), 0, 11) }
        assertFailsWith<IllegalArgumentException> { PcmScanner().feed(ByteArray(10), 6, 4) }
        LevelMeter(16_000).feed(ByteArray(10), 2, 10) // inside: fine
    }

    @Test fun timingBarsWithAFloorAtZeroAreNumbers() {
        val c = TimingView.DISPLAY.copy(floorMinDb = 0.0, floorMaxDb = 0.0)
        val levels = FloatArray(200) { if (it % 20 < 10) 0f else -30f }
        val view = TimingView.view(TimingView.Window(0, 4_000), levels, 20, emptyList(), c)
        assertTrue(view.bars.isNotEmpty() && view.bars.none { it.isNaN() }, "${view.bars}")
    }

    @Test fun aStoredTranslationWithSpacesAroundItsLineIsNotMissing() {
        val have = listOf(LyricTranslation(" Rain on the window ", "မိုးရေ"))
        assertEquals(emptyList(), LyricTranslations.missing("Rain on the window", emptyList(), have))
    }
}
