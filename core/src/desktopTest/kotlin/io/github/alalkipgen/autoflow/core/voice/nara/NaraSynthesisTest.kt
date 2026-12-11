package io.github.alalkipgen.autoflow.core.voice.nara

import io.github.alalkipgen.autoflow.core.ondevice.SpokenAudio
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** The host side of Nara Mini's synthesis with stand-in graphs: ids, style, length regulation, lead cap, speed, gaps, word times. */
class NaraSynthesisTest {
    /** Every token lasts [frames] frames, the start pad [lead]; the sound is one sample a frame per prosody value × 600. */
    private class FakeGraphs(val frames: Long = 4, val lead: Long = 20) : NaraGraphs {
        val tokens = mutableListOf<LongArray>()
        val styles = mutableListOf<FloatArray>()
        override fun encode(tokens: LongArray, style: FloatArray): NaraEncoded {
            this.tokens += tokens; styles += style
            val n = tokens.size
            val d = LongArray(n) { if (it == 0) lead else frames }
            return NaraEncoded(d, FloatArray(NaraSynthesis.PROSODY * n) { (it % n).toFloat() }, FloatArray(NaraSynthesis.TEXT * n))
        }
        override fun decode(prosody: FloatArray, text: FloatArray, frames: Int, style: FloatArray): FloatArray {
            assertEquals(NaraSynthesis.PROSODY * frames, prosody.size)
            assertEquals(NaraSynthesis.TEXT * frames, text.size)
            return FloatArray(frames * NaraSynthesis.SAMPLES_PER_FRAME) { if (it % 7 == 0) 1.5f else 0.1f }
        }
        override fun close() {}
    }

    private val vocab = (" ,.abcdefghijklmnopqrstuvwxyz\u2192\u2197\u2193\u0294\u0259\u0272\u014B\u03B8\u00F0\u025B\u0254\u02B0AIOW\u0274\u02A7\u02A4\u02C8".toList()
        .mapIndexed { i, c -> c.code to (i + 1).toLong() }).toMap()
    private val meta = NaraVoiceMeta(vocab, listOf(10, 30, 50), listOf(FloatArray(4) { 1f }, FloatArray(4) { 2f }, FloatArray(4) { 3f }))

    @Test
    fun featuresAreRepeatedByTheDurationsChannelByChannel() {
        val out = NaraSynthesis.stretch(floatArrayOf(1f, 2f, 3f, 10f, 20f, 30f), longArrayOf(1, 2, 3), 6)
        assertContentEquals(floatArrayOf(1f, 2f, 2f, 3f, 3f, 3f, 10f, 20f, 20f, 30f, 30f, 30f), out)
    }

    @Test
    fun aPassageIsPaddedStyledCappedAndTimedWordByWord() = runBlocking {
        val g = FakeGraphs()
        val frontend = NaraFrontend()
        val take = NaraSynthesis(g, meta, frontend).speak("မင်္ဂလာပါ ခင်ဗျာ။")
        val phon = frontend.phonemes("မင်္ဂလာပါ ခင်ဗျာ။")
        val ids = phon.mapNotNull { vocab[it.code] }
        assertEquals(listOf(0L) + ids + 0L, g.tokens.single().toList())
        assertEquals(if (ids.size <= 20) 1f else if (ids.size <= 40) 2f else 3f, g.styles.single()[0]) // nearest center
        val frames = NaraSynthesis.LEAD_FRAMES + 4L * (ids.size + 1)
        assertEquals(frames * NaraSynthesis.SAMPLES_PER_FRAME, take.samples.size.toLong())
        assertTrue(take.samples.all { it in -1f..1f }) // clipped
        assertEquals(listOf("မင်္ဂလာပါ", "ခင်ဗျာ။"), take.words.map { it.text })
        val first = take.words[0]
        assertEquals(NaraSynthesis.LEAD_FRAMES * 25L, first.startMs) // the capped start pad, then the word
        assertEquals(first.startMs + first.durationMs + 3 * 4 * 25L, take.words[1].startMs) // " , " between the words: three tokens
    }

