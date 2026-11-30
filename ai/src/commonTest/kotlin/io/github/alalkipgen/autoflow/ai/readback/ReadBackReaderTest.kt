package io.github.alalkipgen.autoflow.ai.readback

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.ReadClip
import io.github.alalkipgen.autoflow.ai.TranscribeProvider
import io.github.alalkipgen.autoflow.ai.Transcript
import io.github.alalkipgen.autoflow.ai.Usage
import io.github.alalkipgen.autoflow.ai.fake.FakeTranscribeProvider
import io.github.alalkipgen.autoflow.ai.usage.CostEstimate
import io.github.alalkipgen.autoflow.ai.usage.CostRates
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

/** P11-3 (§6.5): clips in batches with markers, every clip once, repairs ask only the missing ones. */
class ReadBackReaderTest {
    /** Answers with the scripted JSON texts in turn and records what each request asked. */
    private class Scripted(private vararg val answers: String?) : TranscribeProvider {
        val asked = mutableListOf<List<Int>>()
        val notes = mutableListOf<String?>()
        val audio = mutableListOf<List<Int>>()

        override suspend fun transcribe(audio: ByteArray, lang: String, mime: String, lines: List<String>): AiResult<Transcript> = error("unused")

        override suspend fun readClips(clips: List<ReadClip>, lang: String, note: String?): AiResult<JsonElement> {
            asked += clips.map { it.n }; notes += note; audio += clips.map { it.audio.single().toInt() }
            val answer = answers[minOf(asked.size - 1, answers.lastIndex)] ?: return AiResult.Failed("http_503", "busy")
            return AiResult.Ok(Json.parseToJsonElement(answer), Usage("m", promptTokens = 100, outputTokens = 10))
        }
    }

    private fun clips(vararg ns: Int) = ns.map { ReadClip(it, byteArrayOf(it.toByte())) }

    @Test
    fun clipsGoTenPerRequestNumberedInsideEachRequest() = runTest {
        val fake = FakeTranscribeProvider(readBack = { "heard ${it.audio.single()}" })
        val r = assertIs<AiResult.Ok<ReadBackReader.Outcome>>(ReadBackReader(fake).read(clips(*(101..123).toList().toIntArray()))).value
        assertEquals(3, fake.calls)
        assertEquals(3, r.requests)
        assertEquals((101..123).associateWith { "heard ${it.toByte()}" }, r.texts)
        assertTrue(r.unresolved.isEmpty())
        assertEquals(listOf(10, 10, 3), ReadBackReader(fake).batches(clips(*(1..23).toList().toIntArray())).map { it.size })
    }

    @Test
    fun aRepairAsksOnlyTheMissingClip() = runTest {
        val p = Scripted("""{"clips":[{"n":1,"text":"က"},{"n":3,"text":"ဂ"}]}""", """{"clips":[{"n":2,"text":"ခ"}]}""")
        val r = assertIs<AiResult.Ok<ReadBackReader.Outcome>>(ReadBackReader(p).read(clips(7, 8, 9))).value
        assertEquals(mapOf(7 to "က", 8 to "ခ", 9 to "ဂ"), r.texts)
        assertEquals(listOf(listOf(1, 2, 3), listOf(2)), p.asked)
        assertEquals(listOf(7, 8, 9, 8), p.audio.flatten(), "the repair sends clip 8's own audio again")
        assertEquals(null, p.notes[0])
        assertTrue("id 2 is missing" in p.notes[1]!! && "only for these ids: 2" in p.notes[1]!!, p.notes[1])
        assertEquals(200, r.usage?.promptTokens)
    }

    @Test
    fun unknownDuplicateAndBlankClipsAreAskedAgainThenLeftUnresolved() = runTest {
        val p = Scripted("""{"clips":[{"n":1,"text":"က"},{"n":2,"text":" "},{"n":4,"text":"x"},{"n":3,"text":"a"},{"n":3,"text":"b"}]}""",
            """{"clips":[{"n":2,"text":""},{"n":3,"text":"ဂ"}]}""")
        val r = assertIs<AiResult.Ok<ReadBackReader.Outcome>>(ReadBackReader(p).read(clips(1, 2, 3))).value
        assertEquals(mapOf(1 to "က", 3 to "ဂ"), r.texts)
        assertEquals(listOf(listOf(1, 2, 3), listOf(2, 3), listOf(2)), p.asked, "at most two repair rounds")
        assertEquals("id 2 has no text", r.unresolved[2])
        assertEquals(3, r.requests)
    }

    @Test
    fun aBrokenAnswerIsRepairedAndNothingIsInvented() = runTest {
        val p = Scripted("""{"text":"no list"}""", """{"clips":[{"n":"1","text":"က"},{"n":1.5,"text":"?"}]}""", """{"clips":[]}""")
        val r = assertIs<AiResult.Ok<ReadBackReader.Outcome>>(ReadBackReader(p).read(clips(1, 2))).value
        assertEquals(mapOf(1 to "က"), r.texts)
        assertEquals(setOf(2), r.unresolved.keys)
    }

    @Test
    fun aFailedFirstRequestFailsALaterOneLeavesItsClipsUnresolved() = runTest {
        assertIs<AiResult.Failed>(ReadBackReader(Scripted(null)).read(clips(1, 2)))
        val ten = (1..10).joinToString(",", """{"clips":[""", "]}") { """{"n":$it,"text":"t$it"}""" }
        val p = Scripted(ten, null)
        val r = assertIs<AiResult.Ok<ReadBackReader.Outcome>>(ReadBackReader(p).read(clips(*(1..25).toList().toIntArray()))).value
        assertEquals(10, r.texts.size)
        assertEquals((11..25).toSet(), r.unresolved.keys, "no request after the failed one")
        assertEquals("busy", r.unresolved[25])
        assertEquals(2, p.asked.size)
    }

    @Test
    fun theByteLimitSplitsABatchAndABigClipGoesAlone() {
        val big = listOf(ReadClip(1, ByteArray(6)), ReadClip(2, ByteArray(5)), ReadClip(3, ByteArray(20)), ReadClip(4, ByteArray(1)))
        assertEquals(listOf(listOf(1), listOf(2), listOf(3), listOf(4)), ReadBackReader(FakeTranscribeProvider(), maxBytes = 10).batches(big).map { b -> b.map { it.n } })
        assertEquals(listOf(listOf(1, 2), listOf(3), listOf(4)), ReadBackReader(FakeTranscribeProvider(), maxBytes = 11).batches(big).map { b -> b.map { it.n } })
    }

    @Test
    fun theCostIsARangeFromTheConfiguredRates() {
        val e = CostEstimate.readBack(List(23) { 5_000L to 100_000L }, clipsPerRequest = 10)
        assertEquals(3, e.requests)
        assertEquals(2_300_000, e.uploadBytes)
        // 115 s × (32 + 12) tokens + 3 × 300 = 5,960 → × 0.8 … × 1.3
        assertEquals(4_768, e.lowTokens)
        assertEquals(7_748, e.highTokens)
        assertEquals(60, e.seconds)
        assertEquals(CostEstimate(0, 0, 0, 0, 0), CostEstimate.readBack(emptyList(), 10))
        assertEquals(1_000 * 2, CostEstimate.readBack(listOf(1_000L to 1L), 1, CostRates(audioTokensPerSecond = 1_000, outputTokensPerSecond = 0,
            promptTokensPerRequest = 0, low = 1.0, high = 2.0)).highTokens)
    }
}
