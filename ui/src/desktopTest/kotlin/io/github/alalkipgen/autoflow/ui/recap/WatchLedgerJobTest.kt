package io.github.alalkipgen.autoflow.ui.recap

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.JsonSchema
import io.github.alalkipgen.autoflow.ai.fake.FakeFiles
import io.github.alalkipgen.autoflow.ai.fake.FakeWatchProvider
import io.github.alalkipgen.autoflow.ai.retry.GeminiKeys
import io.github.alalkipgen.autoflow.ai.retry.KeySlot
import io.github.alalkipgen.autoflow.ai.retry.PinnedKey
import io.github.alalkipgen.autoflow.ai.retry.WirePart
import io.github.alalkipgen.autoflow.ai.watch.WatchProvider
import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.io.joinPath
import io.github.alalkipgen.autoflow.core.model.ArtifactKind
import io.github.alalkipgen.autoflow.core.model.Mode
import io.github.alalkipgen.autoflow.core.recap.AiJobKind
import io.github.alalkipgen.autoflow.core.recap.AiJobState
import io.github.alalkipgen.autoflow.core.recap.AiJobStore
import io.github.alalkipgen.autoflow.core.recap.BudgetStop
import io.github.alalkipgen.autoflow.core.recap.RecapMovie
import io.github.alalkipgen.autoflow.core.recap.RecapRulesV2
import io.github.alalkipgen.autoflow.core.recap.RecapScene
import io.github.alalkipgen.autoflow.core.recap.RecapV2
import io.github.alalkipgen.autoflow.core.recap.RpmPacer
import io.github.alalkipgen.autoflow.core.store.ProjectStore
import io.github.alalkipgen.autoflow.core.watch.BeatLedgers
import io.github.alalkipgen.autoflow.core.watch.BeatRules
import io.github.alalkipgen.autoflow.core.workflow.Blocker
import io.github.alalkipgen.autoflow.core.workflow.WorkflowRules
import io.github.alalkipgen.autoflow.media.watch.WatchProxy
import io.github.alalkipgen.autoflow.ui.jobs.DesktopAiJobRunner
import io.github.alalkipgen.autoflow.ui.jobs.RecapJobProcessor
import io.github.alalkipgen.autoflow.ui.projects.CurrentProject
import io.github.alalkipgen.autoflow.ui.projects.ProjectIndex
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import io.github.alalkipgen.autoflow.ui.subtitles.VideoTranscriber
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonElement
import kotlin.test.*

/**
 * Watch the video is a resumable job — proxy, resumable upload, one request per window in
 * order with the beats so far; a restart sends only the windows not saved; the joined ledger is set unapproved, so no
 * script / voice / render runs until the user approves it; the upload is deleted after the run.
 */
class WatchLedgerJobTest {
    private val fs = InMemoryFileSystem()
    private val store = ProjectStore(fs)
    private val session = ProjectSession(fs, store, ProjectIndex(fs, "/h/projects.json"), CurrentProject())
    private val jobs = AiJobStore(fs, "/files/ai-jobs")
    private val dir = "/p/Recap.autoflow"
    private val movie = RecapMovie("source/movie.mp4", 9_000, durationMs = 150_000, width = 1920, height = 1080)

    // The uploader checks the 48 h expiry against the real clock.
    private val files = FakeFiles(now = { System.currentTimeMillis() })
    private val fake = FakeWatchProvider()
    private val asked = mutableListOf<WirePart.FileRef>()
    private val prompts = mutableListOf<String>()
    private val busy = mutableSetOf<Int>()
    private var calls = 0
    private val provider = object : WatchProvider {
        override suspend fun watch(video: WirePart.FileRef, prompt: String, schema: JsonSchema, system: String?): AiResult<JsonElement> {
            calls++
            if (calls in busy) return AiResult.Failed("http_503", "overloaded")
            asked += video
            prompts += prompt
            return fake.watch(video, prompt, schema, system)
        }
    }
    private val made = mutableListOf<Pair<String, Boolean>>()
    private val proxy = WatchProxyMaker { source, key, _, cacheDir, slow ->
        made += source to slow
        val out = joinPath(cacheDir, WatchProxy.fileName(key, slow = slow))
        if (!fs.exists(out)) {
            fs.createDirectories(cacheDir)
            fs.writeDurably(out, ByteArray(3_000) { (it % 7).toByte() })
        }
        WatchProxy.Result.Made(out, 3_000, cached = false)
    }