    @Test
    fun passagesAreJoinedWithAPauseAndTheirWordsShifted() = runBlocking {
        val text = ("မြန်မာ".repeat(10) + " " + "စာ".repeat(30) + "။ ").repeat(2)
        val take = NaraSynthesis(FakeGraphs(lead = 2), meta, NaraFrontend()).speak(text)
        val frontend = NaraFrontend()
        val lens = frontend.passages(text).map { p -> 2L + 4L * (frontend.phonemes(p).count { vocab.containsKey(it.code) } + 1) }
        assertEquals(2, lens.size)
        assertEquals(lens.sum() * NaraSynthesis.SAMPLES_PER_FRAME + NaraSynthesis.GAP_SAMPLES, take.samples.size.toLong())
        val second = take.words[2]
        assertEquals((lens[0] * NaraSynthesis.SAMPLES_PER_FRAME + NaraSynthesis.GAP_SAMPLES) * 1000 / 24_000 + 2 * 25L, second.startMs)
    }

    @Test
    fun speedDividesTheDurationsAndBadGraphsFail() = runBlocking {
        val slow = NaraSynthesis(FakeGraphs(frames = 4, lead = 4), meta, NaraFrontend(), leadFrames = 0).speak("ပါ", speed = 0.5)
        val normal = NaraSynthesis(FakeGraphs(frames = 4, lead = 4), meta, NaraFrontend(), leadFrames = 0).speak("ပါ")
        assertEquals(normal.samples.size * 2, slow.samples.size)
        // one-frame phonemes still slow down by a tenth: the running total is rounded, not each phoneme
        val ones = NaraSynthesis(FakeGraphs(frames = 1, lead = 1), meta, NaraFrontend(), leadFrames = 0)
        val frames = { a: SpokenAudio -> a.samples.size / NaraSynthesis.SAMPLES_PER_FRAME }
        val base = frames(ones.speak("ပါပါပါ"))
        assertEquals(kotlin.math.round(base / 0.9).toInt(), frames(ones.speak("ပါပါပါ", speed = 0.9)))
        val broken = object : NaraGraphs by FakeGraphs() {
            override fun encode(tokens: LongArray, style: FloatArray) = NaraEncoded(LongArray(tokens.size), FloatArray(0), FloatArray(0))
        }
        assertFailsWith<IllegalStateException> { NaraSynthesis(broken, meta, NaraFrontend()).speak("ပါ") }
        assertEquals(0, NaraSynthesis(FakeGraphs(), meta, NaraFrontend()).speak("...").samples.size) // nothing to say
    }

    @Test
    fun latinWordsComeFromTheLexiconElseAreSpelled() {
        val latin = NaraLatin(mapOf("hello" to "h\u0259l\u02C8O"))
        assertEquals("h\u0259l\u02C8O t\u02C8i v\u02C8i", latin("Hello TV"))
        assertEquals(null, latin("'"))
        assertEquals("\u02C8A b\u02C8i", NaraLatin.spell("a.b"))
    }

    @Test
    fun theLexiconKeepsDefaultReadingsAndCase() {
        val lexicon = NaraLexicon.parse("""{"hello":"h\u0259l\u02C8O","Paris":"p\u02C8\u00E6\u0279\u0259s","US":"j\u02C8u\u02C8\u025Bs",
            "abs":{"DEFAULT":"\u02C8\u00E6bz","NOUN":null},"odd":{"NOUN":"x"},"blank":""}""")
        assertEquals(setOf("hello", "Paris", "US", "abs"), lexicon.keys)
        val latin = NaraLatin(lexicon)
        assertEquals("p\u02C8\u00E6\u0279\u0259s j\u02C8u\u02C8\u025Bs \u02C8\u00E6bz", latin("paris US ABS"))
    }
}
