package io.github.alalkipgen.autoflow.core.dubbing

import io.github.alalkipgen.autoflow.core.model.CastAge
import io.github.alalkipgen.autoflow.core.model.CastGender
import io.github.alalkipgen.autoflow.core.model.CoreJson
import io.github.alalkipgen.autoflow.core.model.DubSpeaker
import io.github.alalkipgen.autoflow.core.model.DubbingTool
import io.github.alalkipgen.autoflow.core.recap.VoiceLock
import io.github.alalkipgen.autoflow.core.subtitles.Edit
import io.github.alalkipgen.autoflow.core.subtitles.SpeakerConfidence
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleCue
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleDoc
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleOps
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.JsonElement

class DubSpeakersTest {
    @Test fun oldProjectsAndSubtitleVersionsLoadAndWriteUnchanged() {
        // A dub from before multi-voice dubbing: no speakers written, and it reads back to the same bytes.
        val oldTool = CoreJson.encodeToString(DubbingTool.serializer(), DubbingTool(tone = "casual"))
        assertFalse("speakers" in oldTool, oldTool)
        assertEquals(oldTool, CoreJson.encodeToString(DubbingTool.serializer(), CoreJson.decodeFromString(DubbingTool.serializer(), oldTool)))
        // An `st` version of before (every cue wrote "speaker": null): same bytes, so the same artifact hash.
        val oldDoc = """{"schemaVersion":1,"source":"srt","derivedFrom":null,"lang":"en","nextId":3,"cues":[""" +
            """{"id":"c1","startMs":0,"endMs":1200,"text":"Hello","textMy":"မင်္ဂလာပါ","myFrom":"0a1b2c3d","myEdited":false,"spokenMy":null,"speaker":null},""" +
            """{"id":"c2","startMs":1500,"endMs":2600,"text":"Bye","textMy":null,"myFrom":null,"myEdited":false,"spokenMy":"သွားပြီ","speaker":null}]}"""
        val written = CoreJson.encodeToString(JsonElement.serializer(), CoreJson.parseToJsonElement(oldDoc)) // as the app wrote it
        val doc = CoreJson.decodeFromString(SubtitleDoc.serializer(), written)
        assertTrue(doc.cues.all { it.speaker == null && it.speakerConfidence == null })
        assertEquals(written, CoreJson.encodeToString(SubtitleDoc.serializer(), doc))
    }

    @Test fun newFieldsAreWrittenOnlyWhenSetAndReadBack() {
        val bare = DubSpeaker("S1")
        val bareJson = CoreJson.encodeToString(DubSpeaker.serializer(), bare)
        for (key in listOf("voice", "castId", "voiceEn", "sampleCue")) assertFalse("\"$key\"" in bareJson, bareJson)
        val full = DubSpeaker("S2", nameMy = "မမ", gender = CastGender.FEMALE, ageGroup = CastAge.ELDER,
            voice = VoiceLock("gemini", "tts-model", "Kore", "my"), castId = "P001", confirmed = true, voiceEn = "low, calm", sampleCue = "c7")
        val tool = DubbingTool(speakers = listOf(bare, full))
        assertEquals(tool, CoreJson.decodeFromString(DubbingTool.serializer(), CoreJson.encodeToString(DubbingTool.serializer(), tool)))
        val cue = SubtitleCue("c1", 0, 900, "Hi", speaker = "S2", speakerConfidence = SpeakerConfidence.SUGGESTED)
        val cueJson = CoreJson.encodeToString(SubtitleCue.serializer(), cue)
        assertTrue("\"SUGGESTED\"" in cueJson && "\"speakerConfidence\"" in cueJson, cueJson)
        assertEquals(cue, CoreJson.decodeFromString(SubtitleCue.serializer(), cueJson))
    }

    @Test fun idsCountUpAndSortByNumber() {
        assertEquals("S1", DubSpeakers.nextId(emptyList()))
        assertEquals("S4", DubSpeakers.nextId(listOf(DubSpeaker("S1"), DubSpeaker("S3"))))
        assertEquals("S2", DubSpeakers.nextId(listOf(DubSpeaker("S1"), DubSpeaker("narrator"))))
        assertEquals("S2", DubSpeakers.nextId(listOf(DubSpeaker("S1"), DubSpeaker("S999"))), "after S999 the lowest free id")
        val all = (1..999).map { DubSpeaker("S$it") }
        assertEquals(null, DubSpeakers.nextId(all), "never S1000")
        assertEquals(null, DubSpeakers.added(all))
        assertEquals(listOf("S2", "S10", "x"), DubSpeakers.sorted(listOf(DubSpeaker("x"), DubSpeaker("S10"), DubSpeaker("S2"))).map { it.id })
        assertTrue(DubSpeakers.isId("S12"))
        assertFalse(DubSpeakers.isId("S0"))
        assertFalse(DubSpeakers.isId("s1"))
    }

