package io.github.alalkipgen.autoflow.ui.recap

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.JsonSchema
import io.github.alalkipgen.autoflow.ai.TextProvider
import io.github.alalkipgen.autoflow.ai.fake.FakeFiles
import io.github.alalkipgen.autoflow.ai.fake.FakeWatchProvider
import io.github.alalkipgen.autoflow.ai.recap.RecapScriptGenerator
import io.github.alalkipgen.autoflow.ai.watch.StoryOutlinePass
import io.github.alalkipgen.autoflow.ai.watch.StoryOutlinePrompt
import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.io.joinPath
import io.github.alalkipgen.autoflow.core.recap.AiJobKind
import io.github.alalkipgen.autoflow.core.recap.AiJobState
import io.github.alalkipgen.autoflow.core.recap.AiJobStore
import io.github.alalkipgen.autoflow.core.recap.BudgetVerdict
import io.github.alalkipgen.autoflow.core.recap.RecapMovie
import io.github.alalkipgen.autoflow.core.recap.RecapRulesV2
import io.github.alalkipgen.autoflow.core.recap.RecapScene
import io.github.alalkipgen.autoflow.core.recap.RecapStyle
import io.github.alalkipgen.autoflow.core.recap.RpmPacer
import io.github.alalkipgen.autoflow.core.recap.RunBudget
import io.github.alalkipgen.autoflow.core.store.ProjectStore
import io.github.alalkipgen.autoflow.core.watch.RecapWatch
import io.github.alalkipgen.autoflow.core.workflow.Blocker
import io.github.alalkipgen.autoflow.core.workflow.WorkflowRules
import io.github.alalkipgen.autoflow.media.watch.WatchProxy
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.jobs.DesktopAiJobRunner
import io.github.alalkipgen.autoflow.ui.jobs.RecapJobProcessor
import io.github.alalkipgen.autoflow.ui.projects.CurrentProject
import io.github.alalkipgen.autoflow.ui.projects.DashboardModel
import io.github.alalkipgen.autoflow.ui.projects.OpenProject
import io.github.alalkipgen.autoflow.ui.projects.ProjectIndex
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import io.github.alalkipgen.autoflow.ui.settings.FakePicker
import io.github.alalkipgen.autoflow.ui.settings.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlin.test.*

/**
 * P13-7 (next-level §9, D-179): one automated end-to-end run of Quick Recap with Watch the video, on fakes (desktop; the
 * Android run is `WatchQuickAndroidTest`). The wizard's project starts in Watch Mode with the gates on; Watch the video
 * asks first and sends nothing before Start; the job (desktop runner) watches every window and leaves the beats
 * unapproved; no script before Approve beats; then the script is written from the beats, each block keeping them.
 */
class WatchQuickEndToEndTest {
    private val fs = InMemoryFileSystem()
    private val store = ProjectStore(fs)
    private val current = CurrentProject()
    private val index = ProjectIndex(fs, "/app/index.json")
    private val dashboard = DashboardModel(fs, store, index, SettingsStore(fs, "/app/settings.json"), FakePicker(), current, projectsHome = "/projects")
    private val session = ProjectSession(fs, store, index, current)
    private val movie = RecapMovie("source/movie.mp4", 9_000, durationMs = 150_000, width = 1920, height = 1080)
    private val files = FakeFiles(now = { System.currentTimeMillis() })
    private val proxy = WatchProxyMaker { _, key, _, cacheDir, slow ->
        val out = joinPath(cacheDir, WatchProxy.fileName(key, slow = slow))
        if (!fs.exists(out)) { fs.createDirectories(cacheDir); fs.writeDurably(out, ByteArray(3_000) { (it % 7).toByte() }) }
        WatchProxy.Result.Made(out, 3_000, cached = false)
    }

    /** The story outline keeps every beat; the script answers every scene it is asked for. */
    private class Gemini : TextProvider {
        var outlines = 0
        var scripts = 0
        override suspend fun json(prompt: String, schema: JsonSchema, system: String?): AiResult<JsonElement> {
            if (system == StoryOutlinePrompt.SYSTEM) { outlines++; return AiResult.Ok(Json.parseToJsonElement("""{"title":"Steel","summaryMy":"စက်ရုပ်တွေ ရန်ဖြစ်တယ်","anchors":[],"skip":[]}""")) }
            scripts++
            val scenes = Regex("""(?m)^scene (\d+):""").findAll(prompt).map { it.groupValues[1].toInt() }.toList()
            return AiResult.Ok(Json.parseToJsonElement("""{"segments":[${scenes.joinToString(",") { """{"scene":$it,"textMy":"ဇာတ်ကွက် $it ကာကာကာကာ"}""" }}]}"""))
        }
    }

    private val recap get() = session.open!!.project.recap!!

