package io.github.alalkipgen.autoflow.ui.recap

import io.github.alalkipgen.autoflow.ai.fake.FakeFiles
import io.github.alalkipgen.autoflow.ai.fake.FakeWatchProvider
import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.getOrNull
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.io.joinPath
import io.github.alalkipgen.autoflow.core.model.ArtifactKind
import io.github.alalkipgen.autoflow.core.model.CoreJson
import io.github.alalkipgen.autoflow.core.model.Mode
import io.github.alalkipgen.autoflow.core.recap.AiJob
import io.github.alalkipgen.autoflow.core.recap.AiJobKind
import io.github.alalkipgen.autoflow.core.recap.AiJobRunner
import io.github.alalkipgen.autoflow.core.recap.AiJobState
import io.github.alalkipgen.autoflow.core.recap.BudgetStop
import io.github.alalkipgen.autoflow.core.recap.BudgetVerdict
import io.github.alalkipgen.autoflow.core.recap.RunBudget
import io.github.alalkipgen.autoflow.core.recap.RecapMovie
import io.github.alalkipgen.autoflow.core.recap.RecapRulesV2
import io.github.alalkipgen.autoflow.core.recap.RecapScene
import io.github.alalkipgen.autoflow.core.recap.RecapV2
import io.github.alalkipgen.autoflow.core.store.ArtifactStore
import io.github.alalkipgen.autoflow.core.store.ProjectStore
import io.github.alalkipgen.autoflow.core.watch.Beat
import io.github.alalkipgen.autoflow.core.watch.BeatLedger
import io.github.alalkipgen.autoflow.core.watch.BeatLedgers
import io.github.alalkipgen.autoflow.core.watch.BeatRules
import io.github.alalkipgen.autoflow.core.watch.BeatType
import io.github.alalkipgen.autoflow.core.watch.RecapWatch
import io.github.alalkipgen.autoflow.core.workflow.Blocker
import io.github.alalkipgen.autoflow.core.workflow.WorkflowRules
import io.github.alalkipgen.autoflow.media.watch.WatchProxy
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.subtitles.VideoTranscriber
import io.github.alalkipgen.autoflow.ui.projects.CurrentProject
import io.github.alalkipgen.autoflow.ui.projects.OpenProject
import io.github.alalkipgen.autoflow.ui.projects.ProjectIndex
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.test.*

/**
 * P13-3b (next-level §9): the Beats card's model — Watch the video asks first and then queues the job; every edit is a new
 * ledger and takes the approval back; Approve only on a valid ledger of the current movie; Don't use Watch Mode puts the
 * gates back as before; a job that ends re-reads the Recap screen.
 */
class WatchBeatsModelTest {
    private val fs = InMemoryFileSystem()
    private val store = ProjectStore(fs)
    private val current = CurrentProject()
    private val session = ProjectSession(fs, store, ProjectIndex(fs, "/h/projects.json"), current)
    private val dir = "/p/Recap.autoflow"
    private val movie = RecapMovie("source/movie.mp4", 9_000, durationMs = 150_000, width = 1920, height = 1080)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private var changes = 0

    private class Runner : AiJobRunner {
        override val jobs = MutableStateFlow<List<AiJob>>(emptyList())
        override suspend fun enqueue(job: AiJob): String = job.id.also { jobs.value = jobs.value + job.copy(state = AiJobState.RUNNING) }
        override suspend fun cancel(id: String) { jobs.value = jobs.value.filterNot { it.id == id } }
        override suspend fun refresh() = Unit
    }

    private val runner = Runner()
    private val proxy = WatchProxyMaker { _, _, _, _, _ -> WatchProxy.Result.Made("/tmp/none.mp4", 1, cached = true) }
    private fun model(gemini: Boolean = true, speech: SpeechShareCheck? = null, budget: () -> RunBudget = { RunBudget() }) = WatchBeatsModel(session,
        WatchLedgerJob(session, fs, FakeWatchProvider().takeIf { gemini }, FakeFiles(now = { System.currentTimeMillis() }), proxy = proxy),
        runner, scope, { changes++ }, budget, speech = speech)

