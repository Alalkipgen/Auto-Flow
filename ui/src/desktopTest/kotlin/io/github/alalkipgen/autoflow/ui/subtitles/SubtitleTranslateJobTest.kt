package io.github.alalkipgen.autoflow.ui.subtitles

import io.github.alalkipgen.autoflow.ai.AiCodes
import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.JsonSchema
import io.github.alalkipgen.autoflow.ai.TextProvider
import io.github.alalkipgen.autoflow.ai.Usage
import io.github.alalkipgen.autoflow.ai.prompts.PromptsV2
import io.github.alalkipgen.autoflow.ai.subtitles.SubtitleTranslator
import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.config.ToolsConfig
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.model.ArtifactId
import io.github.alalkipgen.autoflow.core.model.ArtifactKind
import io.github.alalkipgen.autoflow.core.model.CoreJson
import io.github.alalkipgen.autoflow.core.model.Mode
import io.github.alalkipgen.autoflow.core.model.SourceVideo
import io.github.alalkipgen.autoflow.core.model.SubtitlesTool
import io.github.alalkipgen.autoflow.core.recap.AiJobKind
import io.github.alalkipgen.autoflow.core.recap.AiJobState
import io.github.alalkipgen.autoflow.core.recap.AiJobStore
import io.github.alalkipgen.autoflow.core.recap.RpmPacer
import io.github.alalkipgen.autoflow.core.store.ArtifactStore
import io.github.alalkipgen.autoflow.core.store.ProjectStore
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleCue
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleDoc
import io.github.alalkipgen.autoflow.core.subtitles.TranslateName
import io.github.alalkipgen.autoflow.core.subtitles.myHash
import io.github.alalkipgen.autoflow.ui.jobs.DesktopAiJobRunner
import io.github.alalkipgen.autoflow.ui.jobs.RecapJobProcessor
import io.github.alalkipgen.autoflow.ui.projects.CurrentProject
import io.github.alalkipgen.autoflow.ui.projects.ProjectIndex
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.addJsonObject

