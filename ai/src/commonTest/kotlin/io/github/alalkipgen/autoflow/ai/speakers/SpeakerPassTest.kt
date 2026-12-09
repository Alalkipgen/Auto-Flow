package io.github.alalkipgen.autoflow.ai.speakers

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.fake.FakeTranscribeProvider
import io.github.alalkipgen.autoflow.ai.retry.WirePart
import io.github.alalkipgen.autoflow.core.model.CastAge
import io.github.alalkipgen.autoflow.core.model.CastGender
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json

/** Lines go as their own clips, speakers and samples carry over, repairs ask only the bad lines. */
class SpeakerPassTest {
    private fun line(id: String, start: Long, end: Long) = SpeakerPass.Line(id, start, end)

    /** Answers with the scripted JSON texts in turn and records each request. */
    private fun scripted(vararg answers: String): Pair<FakeTranscribeProvider, MutableList<SpeakerRequest>> {
        val asked = mutableListOf<SpeakerRequest>()
        return FakeTranscribeProvider(speakers = { r -> asked += r; Json.parseToJsonElement(answers[minOf(asked.size - 1, answers.lastIndex)]) }) to asked
    }

    private val abc = SpeakerPass.Chunk(0, 5_000, listOf(line("a", 0, 1_000), line("b", 2_000, 5_000), line("c", 4_000, 5_000)))
    private val clips = mapOf("a" to byteArrayOf(1), "b" to byteArrayOf(2), "c" to byteArrayOf(3))

    @Test
    fun requestsAreCutBetweenLinesBySpanAndCount() {
        val lines = listOf(line("a", 1_000, 3_000), line("b", 20_000, 24_000), line("c", 44_000, 47_000), line("d", 50_000, 52_000), line("e", 200_000, 260_000))
        val chunks = SpeakerPass.plan(lines, maxMs = 45_000)
        assertEquals(listOf(listOf("a", "b"), listOf("c", "d"), listOf("e")), chunks.map { c -> c.lines.map { it.id } })
        assertEquals(1_000L to 24_000L, chunks[0].startMs to chunks[0].endMs)
        assertEquals(listOf(3, 2), SpeakerPass.plan(List(5) { line("l$it", it * 1_000L, it * 1_000L + 500) }, maxLines = 3).map { it.lines.size })
    }

    @Test
    fun samplesAndLinesGoBetweenMarkersBeforeTheVersionedText() = runTest {
        val (fake, asked) = scripted("""{"speakers":[],"lines":[{"n":1,"speaker":"S1","gender":"FEMALE"},{"n":2,"speaker":"S1","gender":"FEMALE"}]}""")
        val known = listOf(KnownSpeaker("S1", CastGender.FEMALE, CastAge.ELDER, "soft, slow", name = "Daw Mya", confirmed = true), KnownSpeaker("S2", name = "Ko Ko"))
        val chunk = SpeakerPass.Chunk(10_000, 20_000, listOf(line("c7", 10_300, 12_480), line("c8", 13_000, 19_700)))
        val r = SpeakerPass(fake).run(chunk, mapOf("c7" to byteArrayOf(7), "c8" to byteArrayOf(8)), known, listOf(VoiceSample("S1", byteArrayOf(9))), lang = "zh")
        assertIs<AiResult.Ok<SpeakerPass.Outcome>>(r)
        val request = asked.single()
        val parts = SpeakerPrompt.parts(request)
        assertEquals(
            listOf("--- VOICE OF S1 ---", "audio 9", "--- END OF VOICE OF S1 ---", "--- START OF LINE 1 ---", "audio 7", "--- END OF LINE 1 ---",
                "--- START OF LINE 2 ---", "audio 8", "--- END OF LINE 2 ---"),
            parts.dropLast(1).map { p -> when (p) { is WirePart.Text -> p.text; is WirePart.Media -> "audio ${p.bytes.single()}"; is WirePart.FileRef -> p.uri } },
        )
        val text = (parts.last() as WirePart.Text).text
        assertTrue(text.startsWith(SpeakerPrompt.INSTRUCTIONS), text)
        assertTrue("S1: FEMALE, ELDER, named Daw Mya, voice: soft, slow (voice sample above)\nS2: UNKNOWN, UNKNOWN\n" in text, text)
        assertTrue("named Ko Ko" !in text, "an unconfirmed name is not sent")
        assertTrue("Lines: 1, 2." in text && "probably zh" in text, text)
        assertTrue("Known speakers:\nnone yet" in SpeakerPrompt.text(SpeakerRequest(emptyList(), emptyList())))
    }

    @Test
    fun newSpeakersJoinUnsureStaysNullUnusedOnesAreDroppedAndGetASample() = runTest {
        val (fake, _) = scripted(
            """{"speakers":[{"id":"S1","gender":"MALE","age":"ADULT","voice":"x"},{"id":"s2","gender":"female","age":"CHILD","voice":"high"},""" +
                """{"id":"S3","gender":"MALE","age":"ADULT","voice":"never used"}],"lines":[{"n":1,"speaker":"S1","gender":"MALE"},""" +
                """{"n":2,"speaker":"s2","gender":"FEMALE"},{"n":3,"speaker":"Unsure","gender":"UNKNOWN"}]}""",
        )
        val known = listOf(KnownSpeaker("S1", CastGender.UNKNOWN, CastAge.ADULT, "deep"))
        val r = assertIs<AiResult.Ok<SpeakerPass.Outcome>>(SpeakerPass(fake).run(abc, clips, known, listOf(VoiceSample("S1", byteArrayOf(5))))).value
        assertEquals(mapOf("a" to "S1", "b" to "S2", "c" to null), r.lines)
        assertEquals(listOf("S1", "S2"), r.speakers.map { it.id }, "S3 answered no line")
        assertEquals(KnownSpeaker("S1", CastGender.MALE, CastAge.ADULT, "deep"), r.speakers[0], "an unknown gender is filled in; the known voice stays")
        assertEquals(KnownSpeaker("S2", CastGender.FEMALE, CastAge.CHILD, "high"), r.speakers[1])
        assertTrue(r.speakers.none { it.confirmed }, "everything stays a suggestion")
        assertEquals(listOf("S1" to 5, "S2" to 2), r.samples.map { it.speakerId to it.audio.single().toInt() }, "S1 keeps its sample; S2's is its line b")
        assertEquals(1, r.requests)
    }