    private fun beat(n: Int, start: Long, end: Long, visual: String = "မြင်ကွင်း $n", type: BeatType = BeatType.VISUAL) =
        Beat(BeatRules.id(n), start, end, type, visual)

    private fun open(recap: RecapV2 = RecapV2(rightsConfirmed = true, movie = movie, scenes = listOf(RecapScene(0, 4_000, picked = true))),
        beats: List<Beat>? = null, approved: Boolean = false) {
        val p = (store.create(dir, "Recap", Mode.MOVIE_RECAP) as CoreResult.Ok).value
        val watch = beats?.let { b ->
            val ledger = BeatLedger(movieKey = BeatLedgers.movieKey(movie), fps = 1.0, windows = 3, beats = b)
            val put = ArtifactStore(fs, dir).put(CoreJson.encodeToString(BeatLedger.serializer(), ledger).encodeToByteArray(), ArtifactKind.BEAT_LEDGER, "json")
            RecapWatch((put as CoreResult.Ok).value.id, ledger.movieKey, approved)
        }
        val saved = (store.save(dir, p.copy(recap = recap.copy(watch = watch))) as CoreResult.Ok).value
        current.set(OpenProject(dir, saved))
    }

    private val recap get() = session.open!!.project.recap!!

    @Test fun watchTheVideoAsksFirstThenStartQueuesOneJobOfEveryWindow() {
        open()
        val m = model()
        m.ask()
        val s = m.state.value
        assertEquals(dir, s.dir)
        assertEquals(3, s.confirm!!.windows.size)
        assertEquals(3, s.estimate!!.requests)
        assertTrue(s.estimate.uploadBytes > 0)
        assertTrue(runner.jobs.value.isEmpty(), "nothing is sent before Start")
        m.dismiss()
        assertNull(m.state.value.confirm)
        assertTrue(runner.jobs.value.isEmpty())
        m.ask(); m.start()
        val queued = runner.jobs.value.single()
        assertEquals(AiJobKind.WATCH_LEDGER to listOf("w1", "w2", "w3"), queued.kind to queued.items)
        assertEquals(queued.id, m.jobOf(dir, runner.jobs.value)?.id)
        m.ask()
        assertEquals(UiText.JOB_ALREADY_RUNNING, m.state.value.notice?.key, "one job per film")
    }

    @Test fun withoutGeminiRightsOrAMovieItSaysWhyAndSendsNothing() {
        open(RecapV2(rightsConfirmed = false, movie = movie))
        model(gemini = false).let { it.ask(); assertEquals(UiText.WATCH_UNAVAILABLE, it.state.value.notice?.key) }
        model().let { it.ask(); assertEquals(UiText.BLOCKER_NO_RIGHTS, it.state.value.notice?.key) }
        store.save(dir, session.open!!.project.copy(recap = RecapV2(rightsConfirmed = true))).let { current.set(OpenProject(dir, (it as CoreResult.Ok).value)) }
        model().let { it.ask(); assertEquals(UiText.BLOCKER_NO_MOVIE, it.state.value.notice?.key); assertNull(it.state.value.confirm) }
        assertTrue(runner.jobs.value.isEmpty())
    }

