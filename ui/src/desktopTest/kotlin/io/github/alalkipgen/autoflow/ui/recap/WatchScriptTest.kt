package io.github.alalkipgen.autoflow.ui.recap

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.JsonSchema
import io.github.alalkipgen.autoflow.ai.TextProvider
import io.github.alalkipgen.autoflow.ai.config.RecapScriptChunking
import io.github.alalkipgen.autoflow.ai.recap.RecapScriptGenerator
import io.github.alalkipgen.autoflow.ai.watch.StoryOutlinePass
import io.github.alalkipgen.autoflow.ai.watch.StoryOutlinePrompt
import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.model.ArtifactKind
import io.github.alalkipgen.autoflow.core.model.CoreJson
import io.github.alalkipgen.autoflow.core.model.Mode
import io.github.alalkipgen.autoflow.core.recap.RecapBlock
import io.github.alalkipgen.autoflow.core.recap.RecapClip
import io.github.alalkipgen.autoflow.core.recap.RecapMovie
import io.github.alalkipgen.autoflow.core.recap.RecapRulesV2
import io.github.alalkipgen.autoflow.core.recap.RecapV2
import io.github.alalkipgen.autoflow.core.store.ArtifactStore
import io.github.alalkipgen.autoflow.core.store.ProjectStore
import io.github.alalkipgen.autoflow.core.watch.Beat
import io.github.alalkipgen.autoflow.core.watch.BeatLedger
import io.github.alalkipgen.autoflow.core.watch.BeatLedgers
import io.github.alalkipgen.autoflow.core.watch.BeatRules
import io.github.alalkipgen.autoflow.core.watch.BeatType
import io.github.alalkipgen.autoflow.core.watch.RecapWatch
import io.github.alalkipgen.autoflow.ui.projects.CurrentProject
import io.github.alalkipgen.autoflow.ui.projects.OpenProject
import io.github.alalkipgen.autoflow.ui.projects.ProjectIndex
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import io.github.alalkipgen.autoflow.ui.settings.FakePicker
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

/**
 * P13-4 (next-level §9, D-176): ✨ Write script in Watch Mode — the story outline over the approved beats, the beats to
 * tell grouped into units, the script in parts with resume (the parts resume after a kill), each block keeping its beats.
 */
class WatchScriptTest {
    private val fs = InMemoryFileSystem()
    private val store = ProjectStore(fs)
    private val current = CurrentProject()
    private val session = ProjectSession(fs, store, ProjectIndex(fs, "/h/projects.json"), current)
    private val dir = "/p/Watch.autoflow"
    private val movie = RecapMovie("source/movie.mp4", 9_000, durationMs = 600_000, width = 1920, height = 1080)

    /** Outline requests get [outline]; script requests answer every scene listed with "t<n>", except where [hold] waits. */
    private class Gemini(var outline: String) : TextProvider {
        val outlines = mutableListOf<String>()
        val asked = mutableListOf<List<Int>>()
        val prompts = mutableListOf<String>()
        var hold: Int? = null
        val held = CompletableDeferred<Unit>()
        override suspend fun json(prompt: String, schema: JsonSchema, system: String?): AiResult<JsonElement> {
            if (system == StoryOutlinePrompt.SYSTEM) { outlines += prompt; return AiResult.Ok(Json.parseToJsonElement(outline)) }
            val scenes = Regex("""(?m)^scene (\d+):""").findAll(prompt).map { it.groupValues[1].toInt() }.toList()
            asked += scenes; prompts += prompt
            if (asked.size == hold) { held.complete(Unit); awaitCancellation() }
            return AiResult.Ok(Json.parseToJsonElement("""{"segments":[${scenes.joinToString(",") { """{"scene":$it,"textMy":"t$it"}""" }}]}"""))
        }
    }

    private fun model(gemini: Gemini, scope: kotlinx.coroutines.CoroutineScope, chunking: RecapScriptChunking = RecapScriptChunking()) =
        RecapModel(session, fs, null, FakePicker(), scope, RecapScriptGenerator(gemini, chunking), outliner = StoryOutlinePass(gemini))

    private fun open(beats: List<Beat>) {
        val p = (store.create(dir, "Watch", Mode.MOVIE_RECAP) as CoreResult.Ok).value
        val ledger = BeatLedger(movieKey = BeatLedgers.movieKey(movie), fps = 1.0, windows = 3, beats = beats)
        val put = ArtifactStore(fs, dir).put(CoreJson.encodeToString(BeatLedger.serializer(), ledger).encodeToByteArray(), ArtifactKind.BEAT_LEDGER, "json")
        val watch = RecapWatch((put as CoreResult.Ok).value.id, ledger.movieKey, approved = true)
        // No picked scenes, no summary, no subtitles: the approved ledger is the source.
        val saved = (store.save(dir, p.copy(recap = RecapV2(rightsConfirmed = true, movie = movie, watch = watch))) as CoreResult.Ok).value
        current.set(OpenProject(dir, saved))
    }

    private val recap get() = session.open!!.project.recap!!

    private fun beat(n: Int, start: Long, end: Long, importance: Int = 3, dialogue: String = "") =
        Beat(BeatRules.id(n), start, end, if (dialogue.isEmpty()) BeatType.VISUAL else BeatType.MIXED, "မြင်ကွင်း $n", dialogue, importance = importance)