    private fun job(p: WatchProvider? = provider) = WatchLedgerJob(session, fs, p, files, proxy = proxy)
    private val job = job()

    private fun setUp(recap: RecapV2 = RecapV2(rightsConfirmed = true, movie = movie, scenes = listOf(RecapScene(0, 4_000, picked = true)))) {
        val p = (store.create(dir, "Recap", Mode.MOVIE_RECAP) as CoreResult.Ok).value
        store.save(dir, p.copy(recap = recap))
    }

    private fun recap() = (store.open(dir) as CoreResult.Ok).value.recap!!
    private fun TestScope.runner(j: WatchLedgerJob = job): Pair<CoroutineScope, DesktopAiJobRunner> {
        val scope = CoroutineScope(coroutineContext + Job(coroutineContext[Job]))
        return scope to DesktopAiJobRunner(jobs, scope, RecapJobProcessor({ null }, { null }, { null }, { null }, { null }, { null }, { j }), pacer = { RpmPacer(1_000) })
    }

    @Test fun planWatchesTheWholeFilmInWindowsWithAnEstimateAndSendsNothing() {
        setUp()
        val r = job.plan(dir)!!
        assertEquals(BeatLedgers.movieKey(movie), r.movieKey)
        assertEquals(listOf(0L to 55_000L, 50_000L to 105_000L, 100_000L to 150_000L), r.windows.map { it.startMs to it.endMs })
        assertEquals(1.0, r.fps)
        assertEquals(0.5, job.plan(dir, slow = true)!!.fps, "the 0.5 fps option")
        val e = job.estimate(r)
        assertEquals(3, e.requests)
        assertTrue(e.lowTokens in 1 until e.highTokens, "$e")
        assertTrue(e.uploadBytes > 0)
        assertTrue(job.estimate(job.plan(dir, slow = true)!!).highTokens < e.highTokens)
        assertTrue(asked.isEmpty() && made.isEmpty() && files.calls.isEmpty(), "nothing is made, uploaded or sent before Start")
    }

    @Test fun blockers() {
        val fs2 = InMemoryFileSystem()
        val s2 = ProjectSession(fs2, ProjectStore(fs2), ProjectIndex(fs2, "/h/projects.json"), CurrentProject())
        assertEquals(WatchLedgerJob.Blocker.NO_PROJECT, WatchLedgerJob(s2, fs2, provider, files).blocker(dir))
        setUp(RecapV2(rightsConfirmed = false, movie = movie))
        assertEquals(WatchLedgerJob.Blocker.NO_RIGHTS, job.blocker(dir))
        store.save(dir, (store.open(dir) as CoreResult.Ok).value.let { it.copy(recap = RecapV2(rightsConfirmed = true)) })
        assertEquals(WatchLedgerJob.Blocker.NO_MOVIE, job.blocker(dir))
        assertNull(job.plan(dir))
        assertFalse(WatchLedgerJob(session, fs, null, files).available)
        assertTrue(job.available)
    }