    @Test fun everyEditIsANewLedgerAndTakesTheApprovalBack() {
        open(beats = listOf(beat(1, 1_000, 9_000), beat(2, 10_000, 16_000, type = BeatType.DIALOGUE), beat(3, 20_000, 30_000)), approved = true)
        val m = model()
        val first = recap.watch!!.ledger
        assertTrue(WorkflowRules.canUseLedger(recap).allowed)

        assertTrue(m.importance("B001", 5))
        val second = recap.watch!!
        assertNotEquals(first, second.ledger, "a new bl artifact")
        assertFalse(second.approved, "an edit takes the approval back")
        assertEquals(listOf(Blocker.LEDGER_NOT_APPROVED), WorkflowRules.canUseLedger(recap).blockers)
        assertEquals(5, m.ledger(session.open)!!.beats[0].importance)
        assertNotNull(session.readJson(first!!, BeatLedger.serializer()).getOrNull(), "the earlier ledger stays")
        assertEquals(1, changes, "the Recap screen re-reads the project")

        assertTrue(m.save("B002", 10_500, 17_000, " ထွက်ပြေးတယ် ", "Run!"))
        m.ledger(session.open)!!.beats[1].let { assertEquals(Triple(10_500L, 17_000L, "ထွက်ပြေးတယ်"), Triple(it.startMs, it.endMs, it.visualMy)) }
        assertTrue(m.mergeWithNext("B001"))
        assertEquals(listOf("B001", "B002"), m.ledger(session.open)!!.beats.map { it.id })
        assertEquals(BeatType.MIXED, m.ledger(session.open)!!.beats[0].type)
        assertTrue(m.delete("B002"))
        assertEquals(1, m.ledger(session.open)!!.beats.size)
        assertFalse(m.delete("B009"), "no such beat")
        assertFalse(m.save("B001", 5_000, 4_000, "x", ""), "an end before its start is not saved")
        assertTrue(m.importance("B001", 5), "no change = nothing written")
        assertEquals(4, changes)
    }

    @Test fun approveOnlyAValidLedgerOfTheCurrentMovie() {
        open(beats = listOf(beat(1, 1_000, 9_000), beat(2, 10_000, 40_000)))
        val m = model()
        assertEquals(listOf(Blocker.LEDGER_INVALID), m.gate(session.open, m.ledger(session.open)).blockers, "a 30 s beat")
        assertFalse(m.approve())
        assertEquals(Blocker.LEDGER_NOT_APPROVED, RecapRulesV2.canGenerateScript(recap, "summary", "1\n00:00:01,000 --> 00:00:02,000\nhi").blockers.first(),
            "no script on an unapproved ledger")
        assertTrue(m.save("B002", 10_000, 20_000, "မြင်ကွင်း 2", ""))
        assertTrue(m.gate(session.open, m.ledger(session.open)).allowed)
        assertTrue(m.approve())
        assertTrue(recap.watch!!.approved)
        assertTrue(WorkflowRules.canUseLedger(recap).allowed)
        assertFalse(Blocker.LEDGER_NOT_APPROVED in RecapRulesV2.canGenerateScript(recap, "summary", "").blockers)

        // Another movie: the ledger is outdated and cannot be approved again.
        val other = movie.copy(sizeBytes = 10_000)
        store.save(dir, session.open!!.project.let { it.copy(recap = it.recap!!.copy(movie = other)) }).let { current.set(OpenProject(dir, (it as CoreResult.Ok).value)) }
        assertEquals(listOf(Blocker.LEDGER_OUTDATED), m.gate(session.open, m.ledger(session.open)).blockers)
        assertEquals(listOf(Blocker.LEDGER_OUTDATED), WorkflowRules.canUseLedger(recap).blockers)
        assertFalse(m.approve())
    }

    @Test fun dontUseWatchModeForgetsTheLedgerAndTheGatesAreAsBefore() {
        open(beats = listOf(beat(1, 1_000, 9_000)))
        val m = model()
        assertFalse(WorkflowRules.canUseLedger(recap).allowed)
        m.askLeave()
        assertTrue(m.state.value.leaving)
        m.stay()
        assertFalse(m.state.value.leaving)
        assertNotNull(recap.watch)
        m.askLeave()
        assertTrue(m.leave())
        assertNull(recap.watch)
        assertFalse(m.state.value.leaving)
        assertTrue(WorkflowRules.canUseLedger(recap).allowed)
        assertNull(m.ledger(session.open))
    }

