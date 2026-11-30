package io.github.alalkipgen.autoflow.ai.speakers

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.fake.FakeTranscribeProvider
import io.github.alalkipgen.autoflow.core.model.CastAge
import io.github.alalkipgen.autoflow.core.model.CastGender
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json

/** P12-0 (next-level §8, §6.7): chunks cut between lines, speakers carried over, "unsure" kept, repairs ask only the bad lines. */
class SpeakerPassTest {
    private fun line(id: String, start: Long, end: Long) = SpeakerPass.Line(id, start, end, "words $id")

    /** Answers with the scripted JSON texts in turn and records each request. */
    private fun scripted(vararg answers: String): Pair<FakeTranscribeProvider, MutableList<SpeakerRequest>> {
        val asked = mutableListOf<SpeakerRequest>()
        return FakeTranscribeProvider(speakers = { r -> asked += r; Json.parseToJsonElement(answers[minOf(asked.size - 1, answers.lastIndex)]) }) to asked
    }

    @Test
    fun chunksAreCutOnlyBetweenLinesWithPadding() {
        val lines = listOf(line("a", 1_000, 3_000), line("b", 20_000, 24_000), line("c", 44_000, 47_000), line("d", 50_000, 52_000), line("e", 200_000, 260_000))
        val chunks = SpeakerPass.plan(lines, maxMs = 45_000, padMs = 300)
        assertEquals(listOf(listOf("a", "b"), listOf("c", "d"), listOf("e")), chunks.map { c -> c.lines.map { it.id } })
        assertEquals(700L to 24_300L, chunks[0].startMs to chunks[0].endMs)
        assertEquals(199_700L to 260_300L, chunks[2].startMs to chunks[2].endMs, "a line longer than the limit gets a chunk of its own")
        assertEquals(0L, SpeakerPass.plan(listOf(line("x", 100, 900))).single().startMs, "padding never goes below 0")
    }

    @Test
    fun theRequestHasChunkTimesKnownSpeakersAndTheVersionedRules() = runTest {
        val (fake, asked) = scripted("""{"speakers":[],"lines":[{"n":1,"speaker":"S1"},{"n":2,"speaker":"S1"}]}""")
        val known = listOf(KnownSpeaker("S1", CastGender.FEMALE, CastAge.ELDER, "soft, slow", name = "Daw Mya", confirmed = true))
        val chunk = SpeakerPass.Chunk(10_000, 20_000, listOf(line("c7", 10_300, 12_480), line("c8", 13_000, 19_700)))
        assertIs<AiResult.Ok<SpeakerPass.Outcome>>(SpeakerPass(fake).run(byteArrayOf(1), "audio/wav", chunk, known, lang = "zh"))
        val text = SpeakerPrompt.text(asked.single())
        assertTrue(text.startsWith(SpeakerPrompt.INSTRUCTIONS), text)
        assertTrue("S1: FEMALE, ELDER, named Daw Mya, voice: soft, slow" in text, text)
        assertTrue("1. 0.3–2.5 s: words c7\n2. 3.0–9.7 s: words c8" in text, text)
        assertTrue("probably zh" in text, text)
        val first = SpeakerPrompt.text(SpeakerRequest(listOf(SpeakerLineIn(1, 0, 1_000, "hi")), emptyList()))
        assertTrue("Known speakers:\nnone yet" in first, first)
        assertTrue("named" !in SpeakerPrompt.text(SpeakerRequest(emptyList(), listOf(KnownSpeaker("S2", name = "Ko Ko")))), "an unconfirmed name is not sent (R7)")
    }

    @Test
    fun newSpeakersJoinUnsureStaysNullAndUnusedOnesAreDropped() = runTest {
        val (fake, _) = scripted(
            """{"speakers":[{"id":"S1","gender":"MALE","age":"ADULT","voice":"x"},{"id":"S2","gender":"female","age":"CHILD","voice":"high"},""" +
                """{"id":"S3","gender":"MALE","age":"ADULT","voice":"never used"}],"lines":[{"n":1,"speaker":"S1"},{"n":2,"speaker":"s2"},{"n":3,"speaker":"Unsure"}]}""",
        )
        val known = listOf(KnownSpeaker("S1", CastGender.UNKNOWN, CastAge.ADULT, "deep"))
        val chunk = SpeakerPass.Chunk(0, 9_000, listOf(line("a", 0, 1_000), line("b", 2_000, 3_000), line("c", 4_000, 5_000)))
        val r = assertIs<AiResult.Ok<SpeakerPass.Outcome>>(SpeakerPass(fake).run(byteArrayOf(1), "audio/wav", chunk, known)).value
        assertEquals(mapOf("a" to "S1", "b" to "S2", "c" to null), r.lines)
        assertEquals(listOf("S1", "S2"), r.speakers.map { it.id }, "S3 answered no line")
        assertEquals(KnownSpeaker("S1", CastGender.MALE, CastAge.ADULT, "deep"), r.speakers[0], "an unknown gender is filled in; the known voice stays")
        assertEquals(KnownSpeaker("S2", CastGender.FEMALE, CastAge.CHILD, "high"), r.speakers[1])
        assertTrue(r.speakers.none { it.confirmed }, "everything stays a suggestion (R7)")
        assertEquals(1, r.requests)
    }

