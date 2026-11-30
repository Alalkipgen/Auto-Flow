package io.github.alalkipgen.autoflow.ui.dubbing

import io.github.alalkipgen.autoflow.core.dubbing.DubRules
import io.github.alalkipgen.autoflow.core.model.CastAge
import io.github.alalkipgen.autoflow.core.model.CastGender
import io.github.alalkipgen.autoflow.core.model.DubSpeaker
import io.github.alalkipgen.autoflow.core.model.DubbingTool
import io.github.alalkipgen.autoflow.core.subtitles.SpeakerConfidence
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleDoc
import io.github.alalkipgen.autoflow.ui.subtitles.SubtitleVersions
import io.github.alalkipgen.autoflow.ui.subtitles.SubtitlesFixture
import io.github.alalkipgen.autoflow.ui.subtitles.SubtitlesFixture.Line
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * P12-3a: the user's speaker edits on the Dub script — pick a line's speaker, confirm a suggestion, split a line off to a
 * new speaker, rename / gender / age / confirm a speaker, confirm a speaker's lines, merge two speakers. A line change is a
 * new `st` version; a speaker-only change keeps the version; the dub script stays approved (speakers are not spoken text).
 */
class DubSpeakerEditsTest {
    internal companion object {
        val lines = listOf(
            Line(1_000, 3_000, "We have to leave tonight.", "ဒီည ထွက်သွားရမယ်။"),
            Line(10_000, 12_000, "Before the rain starts.", "မိုးမရွာခင် သွားရမယ်။"),
            Line(20_000, 22_000, "Trust me.", "ငါ့ကို ယုံပါ"),
            Line(30_000, 32_000, "Where are you going?", "ဘယ်သွားမလို့လဲ"))

        /** The speaker pass's suggestion: c1 + c3 S1 (male), c2 S2 (female), c4 unsure; nothing confirmed. */
        fun seed(f: SubtitlesFixture) {
            val versions = SubtitleVersions(f.session, f.fs, kotlin.time.Clock.System)
            val open = f.session.open!!
            val doc = versions.read(open.dir, open.project.subtitles!!.current!!)!!
            val who = mapOf("c1" to "S1", "c2" to "S2", "c3" to "S1")
            val seeded = doc.copy(cues = doc.cues.map { c ->
                who[c.id]?.let { c.copy(speaker = it, speakerConfidence = SpeakerConfidence.SUGGESTED) } ?: c.copy(speakerConfidence = SpeakerConfidence.UNSURE)
            })
            versions.save(open.dir, seeded) { p ->
                p.copy(dubbing = (p.dubbing ?: DubbingTool()).copy(speakers = listOf(
                    DubSpeaker("S1", gender = CastGender.MALE, voiceEn = "low, calm man", sampleCue = "c1"),
                    DubSpeaker("S2", gender = CastGender.FEMALE, voiceEn = "bright woman", sampleCue = "c2"))))
            }
        }
    }

    private class Harness(scope: CoroutineScope, withFs: Boolean = true) {
        val f = SubtitlesFixture(lines, 60_000, "Dub", scope, dub = true)
        val model = DubSpeakersModel(f.session, null, null, scope, fs = f.fs.takeIf { withFs })
        init {
            val script = DubScriptModel(f.session, f.fs)
            script.open(); check(script.approve())
            seed(f)
        }
        val open get() = f.session.open!!
        val version get() = open.project.subtitles!!.current!!
        val doc: SubtitleDoc get() = SubtitleVersions(f.session, f.fs, kotlin.time.Clock.System).read(open.dir, version)!!
        val speakers get() = open.project.dubbing!!.speakers
        fun cue(id: String) = doc.cues.single { it.id == id }.let { it.speaker to it.speakerConfidence }
        fun approved() = DubRules.isApproved(open.project.dubbing, doc)
    }