    @Test fun aWatchJobThatEndsRereadsTheRecapScreen() {
        open()
        model()
        runner.jobs.value = listOf(AiJob("wl-1", AiJobKind.WATCH_LEDGER, dir, listOf("w1", "w2"), AiJobState.RUNNING))
        assertEquals(0, changes)
        runner.jobs.value = listOf(AiJob("wl-1", AiJobKind.WATCH_LEDGER, dir, emptyList(), AiJobState.DONE))
        assertEquals(1, changes)
        runner.jobs.value = listOf(AiJob("ds-1", AiJobKind.DUB_SPEAKERS, dir, listOf("p1"), AiJobState.RUNNING))
        runner.jobs.value = emptyList()
        assertEquals(1, changes, "only Watch the video jobs")
    }

    /** P13-6 (§6.10): the dialog checks the run's high end against Settings → AI; the cap goes with the job; a stop offers Continue. */
    @Test fun theDialogChecksTheBudgetAndTheCapGoesWithTheJob() {
        open()
        var budget = RunBudget()
        val m = model { budget }
        m.ask()
        val e = m.state.value.estimate!!
        assertEquals(BudgetVerdict.SEND, m.state.value.verdict, "$e is under the 300 k line")
        assertEquals(1L, m.minutes(e), "3 requests, at most 5 a minute")
        budget = RunBudget(confirmTokens = e.highTokens - 1)
        m.ask()
        assertEquals(BudgetVerdict.CONFIRM, m.state.value.verdict)
        budget = RunBudget(limitTokens = e.highTokens - 1)
        m.ask()
        assertEquals(BudgetVerdict.OVER, m.state.value.verdict)
        assertEquals(e.highTokens - 1, m.state.value.budget.limitTokens)
        assertTrue(runner.jobs.value.isEmpty(), "asking sends nothing")
        m.start()
        val queued = runner.jobs.value.single()
        val folder = VideoTranscriber.jobDir(dir, queued.id)
        assertEquals(WatchBudget(e.highTokens - 1), CoreJson.decodeFromString(WatchBudget.serializer(), fs.read(joinPath(folder, WatchLedgerJob.BUDGET)).decodeToString()),
            "the cap at Start goes with the job")
        assertNull(m.budgetStop(queued))

        val stop = BudgetStop(40_000, 21_000, e.highTokens - 1)
        fs.writeDurably(joinPath(folder, WatchLedgerJob.BUDGET), CoreJson.encodeToString(WatchBudget.serializer(), WatchBudget(stop.limitTokens, stop)).encodeToByteArray())
        val paused = queued.copy(state = AiJobState.PAUSED, items = listOf("w3"))
        assertEquals(stop, m.budgetStop(paused))
        assertNotNull(m.continueRun(paused))
        assertNull(m.budgetStop(paused))
        assertEquals(WatchBudget(null, null, lifted = true),
            CoreJson.decodeFromString(WatchBudget.serializer(), fs.read(joinPath(folder, WatchLedgerJob.BUDGET)).decodeToString()))
        assertEquals(2, runner.jobs.value.size, "Continue resumed the job")
    }

    @Test fun noCapIsKeptWithAJobStartedWithoutOne() {
        open()
        val m = model()
        m.ask(); m.start()
        val queued = runner.jobs.value.single()
        assertFalse(fs.exists(joinPath(VideoTranscriber.jobDir(dir, queued.id), WatchLedgerJob.BUDGET)))
        assertNull(m.budgetStop(queued))
    }

    @AfterTest fun tearDown() { scope.coroutineContext[kotlinx.coroutines.Job]?.cancel() }