    @Test fun everyWindowGoesInOrderAndTheLedgerIsSetUnapprovedThenTheUploadIsDeleted() = runTest {
        setUp()
        val (scope, r) = runner()
        val id = job.enqueue(r, dir, job.plan(dir)!!)
        advanceUntilIdle()
        assertEquals(AiJobKind.WATCH_LEDGER, jobs.load(id)!!.kind)
        assertEquals(AiJobState.DONE, jobs.load(id)!!.state, jobs.load(id)!!.error)
        assertEquals(listOf(0L to 55_000L, 50_000L to 105_000L, 100_000L to 150_000L), asked.map { it.startMs to it.endMs })
        assertEquals(1, asked.map { it.uri }.distinct().size, "one upload for every window")
        assertEquals(1, files.calls.count { it == "start" })
        assertTrue(asked.all { it.fps == 1.0 })
        assertTrue("Earlier beats" in prompts[1] && "Earlier beats" !in prompts[0], "the second window is told the beats already listed")

        val watch = recap().watch!!
        assertFalse(watch.approved, "a new ledger waits for the user")
        assertEquals(BeatLedgers.movieKey(movie), watch.movieKey)
        assertEquals(ArtifactKind.BEAT_LEDGER, watch.ledger!!.kind)
        val ledger = job.ledger(dir)!!
        assertEquals(3, ledger.windows)
        assertTrue(BeatLedgers.numbered(ledger), ledger.beats.map { it.id }.toString())
        assertEquals(15, ledger.beats.size)
        assertTrue(ledger.beats.zipWithNext().none { (a, b) -> BeatRules.duplicate(a, b) })
        assertEquals(3, ledger.requests)
        assertEquals(3 * 5_600L, ledger.tokens)
        assertTrue(WorkflowRules.canApproveLedger(recap(), ledger).allowed)

        assertEquals(listOf(Blocker.LEDGER_NOT_APPROVED), RecapRulesV2.canGenerateScript(recap(), "summary", "").blockers, "no script on an unapproved ledger")
        assertEquals(listOf(Blocker.LEDGER_NOT_APPROVED), RecapRulesV2.canVoice(recap(), null).blockers)

        val result = job.result(dir, id)!!
        assertEquals(WatchLedgerResult(watch.ledger!!.value, ledger.beats.size, 0, released = true), result)
        assertEquals(1, files.calls.count { it == "delete" }, "the uploaded copy is deleted after the run")
        assertEquals(3, made.size, "each window makes sure of the (cached) copy")
        assertEquals(joinPath(dir, movie.file), made.first().first)
        scope.cancel()
    }

    @Test fun aRestartSendsOnlyTheWindowsNotSavedAndReusesTheUpload() = runTest {
        setUp()
        busy += 2
        val (scope, r) = runner()
        val id = job.enqueue(r, dir, job.plan(dir)!!)
        advanceUntilIdle()
        assertEquals(AiJobState.PAUSED, jobs.load(id)!!.state, jobs.load(id)!!.error)
        assertEquals(listOf("w2", "w3"), jobs.load(id)!!.items)
        assertTrue(job.isItemDone(dir, id, "w1"))
        assertNull(recap().watch, "nothing joins the project before the last window")
        assertTrue(fs.exists(joinPath(VideoTranscriber.jobDir(dir, id), WatchLedgerJob.UPLOAD)))
        scope.cancel()

        val again = job()
        val (scope2, r2) = runner(again)
        r2.enqueue(jobs.load(id)!!)
        advanceUntilIdle()
        assertEquals(AiJobState.DONE, jobs.load(id)!!.state, jobs.load(id)!!.error)
        assertEquals(3, asked.size, "w1 was not sent again")
        assertEquals(listOf(0L, 50_000L, 100_000L), asked.map { it.startMs })
        assertEquals(1, files.calls.count { it == "start" }, "the active upload was reused, not sent again")
        assertNotNull(recap().watch?.ledger)
        assertNotNull(again.result(dir, id))
        scope2.cancel()
    }

