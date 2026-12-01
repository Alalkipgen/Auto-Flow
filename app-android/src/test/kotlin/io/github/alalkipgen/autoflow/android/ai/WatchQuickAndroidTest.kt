package io.github.alalkipgen.autoflow.android.ai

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
import io.github.alalkipgen.autoflow.core.recap.AiJobExecutor
import io.github.alalkipgen.autoflow.core.recap.AiJobKind
import io.github.alalkipgen.autoflow.core.recap.AiJobState
import io.github.alalkipgen.autoflow.core.recap.AiJobStore
import io.github.alalkipgen.autoflow.core.recap.RecapMovie
import io.github.alalkipgen.autoflow.core.recap.RecapRulesV2
import io.github.alalkipgen.autoflow.core.recap.RecapScene
import io.github.alalkipgen.autoflow.core.recap.RecapStyle
import io.github.alalkipgen.autoflow.core.recap.RpmPacer
import io.github.alalkipgen.autoflow.core.store.ProjectStore
import io.github.alalkipgen.autoflow.core.watch.RecapWatch
import io.github.alalkipgen.autoflow.core.workflow.Blocker
import io.github.alalkipgen.autoflow.core.workflow.WorkflowRules
import io.github.alalkipgen.autoflow.media.watch.WatchProxy
import io.github.alalkipgen.autoflow.platform.FilePicker
import io.github.alalkipgen.autoflow.platform.PlatformResult
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.jobs.RecapJobProcessor
import io.github.alalkipgen.autoflow.ui.projects.CurrentProject
import io.github.alalkipgen.autoflow.ui.projects.DashboardModel
import io.github.alalkipgen.autoflow.ui.projects.OpenProject
import io.github.alalkipgen.autoflow.ui.projects.ProjectIndex
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import io.github.alalkipgen.autoflow.ui.recap.RecapModel
import io.github.alalkipgen.autoflow.ui.recap.WatchBeatsModel
import io.github.alalkipgen.autoflow.ui.recap.WatchLedgerJob
import io.github.alalkipgen.autoflow.ui.recap.WatchProxyMaker
import io.github.alalkipgen.autoflow.ui.settings.SettingsStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

/**
 * P13-7 (next-level §9, D-179): the Android run of Quick Recap with Watch the video, on fakes — the same flow as the
 * desktop `WatchQuickEndToEndTest`, with the job on the one "ai" chain ([WorkManagerAiJobRunner]) and run by the
 * worker's [AiJobExecutor]. WorkManager itself (and a process kill) needs a device and is not exercised here.
 */
class WatchQuickAndroidTest {
    private val fs = InMemoryFileSystem()
    private val store = ProjectStore(fs)
    private val current = CurrentProject()
    private val index = ProjectIndex(fs, "/app/index.json")
    private val picker = object : FilePicker {
        override suspend fun pickFolder(title: String, startDir: String?): PlatformResult<String?> = PlatformResult.Ok(null)
        override suspend fun pickFiles(title: String, extensions: Set<String>, multiple: Boolean, startDir: String?): PlatformResult<List<String>> =
            PlatformResult.Ok(emptyList())
    }
    private val dashboard = DashboardModel(fs, store, index, SettingsStore(fs, "/app/settings.json"), picker, current, projectsHome = "/storage/projects")
    private val session = ProjectSession(fs, store, index, current)
    private val movie = RecapMovie("source/movie.mp4", 9_000, durationMs = 150_000, width = 1920, height = 1080)
    private val files = FakeFiles(now = { System.currentTimeMillis() })
    private val proxy = WatchProxyMaker { _, key, _, cacheDir, slow ->
        val out = joinPath(cacheDir, WatchProxy.fileName(key, slow = slow))
        if (!fs.exists(out)) { fs.createDirectories(cacheDir); fs.writeDurably(out, ByteArray(3_000) { (it % 7).toByte() }) }
        WatchProxy.Result.Made(out, 3_000, cached = false)
    }

