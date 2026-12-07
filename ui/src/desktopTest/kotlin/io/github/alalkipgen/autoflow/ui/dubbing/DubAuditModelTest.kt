package io.github.alalkipgen.autoflow.ui.dubbing

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.JsonSchema
import io.github.alalkipgen.autoflow.ai.TextProvider
import io.github.alalkipgen.autoflow.ai.dubbing.AuditIssue
import io.github.alalkipgen.autoflow.ai.dubbing.DubAuditor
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
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import kotlin.test.*

/**
 * ✨ Check lines: chunks are saved as they come, so a stopped run sends only the rest and a line that did not
 * change is never asked again; a changed line (or one that got a speaker) is asked again; results are suggestions.
 */
class DubAuditModelTest {
    private val lines = listOf(
        Line(1_000, 3_000, "Call the police!", "Police ကို ခေါ်လိုက်"),
        Line(4_000, 6_000, "Fine.", "ကောင်းပြီ"),
        Line(7_000, 9_000, "Three men came.", "လူနှစ်ယောက် ရောက်လာတယ်"),
        Line(10_000, 12_000, "Run!", "ပြေး"),
        Line(13_000, 15_000, "Okay.", "အိုကေ"))

    /** Flags c1 (latin) and c3 (meaning); answers every other asked id as clean. [busyFrom] = the request that answers "busy". */
    private class Ai(val busyFrom: Int = Int.MAX_VALUE) : TextProvider {
        val asked = mutableListOf<List<String>>(); val prompts = mutableListOf<String>()
        override suspend fun json(prompt: String, schema: JsonSchema, system: String?): AiResult<JsonElement> {
            if (asked.size + 1 >= busyFrom) return AiResult.RateLimited(null, "busy")
            val o = Json.parseToJsonElement(prompt.substringBefore("\n\n")).jsonObject
            val items = o.getValue("lines").jsonArray.map { it.jsonObject }
            asked += items.map { it.getValue("id").jsonPrimitive.content }; prompts += prompt
            return AiResult.Ok(buildJsonObject {
                putJsonArray("lines") {
                    items.forEach { l ->
                        val id = l.getValue("id").jsonPrimitive.content; val my = l.getValue("textMy").jsonPrimitive.content
                        addJsonObject {
                            put("id", id)
                            when (id) {
                                "c1" -> { putJsonArray("issues") { add("latin") }; put("textMy", "ရဲကို ခေါ်လိုက်") }
                                "c3" -> { putJsonArray("issues") { add("meaning") }; put("textMy", "လူသုံးယောက် ရောက်လာတယ်") }
                                else -> { putJsonArray("issues") {}; put("textMy", my) }
                            }
                        }
                    }
                }
            })
        }
    }

