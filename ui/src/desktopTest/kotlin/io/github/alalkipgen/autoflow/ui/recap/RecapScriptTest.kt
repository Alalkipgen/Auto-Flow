package io.github.alalkipgen.autoflow.ui.recap

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.JsonSchema
import io.github.alalkipgen.autoflow.ai.TextProvider
import io.github.alalkipgen.autoflow.ai.fake.FakeTextProvider
import io.github.alalkipgen.autoflow.ai.prompts.PromptsV2
import io.github.alalkipgen.autoflow.ai.recap.RecapScriptGenerator
import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.model.Mode
import io.github.alalkipgen.autoflow.core.recap.Recap
import io.github.alalkipgen.autoflow.core.recap.RecapV2
import io.github.alalkipgen.autoflow.core.recap.RecapMovie
import io.github.alalkipgen.autoflow.core.recap.RecapRulesV2
import io.github.alalkipgen.autoflow.core.recap.RecapScene
import io.github.alalkipgen.autoflow.core.recap.RecapScript
import io.github.alalkipgen.autoflow.core.recap.RecapStyle
import io.github.alalkipgen.autoflow.core.store.ProjectStore
import io.github.alalkipgen.autoflow.ui.projects.CurrentProject
import io.github.alalkipgen.autoflow.ui.projects.OpenProject
import io.github.alalkipgen.autoflow.ui.projects.ProjectIndex
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import io.github.alalkipgen.autoflow.ui.settings.FakePicker
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

/** Movie Recap slice (b): summary, subtitles, Gemini / manual script, edit, approve. */
class RecapScriptTest {
    private val fs = InMemoryFileSystem()
    private val store = ProjectStore(fs)
    private val current = CurrentProject()
    private val session = ProjectSession(fs, store, ProjectIndex(fs, "/h/projects.json"), current)
    private val picker = FakePicker(files = listOf("/dl/film.srt"))
    private val text = FakeTextProvider()

    private fun model(scope: kotlinx.coroutines.CoroutineScope) =
        RecapModel(session, fs, null, picker, scope, RecapScriptGenerator(text))

    private fun open() {
        val p = (store.create("/p/R.autoflow", "R", Mode.MOVIE_RECAP) as CoreResult.Ok).value
        val scenes = listOf(RecapScene(0, 10_000), RecapScene(10_000, 20_000, picked = true), RecapScene(20_000, 30_000, picked = true))
        current.set(OpenProject("/p/R.autoflow", p.copy(recap = RecapV2(rightsConfirmed = true, movie = RecapMovie("source/movie.mp4", 9, 30_000), scenes = scenes))))
        fs.createDirectories("/dl")
        fs.writeDurably("/dl/film.srt", "\uFEFF1\n00:00:11,000 --> 00:00:12,500\nWhere are you?\n\n2\n00:00:21,000 --> 00:00:22,000\nHere.\n".encodeToByteArray())
    }

    private fun recap() = current.state.value!!.project.recap!!

    @Test
    fun geminiScriptEditAndApprove() = runTest {
        open()
        val m = model(this)
        assertNull(m.writeScript())
        assertEquals("Type a summary or import subtitles (.srt) first", m.state.value.message)

        m.setSummary("A boy waits.")
        assertEquals("A boy waits.", session.readSource(RecapModel.SUMMARY_FILE))
        m.importSubtitles()!!.join()
        assertEquals("source/subtitles.srt", recap().subtitles)
        assertEquals("Subtitles ready: 2 lines.", m.state.value.message)
        m.setStyle(RecapStyle.COMMENTARY)
        // ≈ before the run: the two picked scenes fit one request.
        val cost = assertNotNull(m.scriptCost(io.github.alalkipgen.autoflow.ai.usage.CostRates()))
        assertEquals(1, cost.requests)
        assertTrue(cost.lowTokens in 1..cost.highTokens)

        m.writeScript()!!.join()
        val script = assertNotNull(m.state.value.script)
        assertEquals(RecapScript.SOURCE_GEMINI, script.source)
        assertEquals(RecapStyle.COMMENTARY, script.style)
        assertEquals(listOf(10_000L to 20_000L, 20_000L to 30_000L), script.segments.map { it.startMs to it.endMs })
        assertTrue(script.segments.all { it.textMy.isNotBlank() })
        assertFalse(recap().scriptApproved)
        assertNull(m.state.value.job)

        assertTrue(m.saveSegment(0, "  ကောင်လေး စောင့်နေတယ်  "))
        assertEquals("ကောင်လေး စောင့်နေတယ်", m.state.value.script!!.segments[0].textMy)
        assertTrue(m.approveScript())
        assertTrue(recap().scriptApproved)
        assertTrue(RecapRulesV2.canVoice(recap(), m.state.value.story).allowed)

        // Editing again clears the approval. Changing the picks does not make a v2 story outdated (docs/specs/movie-recap.md:
        // picks only build the first story; only a clip outside the movie does) — the v1 "segments = picks" rule
        // is gone.
        assertTrue(m.saveSegment(1, "ဒီမှာ"))
        assertFalse(recap().scriptApproved)
        val clips = m.state.value.story!!.blocks.map { it.clips }
        m.togglePick(0)
        assertEquals(clips, m.state.value.story!!.blocks.map { it.clips })
        assertTrue(m.approveScript())
        assertTrue(recap().scriptApproved)
    }