    /** F5 U-3 (D-202): 0.5 fps first with the measured cost for this film, 1 fps beside it; choosing moves the range and the budget line. */
    @Test fun theCostCardOffersHalfAFrameASecondFirstAndOneBesideIt() {
        open()
        var budget = RunBudget()
        val m = model { budget }
        m.ask()
        val s = m.state.value
        assertEquals(listOf(true to 0.5, false to 1.0), s.options.map { it.slow to it.request.fps })
        assertEquals(0.5, s.confirm!!.fps, "0.5 fps is the default")
        // 150 s of film: 48 247 × 150 / 600 = 12 061.75 tokens, × 0.8 … 1.3; one request per part
        assertEquals(io.github.alalkipgen.autoflow.ai.usage.CostEstimate(9_649, 15_680, 3, s.estimate!!.uploadBytes, 60), s.estimate)
        assertEquals(0.0068, s.options[0].usd!!, 1e-9)
        assertEquals(0.007975, s.options[1].usd!!, 1e-9)
        assertTrue(s.options[1].estimate.highTokens > s.estimate.highTokens)
        budget = RunBudget(confirmTokens = s.estimate.highTokens + 1)
        m.ask()
        assertEquals(BudgetVerdict.SEND, m.state.value.verdict)
        m.choose(slow = false)
        assertEquals(1.0, m.state.value.confirm!!.fps)
        assertEquals(m.state.value.options[1].estimate, m.state.value.estimate)
        assertEquals(BudgetVerdict.CONFIRM, m.state.value.verdict, "1 fps passes the confirm line")
        m.choose(slow = true)
        assertEquals(BudgetVerdict.SEND, m.state.value.verdict)
        m.choose(slow = false)
        assertTrue(runner.jobs.value.isEmpty(), "choosing sends nothing")
        m.start()
        val queued = runner.jobs.value.single()
        val sent = CoreJson.decodeFromString(WatchLedgerRequest.serializer(),
            fs.read(joinPath(VideoTranscriber.jobDir(dir, queued.id), VideoTranscriber.REQUEST)).decodeToString())
        assertEquals(1.0 to false, sent.fps to sent.slow, "the job watches at the chosen speed")
    }

    /** F5 U-3 (D-220): little speech heard on the device suggests Watch once per film; it never asks or starts by itself. */
    @Test fun littleSpeechSuggestsWatchButNeverStartsIt() {
        open()
        val fake = SpeechShareFake(share = 0.1)
        val m = model(speech = fake.check)
        assertNull(m.suggestion(session.open, m.speechShares.value))
        m.checkSpeech(session.open)
        assertEquals(0.1, m.suggestion(session.open, m.speechShares.value)!!, 1e-9)
        assertEquals(6 - 3, 6 - fake.read.size, "a 150 s film is heard whole, in three spans")
        assertNull(m.checkSpeech(session.open), "once per film")
        assertTrue(runner.jobs.value.isEmpty() && m.state.value.confirm == null, "nothing is asked or sent")

        val talky = SpeechShareFake(share = 0.6)
        val m2 = model(speech = talky.check)
        m2.checkSpeech(session.open)
        assertEquals(0.6, m2.speechShares.value.values.single()!!, 1e-9)
        assertNull(m2.suggestion(session.open, m2.speechShares.value), "enough speech: no suggestion")

        val none = SpeechShareFake(vadReady = false)
        val m3 = model(speech = none.check)
        m3.checkSpeech(session.open)
        assertNull(m3.suggestion(session.open, m3.speechShares.value), "no VAD model: no suggestion")
        assertEquals(0, none.downloads)

        // Not offered when Watch cannot run, nor on a project already in Watch Mode.
        assertNull(model(gemini = false, speech = SpeechShareFake().check).checkSpeech(session.open))
        check(session.update(dir, session.open!!.project.id) { it.copy(recap = it.recap!!.copy(watch = RecapWatch())) } is CoreResult.Ok)
        val m4 = model(speech = SpeechShareFake(share = 0.0).check)
        assertNull(m4.checkSpeech(session.open))
        assertNull(m4.suggestion(session.open, mapOf(BeatLedgers.movieKey(movie) to 0.0)))
    }

    @Test fun aFilmWithNoSoundIsSuggestedWithNoVad() {
        open(RecapV2(rightsConfirmed = true, movie = movie.copy(hasAudio = false)))
        val fake = SpeechShareFake(vadReady = false)
        val m = model(speech = fake.check)
        m.checkSpeech(session.open)
        assertEquals(0.0, m.suggestion(session.open, m.speechShares.value))
        assertTrue(fake.read.isEmpty())
    }
}
