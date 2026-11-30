package io.github.alalkipgen.autoflow.core.dubbing

import io.github.alalkipgen.autoflow.core.model.CastAge
import io.github.alalkipgen.autoflow.core.model.CastGender
import io.github.alalkipgen.autoflow.core.model.Character
import io.github.alalkipgen.autoflow.core.model.CoreJson
import io.github.alalkipgen.autoflow.core.model.DubSpeaker
import io.github.alalkipgen.autoflow.core.subtitles.CastFact
import io.github.alalkipgen.autoflow.core.subtitles.CastLine
import io.github.alalkipgen.autoflow.core.subtitles.CastPair
import io.github.alalkipgen.autoflow.core.subtitles.SpeakerConfidence
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleCue
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleDoc
import io.github.alalkipgen.autoflow.core.subtitles.TranslateRequest
import io.github.alalkipgen.autoflow.core.text.BurmesePronouns
import io.github.alalkipgen.autoflow.core.text.PronounRegister
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

/** P12-4 (§6.8): who each dub line is said to, and what a translation is told about the speakers. */
class DubCastTest {
    private fun cue(id: String, start: Long, end: Long, speaker: String?, my: String? = null, conf: SpeakerConfidence? = null) =
        SubtitleCue(id, start, end, "x", textMy = my, speaker = speaker, speakerConfidence = conf)

    @Test fun theListenerIsTheOtherSpeakerOfTheNearestLine() {
        val cues = listOf(
            cue("c1", 0, 1_000, "S1"),
            cue("c2", 1_500, 2_500, "S2"),
            cue("c3", 2_600, 3_000, "S2"),
            cue("c4", 4_000, 5_000, "S1"),
            cue("c5", 30_000, 31_000, "S3"),
            cue("c6", 31_100, 32_000, null),
            cue("c7", 33_000, 34_000, "S4", conf = SpeakerConfidence.UNSURE),
        )
        val l = DubSpeakers.listeners(cues, 8_000)
        // c1 → S2 (after it); c2 → S1 (before, 500 ms); c3 → S1 (after, 1 000 ms, nearer than c1's 1 600 ms); c4 → S2.
        assertEquals(mapOf("c1" to "S2", "c2" to "S1", "c3" to "S1", "c4" to "S2"), l, "S3 has nobody near; unsure and empty lines count for nothing")
        // Edge: a tie goes to the line before; a gap beyond the limit is nobody.
        val tie = DubSpeakers.listeners(listOf(cue("a", 0, 1_000, "S1"), cue("b", 2_000, 3_000, "S2"), cue("c", 4_000, 5_000, "S3")), 8_000)
        assertEquals("S1", tie["b"])
        assertEquals(emptyMap(), DubSpeakers.listeners(listOf(cue("a", 0, 1_000, "S1"), cue("b", 10_000, 11_000, "S2")), 8_000))
    }

    @Test fun theCastHasTheLinesSpeakersAndThePairsRegister() {
        val doc = SubtitleDoc(source = SubtitleDoc.SOURCE_EDIT, nextId = 6, cues = listOf(
            cue("c1", 0, 1_000, "S1", "ကျွန်တော် သွားမယ်"),
            cue("c2", 1_500, 2_500, "S2", "ဟုတ်ကဲ့", SpeakerConfidence.SUGGESTED),
            cue("c3", 3_000, 4_000, "S1", "ခင်ဗျား လာမလား"),
            cue("c4", 4_500, 5_000, "S9"),
            cue("c5", 6_000, 7_000, null),
        ))
        val speakers = listOf(DubSpeaker("S2", "မမ", CastGender.FEMALE, confirmed = false), DubSpeaker("S1", castId = "P001", confirmed = true))
        val bible = listOf(Character("KO", "ကိုကို", castId = "P001", gender = CastGender.MALE, ageGroup = CastAge.ELDER, relationsMy = "မမ ရဲ့ အစ်ကို"))
        val cast = DubCast.of(doc, speakers, bible, BurmesePronouns())!!
        assertEquals(listOf(
            CastFact("S1", "ကိုကို", CastGender.MALE, CastAge.ELDER, "မမ ရဲ့ အစ်ကို", confirmed = true),
            CastFact("S2", "မမ", CastGender.FEMALE, CastAge.UNKNOWN, null, confirmed = false)), cast.speakers, "id order; the character fills what the speaker lacks")
        assertEquals(mapOf("c1" to CastLine("S1", "S2"), "c2" to CastLine("S2", "S1"), "c3" to CastLine("S1", "S2")), cast.lines,
            "S9 is not a speaker; c5 has none")
        assertEquals(listOf(CastPair("S1", "S2", PronounRegister.POLITE)), cast.pairs)
        assertEquals(listOf("ကျွန်တော်"), cast.male.iPolite, "the table's word only")
        assertEquals(listOf("နင်"), cast.female.youClose)
        assertNull(DubCast.of(doc.copy(cues = doc.cues.map { it.copy(speaker = null) }), speakers, bible, BurmesePronouns()))
    }

    @Test fun anOldRequestReadsAndWritesWithoutACast() {
        val old = """{"base":"st-1","style":"spoken","names":[],"replaceEdited":false,"contextLines":5,"batches":[["c1"]],"prompts":null}"""
        val r = CoreJson.decodeFromString(TranslateRequest.serializer(), old)
        assertNull(r.cast)
        assertFalse("cast" in CoreJson.encodeToString(TranslateRequest.serializer(), r))
    }
}