    private fun withModel(ai: Ai, chunk: Int = 2, block: (SubtitlesFixture, DubAuditModel, DubScriptModel) -> Unit) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val f = SubtitlesFixture(lines, 60_000, "Dub", scope, dub = true)
            block(f, DubAuditModel(f.fs, DubAuditor(ai), scope, chunk = chunk), DubScriptModel(f.session, f.fs))
        } finally { scope.cancel() }
    }

    private fun doc(f: SubtitlesFixture): SubtitleDoc {
        val open = f.session.open!!
        return SubtitleVersions(f.session, f.fs, kotlin.time.Clock.System).read(open.dir, open.project.subtitles!!.current!!)!!
    }

    private fun DubAuditModel.runAll(f: SubtitlesFixture, script: DubScriptModel, speakers: Boolean = false): DubAuditRun {
        val open = f.session.open!!; val d = doc(f)
        runBlocking { start(open, d, script.rows(open, d), speakers)!!.join() }
        return run.value!!
    }

    @Test fun everyLineIsAskedOnceInChunksAndOnlyFlaggedLinesComeBack() = withModel(Ai()) { f, audit, script ->
        val open = f.session.open!!; val d = doc(f)
        val plan = audit.plan(open, d, script.rows(open, d), false)
        assertEquals(5, plan.lines); assertEquals(5, plan.todo); assertEquals(3, plan.estimate.requests)
        val r = audit.runAll(f, script)
        assertFalse(r.busy); assertEquals(5, r.checked); assertEquals(0, r.unresolved); assertNull(r.error)
        assertEquals(listOf(DubAuditRow("c1", 1, listOf(AuditIssue.LATIN), "Police ကို ခေါ်လိုက်", "ရဲကို ခေါ်လိုက်"),
            DubAuditRow("c3", 3, listOf(AuditIssue.MEANING), "လူနှစ်ယောက် ရောက်လာတယ်", "လူသုံးယောက် ရောက်လာတယ်")), r.rows)
        // Checked lines are known: nothing to send again, and the saved results are the same rows.
        assertEquals(0, audit.plan(open, d, script.rows(open, d), false).todo)
        assertEquals(r.rows, audit.saved(open, d, script.rows(open, d), false)!!.rows)
        assertTrue(f.fs.exists("${open.dir}/.cache/dub-audit.json"))
    }

    /** Answers that cannot be saved (a full disk) stop the run with why; it is never left busy. */
    @Test fun answersThatCannotBeSavedStopTheRunAndSayWhy() = withModel(Ai()) { f, _, script ->
        val full = object : io.github.alalkipgen.autoflow.core.io.FileSystem by f.fs {
            override fun writeDurably(path: String, bytes: ByteArray) =
                if ("dub-audit" in path) throw java.io.IOException("disk full") else f.fs.writeDurably(path, bytes)
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val r = DubAuditModel(full, DubAuditor(Ai()), scope, chunk = 2).runAll(f, script)
            assertFalse(r.busy); assertEquals(0, r.checked); assertEquals(5, r.unresolved); assertEquals("disk full", r.error)
        } finally { scope.cancel() }
    }

    @Test fun aStoppedRunGoesOnWithTheLinesNotCheckedYet() {
        val ai = Ai(busyFrom = 2)
        withModel(ai) { f, audit, script ->
            val r = audit.runAll(f, script)
            assertEquals(listOf(listOf("c1", "c2")), ai.asked, "the second chunk got busy")
            assertEquals(2, r.checked); assertEquals(3, r.unresolved); assertEquals("busy", r.error)
            // A new auditor that answers: only c3…c5 are sent; the saved c1 result is still there.
            val again = Ai()
            val next = DubAuditModel(f.fs, DubAuditor(again), CoroutineScope(Dispatchers.Unconfined), chunk = 2)
            val r2 = next.runAll(f, script)
            assertEquals(listOf(listOf("c3", "c4"), listOf("c5")), again.asked)
            assertEquals(listOf("c1", "c3"), r2.rows.map { it.id }); assertEquals(0, r2.unresolved)
        }
    }

    @Test fun aChangedLineOrOneThatGotASpeakerIsAskedAgain() {
        val ai = Ai()
        withModel(ai) { f, audit, script ->
            audit.runAll(f, script)
            assertTrue(script.setSpoken("c2", "ကောင်းပါပြီ"))
            ai.asked.clear()
            val r = audit.runAll(f, script)
            assertEquals(listOf(listOf("c2")), ai.asked)
            assertEquals(5, r.checked)
            // Speakers on: c4 and c5 get a speaker (and so a listener); their keys change, the other lines' do not.
            val versions = SubtitleVersions(f.session, f.fs, kotlin.time.Clock.System)
            val d = doc(f)
            versions.save(f.session.open!!.dir, d.copy(cues = d.cues.map { c -> if (c.id in setOf("c4", "c5"))
                c.copy(speaker = if (c.id == "c4") "S1" else "S2", speakerConfidence = SpeakerConfidence.CONFIRMED) else c })) { p ->
                p.copy(dubbing = (p.dubbing ?: DubbingTool()).copy(speakers = listOf(
                    DubSpeaker("S1", "ကိုကို", CastGender.MALE, confirmed = true), DubSpeaker("S2", "မမ", CastGender.FEMALE, confirmed = true))))
            }
            ai.asked.clear()
            audit.runAll(f, script, speakers = true)
            assertEquals(listOf(listOf("c4", "c5")), ai.asked)
            val o = Json.parseToJsonElement(ai.prompts.last()).jsonObject
            assertEquals("S1", o.getValue("lines").jsonArray[0].jsonObject.getValue("speaker").jsonPrimitive.content)
            assertTrue("pronouns" in o)
        }
    }

    @Test fun applyMarksTheRowAndALineChangedSinceIsStale() = withModel(Ai()) { f, audit, script ->
        audit.runAll(f, script)
        audit.applied("c1", script.setSpoken("c1", "ရဲကို ခေါ်လိုက်"))
        audit.applied("c3", false)
        val rows = audit.run.value!!.rows.associateBy { it.id }
        assertTrue(rows.getValue("c1").applied); assertFalse(rows.getValue("c1").stale)
        assertTrue(rows.getValue("c3").stale); assertFalse(rows.getValue("c3").applied)
        // c1 changed: its saved result no longer fits the line, so it is no longer among the saved results.
        val open = f.session.open!!; val d = doc(f)
        assertEquals(listOf("c3"), audit.saved(open, d, script.rows(open, d), false)!!.rows.map { it.id })
        assertEquals(1, audit.plan(open, d, script.rows(open, d), false).todo)
    }

    @Test fun withoutAnAuditorThereIsNothingToStart() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val f = SubtitlesFixture(lines, 60_000, "Dub", scope, dub = true)
            val audit = DubAuditModel(f.fs, null, scope)
            assertFalse(audit.available)
            val open = f.session.open!!; val d = doc(f)
            assertNull(audit.start(open, d, DubScriptModel(f.session, f.fs).rows(open, d), false))
        } finally { scope.cancel() }
    }
}