    @Test
    fun aConfirmedSpeakerIsNeverChanged() = runTest {
        val (fake, _) = scripted("""{"speakers":[{"id":"S1","gender":"FEMALE","age":"CHILD","voice":"other"}],"lines":[{"n":1,"speaker":"S1","gender":"MALE"}]}""")
        val known = listOf(KnownSpeaker("S1", CastGender.MALE, CastAge.UNKNOWN, "", name = "U Ba", confirmed = true))
        val chunk = SpeakerPass.Chunk(0, 1_000, listOf(line("a", 0, 1_000)))
        assertEquals(known, assertIs<AiResult.Ok<SpeakerPass.Outcome>>(SpeakerPass(fake).run(chunk, clips, known)).value.speakers)
    }

    @Test
    fun aRepairAsksOnlyLinesWithAnUnlistedOrWrongGenderSpeakerOrNoAnswer() = runTest {
        val (fake, asked) = scripted(
            """{"speakers":[{"id":"S1","gender":"MALE","age":"ADULT","voice":"x"}],"lines":[{"n":1,"speaker":"S1","gender":"MALE"},""" +
                """{"n":2,"speaker":"S9","gender":"MALE"},{"n":3,"speaker":"S1","gender":"FEMALE"}]}""",
            """{"speakers":[{"id":"S2","gender":"FEMALE","age":"ADULT","voice":"y"}],"lines":[{"n":2,"speaker":"S1","gender":"MALE"},{"n":3,"speaker":"S2","gender":"FEMALE"}]}""",
        )
        val r = assertIs<AiResult.Ok<SpeakerPass.Outcome>>(SpeakerPass(fake).run(abc, clips, emptyList())).value
        assertEquals(mapOf("a" to "S1", "b" to "S1", "c" to "S2"), r.lines)
        assertEquals(listOf(2, 3), asked[1].lines.map { it.n })
        assertEquals(listOf(2, 3), asked[1].lines.map { it.audio.single().toInt() }, "the repair sends those lines' own sound again")
        assertEquals(listOf("S1"), asked[1].known.map { it.id }, "the repair round knows the speakers of the first answer")
        val note = asked[1].note.orEmpty()
        assertTrue("speaker S9 is not in the speakers list" in note && "the voice of line 3 is FEMALE but S1 is MALE" in note, note)
        assertEquals(2, r.requests)
    }

    @Test
    fun aSpeakerOnlyARefusedLineNamedIsNotKnownInTheRepair() = runTest {
        // The first answer makes up speaker S5 (MALE) for a FEMALE voice: refused. The repair must not list that speaker
        // as known, and a line it then gives to the speaker without listing it again is refused too.
        val (fake, asked) = scripted(
            """{"speakers":[{"id":"S5","gender":"MALE","age":"ADULT","voice":"x"}],"lines":[{"n":1,"speaker":"S5","gender":"FEMALE"}]}""",
            """{"speakers":[],"lines":[{"n":1,"speaker":"S5","gender":"MALE"}]}""",
        )
        val r = assertIs<AiResult.Ok<SpeakerPass.Outcome>>(SpeakerPass(fake).run(SpeakerPass.Chunk(0, 1_000, listOf(line("a", 0, 1_000))), clips, emptyList())).value
        assertTrue(asked.drop(1).all { it.known.isEmpty() }, asked.map { q -> q.known.map { it.id } }.toString())
        assertTrue(r.lines.isEmpty(), r.lines.toString())
        assertTrue(r.speakers.isEmpty(), r.speakers.toString())
        assertTrue("S5" in r.unresolved.getValue("a"), r.unresolved.toString())
    }

    @Test
    fun linesStillInvalidAfterTwoRepairsAreUnresolvedNotGuessed() = runTest {
        val (fake, asked) = scripted("""{"speakers":[],"lines":[{"n":1,"speaker":"S4","gender":"MALE"}]}""")
        val r = assertIs<AiResult.Ok<SpeakerPass.Outcome>>(SpeakerPass(fake).run(SpeakerPass.Chunk(0, 1_000, listOf(line("a", 0, 1_000))), clips, emptyList())).value
        assertEquals(3, asked.size)
        assertTrue(r.lines.isEmpty())
        assertTrue("S4" in r.unresolved.getValue("a"), r.unresolved.toString())
    }

    @Test
    fun theOfflineFakeAnswersEveryLineAndAMissingClipFailsTheRequest() = runTest {
        val r = assertIs<AiResult.Ok<SpeakerPass.Outcome>>(SpeakerPass(FakeTranscribeProvider()).run(abc, clips, emptyList())).value
        assertEquals(mapOf("a" to "S1", "b" to "S2", "c" to "S1"), r.lines)
        assertEquals(listOf(CastGender.MALE, CastGender.FEMALE), r.speakers.map { it.gender })
        assertEquals(mapOf("a" to "line 1", "b" to "line 2", "c" to "line 3"), r.heard)
        assertIs<AiResult.Failed>(SpeakerPass(FakeTranscribeProvider()).run(abc, clips - "b", emptyList()))
    }
}
