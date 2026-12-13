package io.github.alalkipgen.autoflow.core.recap

import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.model.ArtifactId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VoicePaceTest {
    private val nilar = VoiceLock("edge", "my-MM-NilarNeural", "Nilar", "my")

    /** [n] takes of 40 syllables each, [rate] syllables a second. */
    private fun takes(n: Int, rate: Double) = List(n) { 40 to (40 / rate * 1000).toLong() }

    @Test fun aSampleNeedsSpeechSyllablesAndASanePace() {
        val s = VoicePace.sample(takes(4, 4.6))!!
        assertEquals(4.6, s.pace, 0.01)
        assertEquals(160, s.syllables)
        assertNull(VoicePace.sample(takes(3, 4.6)), "26 s of speech is under 30 s")
        assertNull(VoicePace.sample(List(10) { 90 to 10_000L }), "9 syllables a second is outside 2–8")
        assertNull(VoicePace.sample(List(20) { 2 to 3_000L }), "takes under 3 syllables teach nothing")
    }

    @Test fun theFirstSampleIsThePaceAndLaterOnesMoveItBySpeech() {
        val first = VoicePace.Sample(4.6, 60_000, 270)
        assertEquals(4.6, VoicePace.update(null, first))
        assertEquals(0.2, VoicePace.weight(60_000), "a minute of speech moves it by the least")
        assertEquals(0.5, VoicePace.weight(900_000), "15 minutes by the most")
        assertEquals(0.3, VoicePace.weight(180_000), 1e-9)
        assertEquals(4.6 * 0.8 + 3.6 * 0.2, VoicePace.update(4.6, VoicePace.Sample(3.6, 60_000, 220)), 1e-9)
    }

    @Test fun budgetsUseTheRateRoundedAndWithinThreeToFive() {
        assertEquals(4.6, VoicePace.budgetRate(4.63))
        assertEquals(3.7, VoicePace.budgetRate(3.66))
        assertEquals(3.0, VoicePace.budgetRate(2.4))
        assertEquals(5.0, VoicePace.budgetRate(6.2))
    }

    @Test fun aProjectGivesOneSamplePerVoiceFromItsCurrentTakesOnly() {
        val blocks = (1..6).map { RecapBlock("b$it", listOf(RecapClip(0, 10_000)), textMy = "က".repeat(40)) }
        fun take(b: RecapBlock, voice: String, ms: Long, audio: String, hash: String = SpokenText.hash(b)) =
            BlockTake(b.id, ArtifactId(audio), TakeSource.TTS, "edge", "my-MM-${voice}Neural", voice, ms + 300, hash, leadMs = 300, speechMs = ms)
        val recap = RecapV2(takes = blocks.mapIndexed { i, b -> take(b, "Nilar", 8_700, "au_00000000000$i") } +
            // The newest take of the first block was made for another text: that block plays no voice, so it is left out.
            take(blocks[0], "Nilar", 2_000, "au_0000000000aa", hash = "000000000000"))
        val story = RecapStory(source = RecapStory.SOURCE_GEMINI, blocks = blocks)
        val m = VoicePace.samples(recap, story).single()
        assertEquals("edge/my-MM-NilarNeural/Nilar", m.key)
        assertEquals(5 * 8_700L, m.sample.speechMs, "the stale block is left out and the lead is not speech")
        assertEquals(4.6, m.sample.pace, 0.01)
        assertEquals(m.print, VoicePace.samples(recap, story).single().print, "the same takes, the same print")
    }

    @Test fun theStoreKeepsOnePacePerVoiceAndCountsTheSameTakesOnce() {
        val fs = InMemoryFileSystem()
        val store = VoicePaceStore(fs, "/app/voice-pace.json")
        assertNull(store.paceFor(nilar))
        val key = VoicePace.key(nilar.provider, nilar.model, nilar.voice)!!
        store.record(listOf(VoicePace.Measured(key, VoicePace.Sample(4.6, 60_000, 270), "p1")))
        store.record(listOf(VoicePace.Measured(key, VoicePace.Sample(3.0, 60_000, 180), "p1")))
        assertEquals(4.6, store.paceFor(nilar)!!.pace, "the same print is not counted again")
        store.record(listOf(VoicePace.Measured(key, VoicePace.Sample(3.6, 60_000, 220), "p2")))
        val again = VoicePaceStore(fs, "/app/voice-pace.json").paceFor(nilar)!!
        assertEquals(4.4, again.pace, 1e-9)
        assertEquals(4.4, again.rate)
        assertEquals(2, again.samples)
        assertNull(store.paceFor(nilar.copy(voice = "Thiha")), "another voice has its own pace")
        assertEquals(4.4, store.paceFor(nilar.copy(model = ""))!!.pace, 1e-9, "a lock with no model yet takes the voice")
        assertTrue("Nilar" in fs.read("/app/voice-pace.json").decodeToString())
    }

    @Test fun aCorruptOrUnknownFileStartsClean() {
        val fs = InMemoryFileSystem()
        fs.createDirectories("/app")
        fs.writeDurably("/app/voice-pace.json", "{ not json".encodeToByteArray())
        assertNull(VoicePaceStore(fs, "/app/voice-pace.json").paceFor(nilar))
        fs.writeDurably("/app/voice-pace.json", """{"version":9,"voices":{"edge/my-MM-NilarNeural/Nilar":{"pace":4.6}}}""".encodeToByteArray())
        assertNull(VoicePaceStore(fs, "/app/voice-pace.json").paceFor(nilar))
        assertNull(VoicePaceStore().paceFor(null))
    }
}