    /**
     * The upload and every window of one job go with one key; key 1 at its daily limit while key 2 still asks: the job
     * pauses saying Resume uploads the video again with key 2 (and its size), and Resume does so and goes on there.
     */
    @Test fun aKeyAtItsDailyLimitPausesAndResumeUploadsAgainWithTheNextKey() = runTest {
        setUp()
        val keys = GeminiKeys({ listOf("key-one", "key-two") })
        val slots = mutableListOf<Int?>()
        val p = object : WatchProvider {
            override suspend fun watch(video: WirePart.FileRef, prompt: String, schema: JsonSchema, system: String?): AiResult<JsonElement> {
                val slot = currentCoroutineContext()[PinnedKey]?.slot
                slots += slot
                if (slot == 1) {
                    keys.spend(KeySlot(1, "key-one"))
                    return AiResult.RateLimited(60_000, "${GeminiKeys.ALL_AT_LIMIT}; they reset at midnight Pacific, in 1 min")
                }
                asked += video
                return fake.watch(video, prompt, schema, system)
            }
        }
        val j = WatchLedgerJob(session, fs, p, files, proxy = proxy, keys = keys)
        val (scope, r) = runner(j)
        val id = j.enqueue(r, dir, j.plan(dir)!!)
        advanceUntilIdle()
        val paused = jobs.load(id)!!
        assertEquals(AiJobState.PAUSED, paused.state, paused.error)
        assertEquals(KeySwitch(1, 2, 1L, KeySwitchReason.DAILY_LIMIT), WatchLedgerJob.keySwitchOf(paused.error.orEmpty()), paused.error)
        assertEquals(1, files.calls.count { it == "start" })

        r.enqueue(jobs.load(id)!!)
        advanceUntilIdle()
        assertEquals(AiJobState.DONE, jobs.load(id)!!.state, jobs.load(id)!!.error)
        assertEquals(listOf<Int?>(1, 2, 2, 2), slots, "every window after the switch goes with key 2")
        assertEquals(2, files.calls.count { it == "start" }, "key 2 uploaded the video again")
        assertEquals(1, asked.map { it.uri }.distinct().size)
        assertNotNull(recap().watch?.ledger)
        scope.cancel()
    }

    /** Key 1 not allowed this work (403) on a pinned Watch call while key 2 can: a key switch, not a failure. */
    @Test fun aDeniedKeyPausesAndResumeGoesOnWithTheNextKey() = runTest { switchesKey("permission_denied", KeySwitchReason.DENIED) }

    /** Key 1 not accepted (401): it is marked refused, as a text call marks it, and the job switches key. */
    @Test fun aRefusedKeyPausesAndResumeGoesOnWithTheNextKey() = runTest { switchesKey("invalid_api_key", KeySwitchReason.REFUSED) }

    /**
     * Key 1 answers [code] while key 2 can: the job pauses with a key switch instead of failing, and Resume uploads again
     * with key 2 — the key is not picked again this session.
     */
    private suspend fun TestScope.switchesKey(code: String, why: KeySwitchReason) {
        setUp()
        val keys = GeminiKeys({ listOf("key-one", "key-two") })
        val slots = mutableListOf<Int?>()
        val p = object : WatchProvider {
            override suspend fun watch(video: WirePart.FileRef, prompt: String, schema: JsonSchema, system: String?): AiResult<JsonElement> {
                val slot = currentCoroutineContext()[PinnedKey]?.slot
                slots += slot
                if (slot == 1) return AiResult.Failed(code, "Gemini says no ($code)")
                asked += video
                return fake.watch(video, prompt, schema, system)
            }
        }
        val j = WatchLedgerJob(session, fs, p, files, proxy = proxy, keys = keys)
        val (scope, r) = runner(j)
        val id = j.enqueue(r, dir, j.plan(dir)!!)
        advanceUntilIdle()
        val paused = jobs.load(id)!!
        assertEquals(AiJobState.PAUSED, paused.state, paused.error)
        assertEquals(KeySwitch(1, 2, 1L, why), WatchLedgerJob.keySwitchOf(paused.error.orEmpty()), paused.error)
        assertEquals(why == KeySwitchReason.REFUSED, keys.refused(KeySlot(1, "key-one")))

        r.enqueue(jobs.load(id)!!)
        advanceUntilIdle()
        assertEquals(AiJobState.DONE, jobs.load(id)!!.state, jobs.load(id)!!.error)
        assertEquals(listOf<Int?>(1, 2, 2, 2), slots, "every window after the switch goes with key 2")
        assertEquals(2, files.calls.count { it == "start" }, "key 2 uploaded the video again")
        scope.cancel()
    }