    @Test
    fun writeItMyselfStartsEmptyAndCannotBeApprovedBlank() = runTest {
        open()
        val m = model(this)
        assertTrue(m.writeManually())
        val script = assertNotNull(m.state.value.script)
        assertEquals(RecapScript.SOURCE_MANUAL, script.source)
        assertEquals(2, script.segments.size)
        assertFalse(m.approveScript())
        assertEquals("Every picked scene needs narration text", m.state.value.message)
        m.saveSegment(0, "က")
        m.saveSegment(1, "ခ")
        assertTrue(m.approveScript())
        assertEquals(0, text.calls)
    }
    /** Answers every scene a prompt lists with "t<n>", except the calls [fail] picks. */
    private class Parts(var fail: (call: Int) -> AiResult<JsonElement>? = { null }) : TextProvider {
        val asked = mutableListOf<List<Int>>()
        val systems = mutableListOf<String?>(); val prompts = mutableListOf<String>()
        override suspend fun json(prompt: String, schema: JsonSchema, system: String?): AiResult<JsonElement> {
            systems += system; prompts += prompt
            val scenes = Regex("""(?m)^scene (\d+):""").findAll(prompt).map { it.groupValues[1].toInt() }.toList()
            asked += scenes
            fail(asked.size)?.let { return it }
            return AiResult.Ok(Json.parseToJsonElement("""{"segments":[${scenes.joinToString(",") { """{"scene":$it,"textMy":"t$it"}""" }}]}"""))
        }
    }

    /** Seven picked scenes of 100 s: longer than one request, so three parts of three, three and one. */
    private fun openLong() {
        val p = (store.create("/p/R.autoflow", "R", Mode.MOVIE_RECAP) as CoreResult.Ok).value
        val scenes = List(7) { RecapScene(it * 100_000L, (it + 1) * 100_000L, picked = true) }
        current.set(OpenProject("/p/R.autoflow", p.copy(recap = RecapV2(rightsConfirmed = true, movie = RecapMovie("source/movie.mp4", 9, 700_000), scenes = scenes))))
    }

    @Test
    fun aLongScriptKeepsFinishedPartsAfterAFailureAndContinuesFromThem() = runTest {
        openLong()
        val parts = Parts { call -> if (call == 2) AiResult.Failed("blocked", "Answer blocked: SAFETY") else null }
        val m = RecapModel(session, fs, null, picker, this, RecapScriptGenerator(parts))
        m.setSummary("A long day.")
        m.writeScript()!!.join()
        // The Story is only replaced once every scene has a text; the finished part is kept on disk.
        assertTrue(m.state.value.story?.blocks.orEmpty().none { it.textMy.isNotBlank() })
        assertEquals("Gemini: Answer blocked: SAFETY — 3 of 7 scenes are kept. ✨ Write script continues from there.", m.state.value.message)
        assertTrue(fs.exists("/p/R.autoflow/.cache/script-draft.json"))
        assertEquals(listOf(listOf(1, 2, 3), listOf(4, 5, 6)), parts.asked)

        parts.fail = { null }
        m.writeScript()!!.join()
        assertEquals(listOf(listOf(4, 5, 6), listOf(7)), parts.asked.drop(2))
        val story = assertNotNull(m.state.value.story)
        assertEquals((1..7).map { "t$it" }, story.blocks.map { it.textMy })
        // Done: the next run asks again for everything.
        m.writeScript()!!.join()
        assertEquals(listOf(listOf(1, 2, 3), listOf(4, 5, 6), listOf(7)), parts.asked.drop(4))
    }