    @Test fun quickRecapWithWatchTheVideoRunsBehindTheSameGates() = runTest {
        val scope = CoroutineScope(coroutineContext + Job(coroutineContext[Job]))
        // Home → Quick Recap → 1 min · Plain · Watch the video → Start.
        assertTrue(dashboard.createQuickRecap(60_000, RecapStyle.PLAIN, watch = true))
        val dir = session.open!!.dir
        assertEquals(RecapWatch(), recap.watch, "Watch Mode with no beats yet")
        assertEquals(60_000L, recap.targetMs)
        assertEquals(listOf(Blocker.NO_LEDGER), WorkflowRules.canUseLedger(recap).blockers)

        // The film comes in (Sources step).
        val withMovie = recap.copy(movie = movie, scenes = listOf(RecapScene(0, 4_000, picked = true)))
        current.set(OpenProject(dir, (store.save(dir, session.open!!.project.copy(recap = withMovie)) as CoreResult.Ok).value))
        assertEquals(Blocker.NO_LEDGER, RecapRulesV2.canGenerateScript(recap, "summary", "srt").blockers.first(), "no script before the beats")
        assertEquals(Blocker.NO_LEDGER, RecapRulesV2.canVoice(recap, null).blockers.first())
        val gemini = Gemini()
        val recapModel = RecapModel(session, fs, null, FakePicker(), scope, RecapScriptGenerator(gemini), outliner = StoryOutlinePass(gemini))
        assertNull(recapModel.writeScript())
        assertEquals(0, gemini.outlines + gemini.scripts)

        // ✨ Watch the video asks first: the windows, the upload, the cost range; nothing is made, uploaded or sent.
        val jobs = AiJobStore(fs, "/files/ai-jobs")
        val ledgerJob = WatchLedgerJob(session, fs, FakeWatchProvider(), files, proxy = proxy)
        val runner = DesktopAiJobRunner(jobs, scope, RecapJobProcessor({ recapModel }, { null }, { null }, { null }, { null }, { null }, { ledgerJob }),
            pacer = { RpmPacer(1_000) })
        var changes = 0
        val beats = WatchBeatsModel(session, ledgerJob, runner, scope, changed = { changes++ }, budget = { RunBudget() })
        assertNull(beats.ask())
        val asked = beats.state.value
        assertEquals(3, asked.confirm!!.windows.size)
        assertEquals(BudgetVerdict.SEND, asked.verdict)
        assertTrue(asked.estimate!!.uploadBytes > 0)
        assertTrue(files.calls.isEmpty() && runner.jobs.value.isEmpty(), "nothing is sent before Start")

        // Start: the job watches every window, then the beats wait for the user.
        beats.start()
        advanceUntilIdle()
        val job = jobs.loadAll().single { it.kind == AiJobKind.WATCH_LEDGER }
        assertEquals(AiJobState.DONE, job.state, job.error)
        val watch = recap.watch!!
        assertNotNull(watch.ledger)
        assertFalse(watch.approved)
        assertEquals(UiText.WATCH_DONE, beats.state.value.notice?.key)
        assertEquals(1, files.calls.count { it == "delete" }, "the uploaded copy is deleted after the run")
        assertEquals(listOf(Blocker.LEDGER_NOT_APPROVED), WorkflowRules.canUseLedger(recap).blockers)
        assertNull(recapModel.writeScript(), "no script before Approve beats")
        assertEquals(Blocker.LEDGER_NOT_APPROVED, RecapRulesV2.canVoice(recap, null).blockers.first())
        assertEquals(0, gemini.outlines + gemini.scripts)

        // Approve beats → ✨ Write script: from the beats, within the film, each block keeping its beats.
        val ledger = beats.ledger(session.open)!!
        assertEquals(15, ledger.beats.size)
        assertTrue(beats.approve())
        assertTrue(WorkflowRules.canUseLedger(recap).allowed)
        recapModel.writeScript()!!.join()
        assertEquals(1, gemini.outlines)
        assertTrue(gemini.scripts >= 1)
        val story = assertNotNull(recapModel.state.value.story)
        assertTrue(story.blocks.isNotEmpty())
        val ids = ledger.beats.map { it.id }.toSet()
        assertTrue(story.blocks.all { it.beatIds.isNotEmpty() && ids.containsAll(it.beatIds) }, story.blocks.map { it.beatIds }.toString())
        val clips = story.blocks.flatMap { it.clips }.sortedBy { it.inMs }
        assertTrue(clips.all { it.inMs >= 0 && it.outMs <= movie.durationMs && it.outMs > it.inMs }, clips.toString())
        assertTrue(clips.zipWithNext().all { (a, b) -> a.outMs <= b.inMs }, "no film used twice: $clips")
        assertTrue(recapModel.state.value.message.orEmpty().startsWith("✨ Script written from the beats"), recapModel.state.value.message)
        assertTrue(RecapRulesV2.isCurrent(recap, story))
        assertFalse(recap.storyApproved, "the script still waits for its own approval")
        scope.cancel()
    }
}
