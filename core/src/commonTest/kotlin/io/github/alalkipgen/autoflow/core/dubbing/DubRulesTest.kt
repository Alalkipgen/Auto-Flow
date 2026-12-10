package io.github.alalkipgen.autoflow.core.dubbing

import io.github.alalkipgen.autoflow.core.model.CoreJson
import io.github.alalkipgen.autoflow.core.model.DubOriginal
import io.github.alalkipgen.autoflow.core.model.DubApproval
import io.github.alalkipgen.autoflow.core.model.DubbingTool
import io.github.alalkipgen.autoflow.core.model.Mode
import io.github.alalkipgen.autoflow.core.model.Project
import io.github.alalkipgen.autoflow.core.model.ProjectCompat
import io.github.alalkipgen.autoflow.core.model.SourceVideo
import io.github.alalkipgen.autoflow.core.model.SubtitlesTool
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleCue
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleDoc
import kotlin.test.*
import kotlin.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

/** The Dub script gates — translated lines, the length limit, approval bound to the spoken lines. */
class DubRulesTest {
    private val max = 600_000L
    private val doc = SubtitleDoc(source = "srt", nextId = 4, cues = listOf(
        SubtitleCue("c1", 0, 1_500, "Hello.", textMy = "မင်္ဂလာပါ။"),
        SubtitleCue("c2", 2_000, 4_000, "How are you?", textMy = "နေကောင်းလား။"),
        SubtitleCue("c3", 4_500, 6_000, "Fine.", textMy = "ကောင်းပါတယ်။"),
    ))

    @Test fun spokenFollowsTheSubtitleTextUntilChanged() {
        assertEquals("မင်္ဂလာပါ။", DubRules.spoken(doc.cues[0]))
        val edited = DubRules.setSpoken(doc, "c2", "  နေကောင်းရဲ့လား  ")
        assertEquals("နေကောင်းရဲ့လား", edited.cues[1].spokenMy)
        assertEquals("နေကောင်းရဲ့လား", DubRules.spoken(edited.cues[1]))
        assertEquals("နေကောင်းလား။", edited.cues[1].textMy, "the subtitle text is never changed")
        assertNull(DubRules.setSpoken(edited, "c2", "နေကောင်းလား။").cues[1].spokenMy, "the subtitle text again = follow it")
        assertNull(DubRules.setSpoken(edited, "c2", " ").cues[1].spokenMy, "blank = use the subtitle text")
        assertEquals(edited, DubRules.setSpoken(edited, "c9", "x"))
    }

    @Test fun scriptOpensOnlyWhenEveryLineIsTranslatedAndTheVideoFits() {
        assertNull(DubRules.canOpenScript(60_000, max, doc))
        assertEquals(DubBlock.NO_VIDEO, DubRules.canOpenScript(null, max, doc))
        assertEquals(DubBlock.TOO_LONG, DubRules.canOpenScript(600_001, max, doc))
        assertNull(DubRules.canOpenScript(600_000, max, doc), "exactly the limit is allowed")
        assertEquals(DubBlock.NO_LINES, DubRules.canOpenScript(60_000, max, null))
        assertEquals(DubBlock.NO_LINES, DubRules.canOpenScript(60_000, max, doc.copy(cues = emptyList())))
        val missing = doc.copy(cues = doc.cues.mapIndexed { i, c -> if (i == 1) c.copy(textMy = " ") else c })
        assertEquals(DubBlock.NOT_TRANSLATED, DubRules.canOpenScript(60_000, max, missing))
        assertEquals(listOf("c2"), DubRules.notTranslated(missing))
        assertFalse(DubRules.tooLong(10_000_000, 0), "0 = no limit")
    }