    /** A timed-out part may already be billed: the run pauses after one request, and the next run asks that part in halves. */
    @Test
    fun aTimedOutPartPausesAndTheNextRunAsksItInHalves() = runTest {
        openLong()
        val parts = Parts { call -> if (call == 2) AiResult.Failed(io.github.alalkipgen.autoflow.ai.AiCodes.TIMEOUT, "m gave no answer within 180 s") else null }
        val m = RecapModel(session, fs, null, picker, this, RecapScriptGenerator(parts))
        m.setSummary("A long day.")
        m.writeScript()!!.join()
        assertEquals(listOf(listOf(1, 2, 3), listOf(4, 5, 6)), parts.asked, "the part that timed out is not asked again by itself")
        assertEquals("Gemini: m gave no answer within 180 s — it was not asked again, so it is not paid twice; 3 of 7 scenes are kept. " +
            "✨ Write script asks the part that timed out in two halves.", m.state.value.message)
        assertTrue(m.state.value.story?.blocks.orEmpty().none { it.textMy.isNotBlank() })

        parts.fail = { null }
        m.writeScript()!!.join()
        assertEquals(listOf(listOf(4), listOf(5, 6), listOf(7)), parts.asked.drop(2))
        assertEquals((1..7).map { "t$it" }, assertNotNull(m.state.value.story).blocks.map { it.textMy })
    }

    @Test
    fun aChangedRequestDoesNotReuseTheKeptParts() = runTest {
        openLong()
        val parts = Parts { call -> if (call == 2) AiResult.RateLimited(60_000L) else null }
        val m = RecapModel(session, fs, null, picker, this, RecapScriptGenerator(parts))
        m.setSummary("A long day.")
        m.writeScript()!!.join()
        assertTrue(m.state.value.story?.blocks.orEmpty().none { it.textMy.isNotBlank() })
        parts.fail = { null }
        m.setSummary("A different day.")
        m.writeScript()!!.join()
        assertEquals(listOf(listOf(1, 2, 3), listOf(4, 5, 6), listOf(7)), parts.asked.drop(2))
        assertEquals(7, assertNotNull(m.state.value.story).blocks.size)
    }

    @Test
    fun thePromptSetWritesWithTheRulePackMarksTheStoryAndNeverResumesAnotherRatesDraft() = runTest {
        openLong()
        val parts = Parts { call -> if (call == 2) AiResult.RateLimited(60_000L) else null }
        var v2 = PromptsV2()
        val m = RecapModel(session, fs, null, picker, this, RecapScriptGenerator(parts), promptsV2 = { v2 })
        m.setSummary("A long day.")
        m.writeScript()!!.join()
        assertEquals(PromptsV2.RECAP_SYSTEM, parts.systems.first())
        assertTrue("(100 s, at most 398 syllables)" in parts.prompts.first(), parts.prompts.first())
        // Lint's rate changes: every scene is asked again instead of resuming the draft written for the other rate.
        v2 = PromptsV2(3.5)
        parts.fail = { null }
        m.writeScript()!!.join()
        assertEquals(listOf(listOf(1, 2, 3), listOf(4, 5, 6), listOf(7)), parts.asked.drop(2))
        assertEquals(PromptsV2.RECAP_SYSTEM, parts.systems.last())
        assertEquals(PromptsV2.VERSION, assertNotNull(m.state.value.story).prompts, "L9 checks the story")
        assertNull(assertNotNull(m.state.value.story).rate, "no Voice pace: lint keeps its own rate")
    }

    @Test
    fun theLockedVoicesVoicePaceSizesTheScriptAndIsSavedWithTheStory() = runTest {
        openLong()
        val open = assertNotNull(current.state.value)
        val lock = io.github.alalkipgen.autoflow.core.recap.VoiceLock("gemini", "tts-model", "Kore", "my")
        current.set(open.copy(project = open.project.copy(recap = open.project.recap?.copy(voiceLock = lock))))
        val pace = io.github.alalkipgen.autoflow.core.recap.VoicePaceStore()
        pace.record(listOf(io.github.alalkipgen.autoflow.core.recap.VoicePace.Measured("gemini/tts-model/Kore",
            io.github.alalkipgen.autoflow.core.recap.VoicePace.Sample(3.24, 120_000, 400), "takes")))
        val parts = Parts { null }
        val m = RecapModel(session, fs, null, picker, this, RecapScriptGenerator(parts), voicePace = pace)
        assertEquals(3.2, m.voicePace()?.rate)
        assertEquals("Voice pace: Kore 3.2 syllables/s (measured)", voicePaceLine(assertNotNull(m.voicePace())))
        m.setSummary("A long day.")
        m.writeScript()!!.join()
        // 3.24 → 3.2 syllables/s for the whole run: 99.6 s × 3.2 = 318 (at 4.0: 398); the system prompt is the same.
        assertTrue(parts.prompts.all { "(100 s, at most 318 syllables)" in it }, parts.prompts.first())
        assertEquals(PromptsV2.RECAP_SYSTEM, parts.systems.first())
        assertEquals(3.2, assertNotNull(m.state.value.story).rate, "lint checks the story at the rate it was written for")
    }
}