/**
 * S-6a with the spec's fake translator (`textMy = "MY:" + text`): batches of `translate.batchLines`, context from the
 * lines before, one new version at the end; an unusable batch fails alone and the rest is kept; busy pauses and
 * Resume sends only the batches left; hand-edited lines and lines changed meanwhile are never overwritten.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SubtitleTranslateJobTest {
    // CI flake (PR #365): a job-state update resumed a collector on Dispatchers.Main while no Main was set in this JVM.
    @BeforeTest fun setupDispatcher() { Dispatchers.setMain(Dispatchers.Unconfined) }
    @AfterTest fun resetDispatcher() { Dispatchers.resetMain() }

    private val fs = InMemoryFileSystem()
    private val store = ProjectStore(fs)
    private val session = ProjectSession(fs, store, ProjectIndex(fs, "/h/projects.json"), CurrentProject())
    private val jobs = AiJobStore(fs, "/files/ai-jobs")
    private val dir = "/p/Film.autoflow"
    private val config = ToolsConfig(translate = ToolsConfig.Translate(batchLines = 2, contextLines = 1))

    /**
     * Every request's input JSON; [bad] request numbers answer every line blank (unusable, P11-10), [blankIds] are
     * always answered blank, [busy] requests get 503, [blocked] ones a safety block.
     */
    private val sent = mutableListOf<kotlinx.serialization.json.JsonObject>()
    private val systems = mutableListOf<String?>()
    private val bad = mutableSetOf<Int>()
    private val blankIds = mutableSetOf<String>()
    private val busy = mutableSetOf<Int>()
    private val blocked = mutableSetOf<Int>()
    private val text = object : TextProvider {
        override suspend fun json(prompt: String, schema: JsonSchema, system: String?): AiResult<JsonElement> {
            val input = Json.parseToJsonElement(prompt.substringBefore("\n\n")).jsonObject
            sent += input; systems += system
            val n = sent.size
            if (n in busy) return AiResult.Failed("http_503", "overloaded")
            if (n in blocked) return AiResult.Failed(AiCodes.BLOCKED, "Answer blocked: SAFETY")
            val lines = input["lines"]!!.jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.content to it.jsonObject["text"]!!.jsonPrimitive.content }
            return AiResult.Ok(buildJsonObject { putJsonArray("lines") { lines.forEach { (id, t) ->
                addJsonObject { put("id", id); put("textMy", if (n in bad || id in blankIds) " " else "MY:$t") } } } }, Usage("t"))
        }
    }

    private val old: ArtifactId
    init {
        val p = (store.create(dir, "Film", Mode.SUBTITLES) as CoreResult.Ok).value
        val doc = SubtitleDoc(source = SubtitleDoc.SOURCE_SRT, lang = "en", nextId = 6, cues = listOf(
            SubtitleCue("c1", 1_000, 2_000, "One"),
            SubtitleCue("c2", 3_000, 4_000, "Two", textMy = "နှစ်", myFrom = myHash("Two")),
            SubtitleCue("c3", 5_000, 6_000, "Three"),
            SubtitleCue("c4", 7_000, 8_000, "Four", textMy = "ကိုယ်ပြင်", myFrom = myHash("Four"), myEdited = true),
            SubtitleCue("c5", 9_000, 10_000, "Five"),
        ))
        old = put(doc)
        store.save(dir, p.copy(subtitles = SubtitlesTool(video = SourceVideo("source/movie.mp4", 9, 60_000), current = old)))
    }

    private fun put(doc: SubtitleDoc) =
        (ArtifactStore(fs, dir).put(CoreJson.encodeToString(SubtitleDoc.serializer(), doc).encodeToByteArray(), ArtifactKind.SUBTITLES, "json") as CoreResult.Ok).value.id
    private fun current(): ArtifactId = (store.open(dir) as CoreResult.Ok).value.subtitles!!.current!!
    private fun doc(id: ArtifactId = current()): SubtitleDoc =
        CoreJson.decodeFromString(SubtitleDoc.serializer(), (ArtifactStore(fs, dir).readBytes(id) as CoreResult.Ok).value.decodeToString())

    private val job = SubtitleTranslateJob(session, fs, SubtitleTranslator(text), config)

    private fun TestScope.runner(j: SubtitleTranslateJob = job): Pair<CoroutineScope, DesktopAiJobRunner> {
        val scope = CoroutineScope(coroutineContext + Job(coroutineContext[Job]))
        return scope to DesktopAiJobRunner(jobs, scope, RecapJobProcessor({ null }, { null }, { j }), pacer = { RpmPacer(1_000) })
    }

    @Test fun thePromptSetPicksTheSubtitlesOrDubbingRulesWhenTheJobStarts() = runTest {
        val v2Job = SubtitleTranslateJob(session, fs, SubtitleTranslator(text), config, promptsV2 = { PromptsV2() })
        val (scope, r) = runner(v2Job)
        v2Job.enqueue(r, dir, v2Job.plan(dir, false)!!, SubtitleTranslator.STYLE_SPOKEN, emptyList(), false)
        advanceUntilIdle()
        assertEquals<List<String?>>(listOf(PromptsV2.SUBTITLES_SYSTEM, PromptsV2.SUBTITLES_SYSTEM), systems)
        assertTrue(sent.all { s -> s["lines"]!!.jsonArray.none { "maxSyllables" in it.jsonObject } }, "subtitles are read, not spoken")
        // A Dubbing project's lines are spoken over the picture: each says how many syllables its time holds.
        store.save(dir, (store.open(dir) as CoreResult.Ok).value.copy(dubbing = io.github.alalkipgen.autoflow.core.model.DubbingTool()))
        v2Job.enqueue(r, dir, v2Job.plan(dir, true)!!, SubtitleTranslator.STYLE_SPOKEN, emptyList(), true)
        advanceUntilIdle()
        assertEquals(PromptsV2.DUB_SYSTEM, systems.last())
        assertEquals(listOf(4L), sent.last()["lines"]!!.jsonArray.map { it.jsonObject["maxSyllables"]!!.jsonPrimitive.content.toLong() })
        scope.cancel()
    }

    // P11-11 (D-157): a Dubbing project's characters reach every chunk as story memory; a Subtitles project sends none.
    @Test fun aDubbingJobCarriesTheStoryMemoryItStartedWith() = runTest {
        val (scope, r) = runner()
        val cast = listOf(io.github.alalkipgen.autoflow.core.model.Character("MIRA", "မီရာ"),
            io.github.alalkipgen.autoflow.core.model.Character("BOSS", "ဘော့စ်", confirmed = false))
        store.save(dir, (store.open(dir) as CoreResult.Ok).value.copy(characters = cast))
        job.enqueue(r, dir, job.plan(dir, false)!!, SubtitleTranslator.STYLE_SPOKEN, emptyList(), false)
        advanceUntilIdle()
        assertTrue(sent.isNotEmpty() && sent.none { "storyMemory" in it }, "Subtitles: no story memory")
        store.save(dir, (store.open(dir) as CoreResult.Ok).value.copy(dubbing = io.github.alalkipgen.autoflow.core.model.DubbingTool()))
        val before = sent.size
        job.enqueue(r, dir, job.plan(dir, true)!!, SubtitleTranslator.STYLE_SPOKEN, emptyList(), true)
        // The memory is kept with the job: a change after it started does not reach its chunks.
        store.save(dir, (store.open(dir) as CoreResult.Ok).value.copy(characters = emptyList()))
        advanceUntilIdle()
        val dub = sent.drop(before)
        assertTrue(dub.isNotEmpty())
        dub.forEach { s ->
            val story = s["storyMemory"]!!.jsonObject
            assertEquals(listOf("မီရာ (MIRA)"), story["confirmed"]!!.jsonArray.map { it.jsonPrimitive.content })
            assertEquals(listOf("ဘော့စ် (BOSS)"), story["suggested"]!!.jsonArray.map { it.jsonPrimitive.content })
        }
        assertTrue(systems.last()!!.endsWith(SubtitleTranslator.MEMORY_RULE))
        scope.cancel()
    }

    // P12-4 (§6.8): a Dubbing job carries who says each line to whom, taken when it started (no flag since F5 U-6g).
    @Test fun aDubbingJobCarriesItsSpeakers() = runTest {
        val speakers = listOf(io.github.alalkipgen.autoflow.core.model.DubSpeaker("S1", "ကိုကို", io.github.alalkipgen.autoflow.core.model.CastGender.MALE, confirmed = true),
            io.github.alalkipgen.autoflow.core.model.DubSpeaker("S2", gender = io.github.alalkipgen.autoflow.core.model.CastGender.FEMALE))
        val seeded = put(doc().let { d -> d.copy(cues = d.cues.mapIndexed { i, c -> c.copy(speaker = if (i % 2 == 0) "S1" else "S2") }) })
        fun reset(with: List<io.github.alalkipgen.autoflow.core.model.DubSpeaker>) = store.save(dir, (store.open(dir) as CoreResult.Ok).value.let { p ->
            p.copy(subtitles = p.subtitles!!.copy(current = seeded), dubbing = io.github.alalkipgen.autoflow.core.model.DubbingTool(speakers = with)) })
        reset(emptyList())
        val j = SubtitleTranslateJob(session, fs, SubtitleTranslator(text), config)
        val (scope, r) = runner(j)
        j.enqueue(r, dir, j.plan(dir, false)!!, SubtitleTranslator.STYLE_SPOKEN, emptyList(), false)
        advanceUntilIdle()
        assertTrue(sent.isNotEmpty() && sent.none { "speakers" in it || it["lines"]!!.jsonArray.any { l -> "speaker" in l.jsonObject } }, "no speakers: none")
        assertTrue(systems.none { SubtitleTranslator.CAST_RULE in it.orEmpty() })
        reset(speakers)
        val before = sent.size
        j.enqueue(r, dir, j.plan(dir, false)!!, SubtitleTranslator.STYLE_SPOKEN, emptyList(), false)
        reset(emptyList()) // taken when the job started
        advanceUntilIdle()
        val dub = sent.drop(before)
        // c1, c3, c5 are sent (S1); each is said to S2, the speaker of the line next to it.
        assertEquals(listOf("S1", "S1", "S1"), dub.flatMap { s -> s["lines"]!!.jsonArray.map { it.jsonObject["speaker"]!!.jsonPrimitive.content } })
        assertEquals(listOf("S2", "S2", "S2"), dub.flatMap { s -> s["lines"]!!.jsonArray.map { it.jsonObject["listener"]!!.jsonPrimitive.content } })
        assertTrue(dub.all { "pronouns" in it && "speakers" in it })
        assertTrue(systems.drop(before).all { it!!.endsWith(SubtitleTranslator.CAST_RULE) })
        scope.cancel()
    }

    @Test fun translatesNewLinesInBatchesWithContextIntoOneNewVersion() = runTest {
        val plan = job.plan(dir, replaceEdited = false)!!
        assertEquals(listOf(listOf("c1", "c3"), listOf("c5")), plan.batches, "c2 has fresh Burmese, c4 was typed by hand")
        assertEquals(3, plan.lines)
        assertTrue(sent.isEmpty(), "planning sends nothing")
        val (scope, r) = runner()
        val id = job.enqueue(r, dir, plan, SubtitleTranslator.STYLE_FORMAL, listOf(TranslateName("One", "ဝမ်း")), replaceEdited = false)
        advanceUntilIdle()
        val saved = jobs.load(id)!!
        assertEquals(AiJobKind.SUB_TRANSLATE, saved.kind)
        assertEquals(AiJobState.DONE, saved.state, saved.error)
        assertEquals(2, sent.size)
        assertEquals("formal", sent[0]["style"]!!.jsonPrimitive.content)
        assertEquals("en", sent[0]["lang"]!!.jsonPrimitive.content)
        assertEquals("ဝမ်း", sent[0]["names"]!!.jsonArray.single().jsonObject["my"]!!.jsonPrimitive.content)
        assertEquals(listOf("Four"), sent[1]["context"]!!.jsonArray.map { it.jsonObject["text"]!!.jsonPrimitive.content }, "the line just before c5")

        val st = doc()
        assertEquals(old, st.derivedFrom)
        assertEquals(SubtitleDoc.SOURCE_EDIT, st.source)
        assertEquals(listOf("MY:One", "နှစ်", "MY:Three", "ကိုယ်ပြင်", "MY:Five"), st.cues.map { it.textMy })
        assertTrue(st.cues.all { it.textMy == null || it.myFrom == myHash(it.text) })
        assertEquals(SubtitleTranslateJob.Result(3, 0), job.result(dir, id))
        assertNull(doc(old).cues.first().textMy, "the old version is untouched")
        assertEquals(0, job.plan(dir, false)!!.lines, "nothing left to translate")
        assertEquals(1, job.plan(dir, true)!!.lines, "only the hand-edited line, when asked")
        scope.cancel()
    }

    @Test fun anUnusableBatchFailsAloneAndRetryIsOnlyItsLines() = runTest {
        bad += setOf(1, 2, 3) // batch 1 stays unusable through its two repair rounds (P11-10)
        val (scope, r) = runner()
        val id = job.enqueue(r, dir, job.plan(dir, false)!!, SubtitleTranslator.STYLE_SPOKEN, emptyList(), false)
        advanceUntilIdle()
        assertEquals(AiJobState.DONE, jobs.load(id)!!.state, jobs.load(id)!!.error)
        assertEquals(4, sent.size, "two repair rounds for the bad batch, then the next batch")
        assertEquals(SubtitleTranslateJob.Result(1, 2), job.result(dir, id))
        assertEquals(listOf(null, "နှစ်", null, "ကိုယ်ပြင်", "MY:Five"), doc().cues.map { it.textMy })
        assertEquals(listOf(listOf("c1", "c3")), job.plan(dir, false)!!.batches, "Retry = the lines not translated")
        scope.cancel()
    }

    @Test fun onlyTheUnusableLineIsAskedAgainAndOneThatStaysUnusableIsCountedNotMadeUp() = runTest {
        blankIds += "c3"
        val (scope, r) = runner()
        val id = job.enqueue(r, dir, job.plan(dir, false)!!, SubtitleTranslator.STYLE_SPOKEN, emptyList(), false)
        advanceUntilIdle()
        assertEquals(AiJobState.DONE, jobs.load(id)!!.state, jobs.load(id)!!.error)
        assertEquals(listOf(listOf("c1", "c3"), listOf("c3"), listOf("c3"), listOf("c5")),
            sent.map { s -> s["lines"]!!.jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.content } }, "repairs ask c3 alone, twice at most")
        assertEquals(SubtitleTranslateJob.Result(2, 1), job.result(dir, id))
        assertEquals(listOf("MY:One", "နှစ်", null, "ကိုယ်ပြင်", "MY:Five"), doc().cues.map { it.textMy })
        assertEquals(listOf(listOf("c3")), job.plan(dir, false)!!.batches, "Retry = the line not translated")
        scope.cancel()
    }

    @Test fun aDeclinedBatchIsKeptApartAndTheOthersGoOn() = runTest {
        blocked += 1
        val (scope, r) = runner()
        val id = job.enqueue(r, dir, job.plan(dir, false)!!, SubtitleTranslator.STYLE_SPOKEN, emptyList(), false)
        advanceUntilIdle()
        assertEquals(AiJobState.DONE, jobs.load(id)!!.state, jobs.load(id)!!.error)
        assertEquals(2, sent.size, "a safety block is not asked again")
        assertEquals(SubtitleTranslateJob.Result(1, 2, refused = 2), job.result(dir, id))
        assertEquals(listOf(null, "နှစ်", null, "ကိုယ်ပြင်", "MY:Five"), doc().cues.map { it.textMy })
        scope.cancel()
    }

    /** C-5 (D-198): Manual AI on the confirm card — each batch waits for a pasted answer (paused, not failed); Resume goes on. */
    @Test fun aManualJobPausesForThePastedAnswerAndResumeGoesOn() = runTest {
        var pasted = false
        val manual = object : TextProvider {
            override suspend fun json(prompt: String, schema: JsonSchema, system: String?): AiResult<JsonElement> {
                assertTrue(kotlinx.coroutines.currentCoroutineContext()[io.github.alalkipgen.autoflow.ai.manual.ManualRun] != null, "the run is Manual")
                return if (pasted) text.json(prompt, schema, system) else AiResult.Deferred("paste the answer")
            }
        }
        val j = SubtitleTranslateJob(session, fs, SubtitleTranslator(manual), config)
        val (scope, r) = runner(j)
        val id = j.enqueue(r, dir, j.plan(dir, false)!!, SubtitleTranslator.STYLE_SPOKEN, emptyList(), false, manual = true)
        advanceUntilIdle()
        assertEquals(AiJobState.PAUSED, jobs.load(id)!!.state)
        assertTrue("\"manual\": true" in fs.read(io.github.alalkipgen.autoflow.core.io.joinPath(VideoTranscriber.jobDir(dir, id), VideoTranscriber.REQUEST)).decodeToString().replace("\":true", "\": true"))
        assertEquals(old, current(), "nothing changes before the answers are in")
        scope.cancel()
        pasted = true
        val (scope2, r2) = runner(j)
        r2.enqueue(jobs.load(id)!!)
        advanceUntilIdle()
        assertEquals(AiJobState.DONE, jobs.load(id)!!.state)
        assertEquals(listOf("MY:One", "နှစ်", "MY:Three", "ကိုယ်ပြင်", "MY:Five"), doc().cues.map { it.textMy })
        // A job started without Manual never writes the key.
        val (scope3, r3) = runner()
        val plain = job.enqueue(r3, dir, job.plan(dir, true)!!, SubtitleTranslator.STYLE_SPOKEN, emptyList(), true)
        assertTrue("manual" !in fs.read(io.github.alalkipgen.autoflow.core.io.joinPath(VideoTranscriber.jobDir(dir, plain), VideoTranscriber.REQUEST)).decodeToString())
        scope2.cancel(); scope3.cancel()
    }

    @Test fun busyPausesResumeSendsOnlyTheRestAndChangedOriginalsAreKept() = runTest {
        busy += 2
        val (scope, r) = runner()
        val id = job.enqueue(r, dir, job.plan(dir, false)!!, SubtitleTranslator.STYLE_SPOKEN, emptyList(), false)
        advanceUntilIdle()
        assertEquals(AiJobState.PAUSED, jobs.load(id)!!.state)
        assertEquals(old, current(), "no version before every batch is in")
        // Meanwhile the original of c5 changes (a new version): its Burmese must not be set from the old text.
        val changed = doc().let { d -> d.copy(derivedFrom = old, cues = d.cues.map { if (it.id == "c5") it.copy(text = "Five!") else it }) }
        val edited = put(changed)
        store.save(dir, (store.open(dir) as CoreResult.Ok).value.let { it.copy(subtitles = it.subtitles!!.copy(current = edited)) })
        scope.cancel()

        val (scope2, r2) = runner()
        r2.enqueue(jobs.load(id)!!)
        advanceUntilIdle()
        assertEquals(AiJobState.DONE, jobs.load(id)!!.state)
        assertEquals(3, sent.size, "batch 1 was not sent again")
        val st = doc()
        assertEquals(edited, st.derivedFrom)
        assertEquals(listOf("MY:One", "နှစ်", "MY:Three", "ကိုယ်ပြင်", null), st.cues.map { it.textMy })
        assertEquals("Five!", st.cues.last().text)
        assertEquals(SubtitleTranslateJob.Result(2, 0), job.result(dir, id))
        scope2.cancel()
    }
}