    private class Gemini : TextProvider {
        var calls = 0
        override suspend fun json(prompt: String, schema: JsonSchema, system: String?): AiResult<JsonElement> {
            calls++
            if (system == StoryOutlinePrompt.SYSTEM) return AiResult.Ok(Json.parseToJsonElement("""{"title":"","summaryMy":"ဇာတ်လမ်း","anchors":[],"skip":[]}"""))
            val scenes = Regex("""(?m)^scene (\d+):""").findAll(prompt).map { it.groupValues[1].toInt() }.toList()
            return AiResult.Ok(Json.parseToJsonElement("""{"segments":[${scenes.joinToString(",") { """{"scene":$it,"textMy":"ဇာတ်ကွက် $it"}""" }}]}"""))
        }
    }

    private val recap get() = session.open!!.project.recap!!

    @Test fun quickRecapWithWatchTheVideoRunsOnTheAiChainBehindTheSameGates() = runTest {
        val scope = CoroutineScope(coroutineContext + Job(coroutineContext[Job]))
        assertTrue(dashboard.createQuickRecap(60_000, RecapStyle.PLAIN, watch = true))
        val dir = session.open!!.dir
        assertEquals(RecapWatch(), recap.watch)
        val withMovie = recap.copy(movie = movie, scenes = listOf(RecapScene(0, 4_000, picked = true)))
        current.set(OpenProject(dir, (store.save(dir, session.open!!.project.copy(recap = withMovie)) as CoreResult.Ok).value))
        assertEquals(listOf(Blocker.NO_LEDGER), WorkflowRules.canUseLedger(recap).blockers)

        val gemini = Gemini()
        val recapModel = RecapModel(session, fs, null, null, scope, RecapScriptGenerator(gemini), outliner = StoryOutlinePass(gemini))
        assertNull(recapModel.writeScript(), "no script before the beats")
        val jobs = AiJobStore(fs, "/files/ai-jobs")
        val chain = mutableListOf<String>()
        val runner = WorkManagerAiJobRunner(jobs, { chain += it }, scope)
        val ledgerJob = WatchLedgerJob(session, fs, FakeWatchProvider(), files, proxy = proxy)
        val processor = RecapJobProcessor({ recapModel }, { null }, { null }, { null }, { null }, { null }, { ledgerJob })
        val beats = WatchBeatsModel(session, ledgerJob, runner, scope)
        beats.ask()
        assertNotNull(beats.state.value.confirm)
        assertTrue(files.calls.isEmpty() && chain.isEmpty(), "nothing is sent before Start")

        beats.start()
        advanceUntilIdle()
        val id = chain.single()
        assertEquals(AiJobKind.WATCH_LEDGER, jobs.load(id)!!.kind)
        // What AiWorker does with the chain's next job.
        assertEquals(AiJobExecutor.Outcome.Done, AiJobExecutor(jobs, processor, pacer = { RpmPacer(1_000) }).run(id))
        runner.refresh()
        advanceUntilIdle()
        assertEquals(AiJobState.DONE, jobs.load(id)!!.state)
        assertEquals(UiText.WATCH_DONE, beats.state.value.notice?.key)
        assertFalse(recap.watch!!.approved)
        assertEquals(1, files.calls.count { it == "delete" }, "the uploaded copy is deleted after the run")
        assertEquals(listOf(Blocker.LEDGER_NOT_APPROVED), WorkflowRules.canUseLedger(recap).blockers)
        assertNull(recapModel.writeScript(), "no script before Approve beats")
        assertEquals(0, gemini.calls)

        val ids = beats.ledger(session.open)!!.beats.map { it.id }.toSet()
        assertTrue(beats.approve())
        recapModel.writeScript()!!.join()
        val story = assertNotNull(recapModel.state.value.story)
        assertTrue(story.blocks.isNotEmpty() && story.blocks.all { it.beatIds.isNotEmpty() && ids.containsAll(it.beatIds) })
        assertTrue(story.blocks.flatMap { it.clips }.all { it.inMs >= 0 && it.outMs <= movie.durationMs })
        assertTrue(RecapRulesV2.isCurrent(recap, story))
        scope.cancel()
    }
}