    @Test fun confidenceAssignAndLinesToCheck() {
        val none = SubtitleCue("c1", 0, 1, "a")
        val byHand = none.copy(id = "c2", speaker = "S1")
        val suggested = none.copy(id = "c3", speaker = "S2", speakerConfidence = SpeakerConfidence.SUGGESTED)
        val unsure = none.copy(id = "c4", speakerConfidence = SpeakerConfidence.UNSURE)
        val gone = none.copy(id = "c5", speaker = "S9", speakerConfidence = SpeakerConfidence.CONFIRMED)
        assertNull(DubSpeakers.confidence(none))
        assertEquals(SpeakerConfidence.CONFIRMED, DubSpeakers.confidence(byHand))
        assertEquals(SpeakerConfidence.SUGGESTED, DubSpeakers.confidence(suggested))
        assertEquals(SpeakerConfidence.UNSURE, DubSpeakers.confidence(unsure))

        val confirmed = DubSpeakers.assign(suggested, "S1")
        assertEquals("S1", confirmed.speaker)
        assertEquals(SpeakerConfidence.CONFIRMED, confirmed.speakerConfidence)
        val cleared = DubSpeakers.assign(confirmed, null)
        assertNull(cleared.speaker)
        assertNull(cleared.speakerConfidence)
        assertEquals(confirmed.text, suggested.text) // only the speaker changes

        val speakers = listOf(DubSpeaker("S1"), DubSpeaker("S2"))
        val cues = listOf(none, byHand, suggested, unsure, gone)
        assertEquals(listOf("c3", "c4", "c5"), DubSpeakers.toCheck(cues, speakers).map { it.id })
        assertEquals(mapOf<String?, Int>(null to 2, "S1" to 1, "S2" to 1, "S9" to 1), DubSpeakers.lineCounts(cues))
    }

    @Test fun splitKeepsTheSpeakerOnBothHalvesAndMergeKeepsTheFirst() {
        val doc = SubtitleDoc(source = "srt", nextId = 3, cues = listOf(
            SubtitleCue("c1", 0, 2000, "One.\nTwo.", speaker = "S2", speakerConfidence = SpeakerConfidence.SUGGESTED),
            SubtitleCue("c2", 2000, 3000, "Three.", speaker = "S1"),
        ))
        val split = (SubtitleOps.split(doc, "c1", 1000) as Edit.Done).doc
        assertEquals(listOf("S2", "S2", "S1"), split.cues.map { it.speaker })
        assertEquals(SpeakerConfidence.SUGGESTED, split.cues[1].speakerConfidence)
        val merged = (SubtitleOps.merge(doc, "c1") as Edit.Done).doc
        assertEquals("S2", merged.cues.single().speaker)
    }

    @Test fun confirmMergeAndAddAreTheUsersEdits() {
        val doc = SubtitleDoc(source = "srt", nextId = 5, cues = listOf(
            SubtitleCue("c1", 0, 1_000, "A", speaker = "S1", speakerConfidence = SpeakerConfidence.SUGGESTED),
            SubtitleCue("c2", 1_000, 2_000, "B", speaker = null, speakerConfidence = SpeakerConfidence.UNSURE),
            SubtitleCue("c3", 2_000, 3_000, "C", speaker = "S2", speakerConfidence = SpeakerConfidence.SUGGESTED),
            SubtitleCue("c4", 3_000, 4_000, "D", speaker = "S2"),
        ))
        // One line: suggested → confirmed; unsure → nobody; confirmed and empty lines stay.
        assertEquals(SpeakerConfidence.CONFIRMED, DubSpeakers.confirm(doc.cues[0]).speakerConfidence)
        assertEquals(null to null, DubSpeakers.confirm(doc.cues[1]).let { it.speaker to it.speakerConfidence })
        assertEquals(doc.cues[3], DubSpeakers.confirm(doc.cues[3]))
        // All suggested lines of one speaker.
        val s2 = DubSpeakers.confirmLines(doc, "S2")
        assertEquals(listOf(SpeakerConfidence.SUGGESTED, SpeakerConfidence.UNSURE, SpeakerConfidence.CONFIRMED, null), s2.cues.map { it.speakerConfidence })
        // Merge speaker S1 into S2: S1's lines move (still suggested), S2 keeps its facts and fills its gaps from S1.
        val speakers = listOf(DubSpeaker("S1", "မြ", CastGender.FEMALE, CastAge.ELDER, confirmed = true, sampleCue = "c1"),
            DubSpeaker("S2", gender = CastGender.MALE, voiceEn = "low"))
        val (merged, left) = DubSpeakers.merge(doc, speakers, "S1", "S2")!!
        assertEquals(listOf("S2", null, "S2", "S2"), merged.cues.map { it.speaker })
        assertEquals(SpeakerConfidence.SUGGESTED, merged.cues[0].speakerConfidence)
        assertEquals(listOf(DubSpeaker("S2", "မြ", CastGender.MALE, CastAge.ELDER, confirmed = true, voiceEn = "low", sampleCue = "c1")), left)
        assertNull(DubSpeakers.merge(doc, speakers, "S1", "S1"))
        assertNull(DubSpeakers.merge(doc, speakers, "S1", "S9"))
        // A speaker the user adds: the next id, confirmed; the label is the name, else the id.
        assertEquals(DubSpeaker("S3", confirmed = true), DubSpeakers.added(speakers))
        assertEquals(listOf("မြ", "S2"), speakers.map { DubSpeakers.label(it) })
    }
}