    private fun run(withFs: Boolean = true, body: Harness.() -> Unit) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try { Harness(scope, withFs).body() } finally { scope.cancel() }
    }

    @Test fun lineEditsAreNewVersionsAndTheScriptStaysApproved() = run {
        assertTrue(approved(), "seeding speakers keeps the approval")
        var v = version
        assertTrue(model.assign("c4", "S2"))
        assertEquals("S2" to SpeakerConfidence.CONFIRMED, cue("c4"))
        assertNotEquals(v, version); v = version
        assertTrue(model.confirmLine("c1"))
        assertEquals("S1" to SpeakerConfidence.CONFIRMED, cue("c1"))
        assertNotEquals(v, version); v = version
        assertTrue(model.assign("c1", "S1"), "the same choice again is fine")
        assertEquals(v, version, "…and writes nothing")
        assertTrue(model.assign("c2", null))
        assertEquals(null to null, cue("c2"), "nobody: nothing to check")
        assertTrue(approved(), "speakers are not the spoken text")
        assertEquals(listOf("S1", "S2"), speakers.map { it.id }, "nobody added or dropped by picking")
    }

    @Test fun confirmingAnUnsureLineMeansNobodyAndConfirmLinesTakesASpeakersSuggestions() = run {
        assertTrue(model.confirmLine("c4"))
        assertEquals(null to null, cue("c4"))
        assertTrue(model.confirmLines("S1"))
        assertEquals(listOf("S1" to SpeakerConfidence.CONFIRMED, "S1" to SpeakerConfidence.CONFIRMED), listOf(cue("c1"), cue("c3")))
        assertEquals("S2" to SpeakerConfidence.SUGGESTED, cue("c2"), "another speaker's lines wait")
        assertTrue(approved())
    }

    @Test fun aNewSpeakerSplitsALineOffAndMergeJoinsThemAgain() = run {
        val id = model.newSpeakerFor("c3")
        assertEquals("S3", id)
        assertEquals("S3" to SpeakerConfidence.CONFIRMED, cue("c3"))
        assertEquals(DubSpeaker("S3", confirmed = true), speakers.single { it.id == "S3" })
        assertEquals("S1" to SpeakerConfidence.SUGGESTED, cue("c1"), "only that line moved")
        assertTrue(model.merge("S3", "S1"))
        assertEquals("S1" to SpeakerConfidence.CONFIRMED, cue("c3"), "the line keeps how sure it was")
        assertEquals(listOf("S1", "S2"), speakers.map { it.id })
        assertTrue(model.merge("S2", "S1"))
        assertEquals("S1" to SpeakerConfidence.SUGGESTED, cue("c2"))
        val s1 = speakers.single()
        assertEquals(Triple("S1", CastGender.MALE, "low, calm man"), Triple(s1.id, s1.gender, s1.voiceEn), "into keeps what it has")
        assertTrue(s1.confirmed, "S3 was the user's")
        assertFalse(model.merge("S1", "S1"))
        assertFalse(model.merge("S9", "S1"))
        assertTrue(approved())
    }

    @Test fun speakerFactsKeepTheVersion() = run {
        val v = version
        assertTrue(model.rename("S1", "  ကိုအောင်  "))
        assertTrue(model.setGender("S2", CastGender.MALE))
        assertTrue(model.setAge("S2", CastAge.ELDER))
        assertTrue(model.confirmSpeaker("S2"))
        assertEquals(v, version, "no line changed")
        val (s1, s2) = speakers
        assertEquals("ကိုအောင်", s1.nameMy)
        assertFalse(s1.confirmed, "a name alone does not confirm")
        assertEquals(Triple(CastGender.MALE, CastAge.ELDER, true), Triple(s2.gender, s2.ageGroup, s2.confirmed))
        assertEquals(listOf("ကိုအောင်", "S2"), speakers.map { io.github.alalkipgen.autoflow.core.dubbing.DubSpeakers.label(it) })
        assertTrue(approved())
    }

    @Test fun withoutAFileSystemNothingIsSaved() = run(withFs = false) {
        val v = version
        assertFalse(model.assign("c4", "S2"))
        assertNull(model.newSpeakerFor("c1"))
        assertFalse(model.rename("S1", "x"))
        assertEquals(v, version)
        assertEquals(null to SpeakerConfidence.UNSURE, cue("c4"))
    }
}