    @Test fun approvalHoldsOnlyForTheSpokenLinesItWasGivenFor() {
        val tool = DubbingTool()
        assertEquals(DubBlock.NOT_APPROVED, DubRules.canSpeak(60_000, max, tool, doc))
        val approved = assertNotNull(DubRules.approve(tool, 60_000, max, doc, at = 1_000))
        assertEquals(1_000, approved.scriptApproved?.at)
        assertTrue(DubRules.isApproved(approved, doc))
        assertNull(DubRules.canSpeak(60_000, max, approved, doc))
        assertNull(DubRules.approve(tool, 60_000, max, doc.copy(cues = doc.cues.map { it.copy(textMy = null) }), 1), "untranslated cannot be approved")

        val spokenChanged = DubRules.setSpoken(doc, "c3", "ကောင်းတယ်")
        assertFalse(DubRules.isApproved(approved, spokenChanged), "editing a spoken line clears the approval")
        assertNull(DubRules.afterEdit(approved, spokenChanged).scriptApproved)
        assertEquals(approved, DubRules.afterEdit(approved, doc), "no change keeps it")
        val subtitleChanged = doc.copy(cues = doc.cues.map { if (it.id == "c1") it.copy(textMy = "ဟယ်လို။") else it })
        assertFalse(DubRules.isApproved(approved, subtitleChanged), "a line following its subtitle text changed too")
        val retimed = doc.copy(cues = doc.cues.map { if (it.id == "c1") it.copy(endMs = 1_400) else it })
        assertTrue(DubRules.isApproved(approved, retimed), "a line's times are not what is approved")
        assertEquals(approved, DubRules.afterEdit(approved, retimed, doc))
        assertNotEquals(DubRules.timingHash(doc), DubRules.timingHash(retimed), "the fit is checked again")
        assertEquals(DubRules.hash(doc), DubRules.hash(retimed))
        val originalChanged = doc.copy(cues = doc.cues.map { if (it.id == "c1") it.copy(text = "Hi.") else it })
        assertTrue(DubRules.isApproved(approved, originalChanged), "the original text is not spoken")
    }

    @Test fun anOlderApprovalWithTimesStaysAndMovesToTheNewHashOnSave() {
        // Approved before timing edits: the hash had the times in it.
        val old = DubbingTool(scriptApproved = DubApproval(DubRules.legacyHash(doc), 7))
        assertTrue(DubRules.isApproved(old, doc), "an older project opens approved")
        assertNull(DubRules.canSpeak(60_000, max, old, doc))
        val retimed = doc.copy(cues = doc.cues.map { if (it.id == "c2") it.copy(startMs = it.startMs + 100, endMs = it.endMs + 100) else it })
        assertFalse(DubRules.isApproved(old, retimed), "the older hash fits only the doc it was given for")
        val moved = DubRules.afterEdit(old, retimed, doc)
        assertEquals(DubApproval(DubRules.hash(retimed), 7), moved.scriptApproved, "a nudge keeps it, saved with the new hash")
        assertTrue(DubRules.isApproved(moved, retimed))
        assertEquals(DubApproval(DubRules.hash(doc), 7), DubRules.afterEdit(old, doc).scriptApproved, "any save moves it")
        assertNull(DubRules.afterEdit(old, DubRules.setSpoken(retimed, "c1", "ဟယ်လို"), doc).scriptApproved, "a spoken change still clears it")
        assertNull(DubRules.afterEdit(old, retimed).scriptApproved, "without the version before, a changed older doc is not known")
    }

    @Test fun dubbingProjectRoundTripsAndOtherProjectsNeverWriteTheKey() {
        val p = Project(id = "id-d", name = "Dub", mode = Mode.DUBBING, createdAt = Instant.parse("2026-11-21T08:00:00Z"),
            updatedAt = Instant.parse("2026-11-21T08:00:00Z"), subtitles = SubtitlesTool(video = SourceVideo("source/movie.mp4", 9, 60_000, 1280, 720)),
            dubbing = DubbingTool(original = DubOriginal(DubOriginal.MUTE, 0.0)))
        val encoded = CoreJson.encodeToString(p)
        assertEquals(p, CoreJson.decodeFromString<Project>(encoded))
        assertFalse(ProjectCompat.madeByNewerApp(encoded.encodeToByteArray()))
        assertFalse("dubbing" in Json.parseToJsonElement(CoreJson.encodeToString(p.copy(dubbing = null))).jsonObject)
        assertEquals(0.15, DubbingTool().original.volume)
        assertEquals(DubOriginal.LOWER, DubbingTool().original.mode)
    }

    @Test fun slotRunsToTheNextLineLessTheGapAndTheLastToTheVideoEnd() {
        assertEquals(listOf(1_900L, 2_400L, 4_000L), DubRules.slots(doc, 8_500, 100))
        val tight = doc.copy(cues = listOf(doc.cues[0], doc.cues[1].copy(startMs = 1_550)))
        assertEquals(listOf(1_500L, 2_450L), DubRules.slots(tight, 4_000, 100)) // never shorter than the line; video end below the line end
    }

