package io.github.alalkipgen.autoflow.media.render

import io.github.alalkipgen.autoflow.media.audio.AudioFilters
import io.github.alalkipgen.autoflow.media.audio.SceneAudio
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Numbers from a damaged project or config reach ffmpeg as values it takes. */
class FfmpegNumbersTest {
    @Test fun aSpeedThatIsNotANumberAddsNoTempoFilter() {
        assertEquals("", Atempo.chain(Float.POSITIVE_INFINITY), "it used to loop forever")
        assertEquals("", Atempo.chain(Float.NaN))
        assertEquals("atempo=2.0000,atempo=1.5000", Atempo.chain(3f))
    }

    @Test fun secondsBelowZeroAreWrittenAsANumber() {
        assertEquals("8.000", RenderCompiler.sec(8_000))
        assertEquals("-0.500", RenderCompiler.sec(-500), "never 0.-500")
        assertEquals("-1.500", RenderCompiler.sec(-1_500))
        assertEquals("0.000", SceneAudio.secs(-500), "a seek below zero starts at 0")
    }

    @Test fun volumesAndLoudnessTargetsThatAreNotNumbersAreSafe() {
        assertContains(AudioFilters.bgm(10_000, Double.NaN), "volume=1,")
        assertContains(AudioFilters.bgm(10_000, Double.POSITIVE_INFINITY), "volume=1,")
        assertContains(AudioFilters.bgm(10_000, 0.25), "volume=0.25,")
        assertContains(AudioFilters.loudnormMeasure(Double.NaN), "loudnorm=I=-14:")
        assertContains(AudioFilters.loudnormSinglePass(-200.0), "loudnorm=I=-70:")
        assertTrue("NaN" !in AudioFilters.loudnormSinglePass(Double.NEGATIVE_INFINITY))
    }
}
