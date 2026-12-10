package io.github.alalkipgen.autoflow.media.audio

import io.github.alalkipgen.autoflow.core.audio.WavWords
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.text.TimedWord
import io.github.alalkipgen.autoflow.core.text.WordTier
import kotlin.math.PI
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TakeWordsTest {
    private val rate = 16_000
    private val text = "တစ်ခု နှစ်ခု။ သုံးခု"

    /** 0.25 s of silence, a phrase until 1.3 s, a 0.2 s pause, the rest until 2.1 s, then silence. */
    private val wav = PcmWav.encode(rate, FloatArray(rate * 2_400 / 1000) { i ->
        val ms = i * 1000L / rate
        if (ms in 250 until 1_300 || ms in 1_500 until 2_100) 0.3f * sin(2 * PI * 200 * i / rate).toFloat() else 0f
    })

    @Test
    fun aTakeWithoutEdgeWordsIsTimedByItsPauses() {
        val times = assertNotNull(TakeWords.of(wav, text))
        assertTrue(times.spans.all { it.tier == WordTier.PAUSES })
        assertEquals(250L, times.spans.first().startMs, "from where the voice is heard")
        assertEquals(1_500L, times.spans.first { it.textFrom > text.indexOf('။') }.startMs, "the phrase after ။ starts after the pause")
        assertEquals(2_100L, times.spans.last().endMs)
        assertNull(TakeWords.of(PcmWav.encode(rate, FloatArray(rate)), text), "a silent take has no words")
    }

    @Test
    fun edgeWordsComeFirstAndStartWhereTheVoiceIsHeard() {
        // Edge counts its first word from 0.2 s; the decoded sound starts at 0.25 s.
        val carried = WavWords.embed(wav, listOf(TimedWord(200, 600, "တစ်ခု"), TimedWord(800, 400, "နှစ်ခု။"), TimedWord(1_440, 600, "သုံးခု")))
        val times = assertNotNull(TakeWords.of(carried, text))
        assertTrue(times.spans.all { it.tier == WordTier.EDGE })
        assertEquals(listOf(250L, 570L, 850L, 1_075L, 1_490L, 1_810L), times.spans.map { it.startMs })
    }

    @Test
    fun theSidecarIsKeptForTheSameText() {
        val fs = InMemoryFileSystem()
        fs.createDirectories("/p")
        fs.writeDurably("/p/a.wav", wav)
        val first = assertNotNull(TakeWords.load(fs, "/p/a.wav", text))
        assertTrue(fs.exists("/p/a.wav${TakeWords.SUFFIX}"))
        fs.writeDurably("/p/a.wav", PcmWav.encode(rate, FloatArray(rate)))
        assertEquals(first, TakeWords.load(fs, "/p/a.wav", text), "read from the sidecar, not the take")
        assertNull(TakeWords.load(fs, "/p/a.wav", "$text။"), "another text is timed again (this take is silent now)")
    }
}