    /** Only key 1 is saved: a 403 still fails the job (nothing to switch to), as before. */
    @Test fun aDeniedKeyWithNoOtherKeyFails() = runTest {
        setUp()
        val keys = GeminiKeys({ listOf("key-one") })
        val p = object : WatchProvider {
            override suspend fun watch(video: WirePart.FileRef, prompt: String, schema: JsonSchema, system: String?): AiResult<JsonElement> =
                AiResult.Failed("permission_denied", "The caller does not have permission")
        }
        val j = WatchLedgerJob(session, fs, p, files, proxy = proxy, keys = keys)
        val (scope, r) = runner(j)
        val id = j.enqueue(r, dir, j.plan(dir)!!)
        advanceUntilIdle()
        val failed = jobs.load(id)!!
        assertEquals(AiJobState.FAILED, failed.state, failed.error)
        assertNull(WatchLedgerJob.keySwitchOf(failed.error.orEmpty()))
        scope.cancel()
    }

    /** Before each window the usage so far plus its high end is checked; the one that would pass is not sent. */
    @Test fun aWindowThatWouldPassTheBudgetIsNotSentUntilTheUserContinues() = runTest {
        setUp()
        val (scope, r) = runner()
        val plan = job.plan(dir)!!
        val high3 = job.requestHigh(plan, plan.windows[2])
        val cap = 2 * 5_600L + high3 - 1
        val id = job.enqueue(r, dir, plan, budget = cap)
        advanceUntilIdle()
        assertEquals(AiJobState.PAUSED, jobs.load(id)!!.state, jobs.load(id)!!.error)
        assertEquals(listOf("w3"), jobs.load(id)!!.items)
        assertEquals(2, asked.size, "the window that would pass the cap was not sent")
        assertEquals(BudgetStop(2 * 5_600L, high3, cap), job.budgetStop(dir, id), "the real usage of w1 and w2 + the high end of w3")
        assertNull(recap().watch)

        r.enqueue(jobs.load(id)!!)
        advanceUntilIdle()
        assertEquals(AiJobState.PAUSED, jobs.load(id)!!.state, "Resume alone stops again before sending")
        assertEquals(2, asked.size)

        assertTrue(job.continuePastBudget(dir, id))
        assertNull(job.budgetStop(dir, id))
        r.enqueue(jobs.load(id)!!)
        advanceUntilIdle()
        assertEquals(AiJobState.DONE, jobs.load(id)!!.state, jobs.load(id)!!.error)
        assertEquals(3, asked.size)
        assertNotNull(recap().watch?.ledger)
        assertFalse(job.continuePastBudget(dir, "wl-none"), "no such job")
        scope.cancel()
    }

    @Test fun aCapThatHoldsTheWholeRunNeverStopsIt() = runTest {
        setUp()
        val (scope, r) = runner()
        val plan = job.plan(dir)!!
        val id = job.enqueue(r, dir, plan, budget = 2 * 5_600L + job.requestHigh(plan, plan.windows[2]))
        advanceUntilIdle()
        assertEquals(AiJobState.DONE, jobs.load(id)!!.state, jobs.load(id)!!.error)
        assertEquals(3, asked.size)
        assertNull(job.budgetStop(dir, id))
        scope.cancel()
    }

    @Test fun aNewMovieWhileTheJobWaitsStopsIt() = runTest {
        setUp()
        busy += 2
        val (scope, r) = runner()
        val id = job.enqueue(r, dir, job.plan(dir)!!)
        advanceUntilIdle()
        assertEquals(AiJobState.PAUSED, jobs.load(id)!!.state)
        store.save(dir, (store.open(dir) as CoreResult.Ok).value.let { it.copy(recap = it.recap!!.copy(movie = movie.copy(sizeBytes = 8_000))) })
        r.enqueue(jobs.load(id)!!)
        advanceUntilIdle()
        assertEquals(AiJobState.FAILED, jobs.load(id)!!.state)
        assertEquals(WatchLedgerJob.MOVIE_CHANGED, jobs.load(id)!!.error)
        assertNull(recap().watch)
        scope.cancel()
    }
}