    /** Voice offset: held to −1 s…+2 s, never before 0 or into the voice before it; no offsets = every line at its time. */
    @Test fun aVoiceOffsetMovesOnlyThatVoiceAndNeverIntoThePreviousOne() {
        assertEquals(listOf(0L, 2_000L, 4_500L), DubRules.places(null, doc, 8_500, 100).map { it.startMs })
        val t = DubRules.withVoiceOffset(DubRules.withVoiceOffset(DubbingTool(), "c2", -5_000), "c3", 9_000)
        assertEquals(mapOf("c2" to -1_000L, "c3" to 2_000L), t.voiceOffsets, "held to the range")
        assertEquals(emptyMap<String, Long>(), DubRules.withVoiceOffset(t, "c2", 0).voiceOffsets - "c3", "0 = Reset removes it")
        // c1's voice is heard for 1 400 ms: c2 wants 1 000 but starts after it plus the gap; c3 at 4 500 + 2 000.
        val heard = DubRules.places(t, doc, 8_500, 100) { i, _ -> if (i == 0) 1_400L else 1_000L }
        assertEquals(listOf(0L, 1_500L, 6_500L), heard.map { it.startMs })
        // c2's slot runs to c3's moved start less the gap; c1 keeps its own length (c2 wants 1 000).
        assertEquals(listOf(1_500L, 4_900L, 2_000L), heard.map { it.slotMs })
        assertEquals(0L, DubRules.effectiveStartMs(DubRules.withVoiceOffset(DubbingTool(), "c1", -800), doc.cues[0], null, false, 100), "never before 0")
        // A later line with no offset after a moved one still waits for its voice.
        assertEquals(2_100L, DubRules.effectiveStartMs(null, doc.cues[1], 2_000, previousMoved = true, minGapMs = 100))
        assertEquals(2_000L, DubRules.effectiveStartMs(null, doc.cues[1], 2_000, previousMoved = false, minGapMs = 100), "as before")
        val json = CoreJson.encodeToString(DubbingTool.serializer(), DubbingTool())
        assertFalse("voiceOffsets" in json, "not written until set: $json")
        assertEquals(t, CoreJson.decodeFromString(DubbingTool.serializer(), CoreJson.encodeToString(DubbingTool.serializer(), t)))
    }

    /** Past 10 minutes only with the owner's consent, and only for that video: a replaced video asks again. */
    @Test fun theLengthConsentIsBoundToTheVideo() {
        val config = io.github.alalkipgen.autoflow.core.config.ToolsConfig.Dubbing()
        val long = SourceVideo("source/movie.mp4", 9_000_000_000, 2 * 3_600_000L)
        assertEquals(600_000, DubRules.limitMs(DubbingTool(), long, config), "no consent: the 10-minute limit")
        assertTrue(DubRules.tooLong(long.durationMs, DubRules.limitMs(DubbingTool(), long, config)))
        val agreed = DubRules.consent(DubbingTool(), long)
        assertEquals(DubRules.videoKey(long), agreed.lengthOk)
        assertEquals(0, DubRules.limitMs(agreed, long, config), "customMaxMs 0: no limit")
        assertFalse(DubRules.tooLong(long.durationMs, DubRules.limitMs(agreed, long, config)))
        assertEquals(4 * 3_600_000L, DubRules.limitMs(agreed, long, config.copy(customMaxMs = 4 * 3_600_000L)))
        assertEquals(600_000, DubRules.limitMs(agreed, long, config.copy(customMaxMs = 60_000)), "never below the limit")
        for (other in listOf(long.copy(file = "source/movie-2.mp4"), long.copy(sizeBytes = 9_000_000_001), long.copy(durationMs = 3 * 3_600_000L))) {
            assertEquals(600_000, DubRules.limitMs(agreed, other, config), "a replaced video asks again: $other")
        }
        assertEquals(600_000, DubRules.limitMs(agreed, null, config))
        val json = CoreJson.encodeToString(DubbingTool.serializer(), DubbingTool())
        assertFalse("lengthOk" in json, "not written until given: $json")
        assertEquals(agreed, CoreJson.decodeFromString(DubbingTool.serializer(), CoreJson.encodeToString(DubbingTool.serializer(), agreed)))
    }
}