    @Test fun theScriptIsPlannedFromTheApprovedBeatsAndEveryBlockKeepsItsBeats() = runTest {
        open(listOf(beat(1, 0, 5_000), beat(2, 6_000, 10_000, dialogue = "Run!"), beat(3, 40_000, 50_000), beat(4, 100_000, 110_000, 5)))
        val gemini = Gemini("""{"title":"Steel","summaryMy":"စက်ရုပ်တွေ ရန်ဖြစ်တယ်","anchors":[{"beat":"B004","note":"အဆုံး"}],"skip":["B003"]}""")
        val m = model(gemini, this)
        assertTrue(RecapRulesV2.canGenerateScript(recap, "", "").allowed)
        m.writeScript()!!.join()

        assertEquals(1, gemini.outlines.size)
        assertTrue("B003 0:40–0:50 (3) VISUAL: မြင်ကွင်း 3" in gemini.outlines.single(), "the outline sees every beat")
        assertEquals(listOf(listOf(1, 2)), gemini.asked, "one script request, one scene per unit")
        val prompt = gemini.prompts.single()
        assertTrue("\"Steel\"" in prompt)
        assertTrue("စက်ရုပ်တွေ ရန်ဖြစ်တယ်" in prompt, "the outline's story is the summary")
        assertTrue("scene 1: 0:00:00-0:00:10 (10 s, about 40 syllables) — seen: မြင်ကွင်း 1 မြင်ကွင်း 2 — dialogue: Run!\n" in prompt)
        assertTrue("scene 2: 0:01:40-0:01:50 (10 s, about 40 syllables) — seen: မြင်ကွင်း 4 — must tell: အဆုံး\n" in prompt)

        val story = assertNotNull(m.state.value.story)
        assertEquals(listOf(listOf(RecapClip(0, 5_000), RecapClip(6_000, 10_000)), listOf(RecapClip(100_000, 110_000))), story.blocks.map { it.clips })
        assertEquals(listOf(listOf("B001", "B002"), listOf("B004")), story.blocks.map { it.beatIds })
        assertEquals(listOf("t1", "t2"), story.blocks.map { it.textMy })
        assertTrue(RecapRulesV2.isCurrent(recap, story))
        assertFalse(recap.storyApproved)
        assertTrue("\"beatIds\"" in CoreJson.encodeToString(RecapBlock.serializer(), story.blocks[0]))
        assertFalse("beatIds" in CoreJson.encodeToString(RecapBlock.serializer(), RecapBlock("b", listOf(RecapClip(0, 1_000)))), "older blocks are written as before")

        // Again: the outline is kept (same ledger, target, title and summary); the script is asked again.
        m.writeScript()!!.join()
        assertEquals(1, gemini.outlines.size)
        assertEquals(2, gemini.asked.size)
        // A new summary is a new outline.
        m.setSummary("A war of robots.")
        m.writeScript()!!.join()
        assertEquals(2, gemini.outlines.size)
        assertTrue("A war of robots." in gemini.outlines.last())
    }

    @Test fun partsResumeAfterAKill() = runTest {
        // Nine beats of 18 s, 30 s apart: nine units, 162 s — over the 60 s single limit, so parts of three.
        open(List(9) { beat(it + 1, it * 30_000L, it * 30_000L + 18_000) })
        val gemini = Gemini("""{"title":"","summaryMy":"ဇာတ်လမ်း","anchors":[],"skip":[]}""").apply { hold = 2 }
        val chunking = RecapScriptChunking(singleMaxSeconds = 60, chunkSeconds = 60)
        val first = model(gemini, this, chunking)
        val job = first.writeScript()!!
        gemini.held.await()
        job.cancel() // the app is killed while part 2 is being written
        job.join()
        assertEquals(listOf(listOf(1, 2, 3), listOf(4, 5, 6)), gemini.asked)
        assertTrue(fs.exists("$dir/.cache/script-draft.json"))
        assertTrue(fs.exists("$dir/.cache/${WatchOutlines.FILE}"))

        // After a restart: no outline request, only the parts not finished.
        gemini.hold = null
        val again = model(gemini, this, chunking)
        again.writeScript()!!.join()
        assertEquals(1, gemini.outlines.size)
        assertEquals(listOf(listOf(4, 5, 6), listOf(7, 8, 9)), gemini.asked.drop(2))
        val story = assertNotNull(again.state.value.story)
        assertEquals((1..9).map { "t$it" }, story.blocks.map { it.textMy })
        assertEquals((1..9).map { listOf(BeatRules.id(it)) }, story.blocks.map { it.beatIds })
    }

    @Test fun overTheTargetTheLeastImportantBeatsGoAndNothingLeftSaysSo() = runTest {
        open(listOf(beat(1, 0, 15_000, 5), beat(2, 60_000, 75_000, 1), beat(3, 120_000, 135_000, 4)))
        session.open!!.let { o -> current.set(o.copy(project = o.project.copy(recap = o.project.recap!!.copy(targetMs = 30_000)))) }
        val gemini = Gemini("""{"title":"T","summaryMy":"ဇာတ်လမ်း","anchors":[],"skip":[]}""")
        val m = model(gemini, this)
        m.writeScript()!!.join()
        assertEquals(listOf(listOf("B001"), listOf("B003")), m.state.value.story!!.blocks.map { it.beatIds })

        gemini.outline = """{"title":"T","summaryMy":"ဇာတ်လမ်း","anchors":[],"skip":["B001","B002","B003"]}"""
        m.setSummary("other")
        val before = m.state.value.story
        m.writeScript()!!.join()
        assertEquals("No beats are left to tell: the outline skipped them all. Write the script again or edit the beats.", m.state.value.message)
        assertEquals(before, m.state.value.story, "the story is not replaced")
    }
}