    @Test
    fun aConfirmedSpeakerIsNeverChanged() = runTest {
        val (fake, _) = scripted("""{"speakers":[{"id":"S1","gender":"FEMALE","age":"CHILD","voice":"other"}],"lines":[{"n":1,"speaker":"S1"}]}""")
        val known = listOf(KnownSpeaker("S1", CastGender.MALE, CastAge.UNKNOWN, "", name = "U Ba", confirmed = true))
        val r = assertIs<AiResult.Ok<SpeakerPass.Outcome>>(SpeakerPass(fake).run(byteArrayOf(1), "audio/wav", SpeakerPass.Chunk(0, 2_000, listOf(line("a", 0, 1_000))), known)).value
        assertEquals(known, r.speakers)
    }

    @Test
    fun aRepairAsksOnlyTheLinesWithAMissingOrUnlistedSpeaker() = runTest {
        val (fake, asked) = scripted(
            """{"speakers":[{"id":"S1","gender":"MALE","age":"ADULT","voice":"x"}],"lines":[{"n":1,"speaker":"S1"},{"n":2,"speaker":"S9"}]}""",
            """{"speakers":[{"id":"S2","gender":"FEMALE","age":"ADULT","voice":"y"}],"lines":[{"n":2,"speaker":"S2"},{"n":3,"speaker":"S1"}]}""",
        )
        val chunk = SpeakerPass.Chunk(0, 9_000, listOf(line("a", 0, 1_000), line("b", 2_000, 3_000), line("c", 4_000, 5_000)))
        val r = assertIs<AiResult.Ok<SpeakerPass.Outcome>>(SpeakerPass(fake).run(byteArrayOf(1), "audio/wav", chunk, emptyList())).value
        assertEquals(mapOf("a" to "S1", "b" to "S2", "c" to "S1"), r.lines)
        assertEquals(listOf(2, 3), asked[1].lines.map { it.n })
        assertEquals(listOf("S1"), asked[1].known.map { it.id }, "the repair round knows the speakers of the first answer")
        val note = asked[1].note.orEmpty()
        assertTrue("speaker S9 is not in the speakers list" in note && "id 3 is missing" in note, note)
        assertEquals(2, r.requests)
    }

    @Test
    fun linesStillInvalidAfterTwoRepairsAreUnresolvedNotGuessed() = runTest {
        val (fake, asked) = scripted("""{"speakers":[],"lines":[{"n":1,"speaker":"S4"}]}""")
        val r = assertIs<AiResult.Ok<SpeakerPass.Outcome>>(SpeakerPass(fake).run(byteArrayOf(1), "audio/wav", SpeakerPass.Chunk(0, 2_000, listOf(line("a", 0, 1_000))), emptyList())).value
        assertEquals(3, asked.size)
        assertTrue(r.lines.isEmpty())
        assertEquals(setOf("a"), r.unresolved.keys)
        assertTrue("S4" in r.unresolved.getValue("a"), r.unresolved.toString())
    }

    @Test
    fun theOfflineFakeAnswersEveryLine() = runTest {
        val chunk = SpeakerPass.Chunk(0, 9_000, listOf(line("a", 0, 1_000), line("b", 2_000, 3_000), line("c", 4_000, 5_000)))
        val r = assertIs<AiResult.Ok<SpeakerPass.Outcome>>(SpeakerPass(FakeTranscribeProvider()).run(byteArrayOf(1), "audio/wav", chunk, emptyList())).value
        assertEquals(mapOf("a" to "S1", "b" to "S2", "c" to "S1"), r.lines)
        assertEquals(listOf(CastGender.MALE, CastGender.FEMALE), r.speakers.map { it.gender })
    }
}
