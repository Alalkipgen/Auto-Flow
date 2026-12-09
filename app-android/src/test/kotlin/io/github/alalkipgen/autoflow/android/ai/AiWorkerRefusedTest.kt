package io.github.alalkipgen.autoflow.android.ai

import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.recap.AiJob
import io.github.alalkipgen.autoflow.core.recap.AiJobExecutor
import io.github.alalkipgen.autoflow.core.recap.AiJobKind
import io.github.alalkipgen.autoflow.core.recap.AiJobState
import io.github.alalkipgen.autoflow.core.recap.AiJobStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest

/**
 * A queued AI job that Android will not start in the background (Android 12+ refuses the foreground start) is paused
 * with the reason instead of staying Queued, and Resume puts it back in the chain with its remaining items.
 */
class AiWorkerRefusedTest {
    private val store = AiJobStore(InMemoryFileSystem(), "/jobs")

    private fun job(id: String, state: AiJobState = AiJobState.QUEUED) =
        AiJob(id, AiJobKind.DUB_TTS, "/projects/P.autoflow", items = listOf("l1", "l2"), state = state)

    @Test fun aRefusedJobIsPausedWithTheReason() {
        store.save(job("next"))
        val paused = AiWorker.pauseRefused(store, "next")!!
        assertEquals(AiJobState.PAUSED, paused.state)
        assertEquals(AiJobExecutor.BACKGROUND_REFUSED, paused.error)
        assertEquals(listOf("l1", "l2"), paused.items, "no item is lost")
        assertEquals(paused, store.load("next"), "saved to the job file")
    }

    @Test fun aJobThatEndedMeanwhileIsLeftAsItIs() {
        store.save(job("cancelled", AiJobState.CANCELLED))
        store.save(job("done", AiJobState.DONE))
        AiWorker.pauseRefused(store, "cancelled")
        AiWorker.pauseRefused(store, "done")
        assertEquals(AiJobState.CANCELLED, store.load("cancelled")!!.state)
        assertEquals(AiJobState.DONE, store.load("done")!!.state)
        assertNull(AiWorker.pauseRefused(store, "missing"), "a missing job is not written")
    }

    @Test fun resumeQueuesTheRefusedJobAgain() = runTest {
        store.save(job("next"))
        AiWorker.pauseRefused(store, "next")
        val chain = mutableListOf<String>()
        WorkManagerAiJobRunner(store, { chain += it }, CoroutineScope(StandardTestDispatcher(testScheduler))).enqueue(store.load("next")!!)
        assertEquals(listOf("next"), chain)
        val queued = store.load("next")!!
        assertEquals(AiJobState.QUEUED, queued.state)
        assertNull(queued.error)
        assertEquals(listOf("l1", "l2"), queued.items)
    }

    @Test fun aJobStoppedAtTheSixHourLimitKeepsThatReasonWhenItsRerunIsRefused() {
        store.save(job("long", AiJobState.RUNNING))
        val paused = AiWorker.pauseLimit(store, "long")!!
        assertEquals(AiJobState.PAUSED, paused.state)
        assertEquals(AiJobExecutor.FGS_LIMIT, paused.error)
        assertEquals(AiJobExecutor.FGS_LIMIT, AiWorker.pauseRefused(store, "long")!!.error, "the rerun in the background is refused")
        store.save(job("cancelled", AiJobState.CANCELLED))
        assertNull(AiWorker.pauseLimit(store, "cancelled"), "a cancelled job stays cancelled")
        assertEquals(AiJobState.CANCELLED, store.load("cancelled")!!.state)
    }

    /** Opening the app continues the jobs Android paused, and only those. */
    @Test fun openingTheAppContinuesOnlyTheJobsAndroidPaused() = runTest {
        store.save(job("a").copy(state = AiJobState.PAUSED, error = AiJobExecutor.FGS_LIMIT))
        store.save(job("b").copy(state = AiJobState.PAUSED, error = AiJobExecutor.BACKGROUND_REFUSED))
        store.save(job("c").copy(state = AiJobState.PAUSED, error = "Gemini is busy"))
        store.save(job("d").copy(state = AiJobState.FAILED, error = AiJobExecutor.FGS_LIMIT))
        store.save(job("e", AiJobState.CANCELLED))
        val chain = mutableListOf<String>()
        val runner = WorkManagerAiJobRunner(store, { chain += it }, CoroutineScope(StandardTestDispatcher(testScheduler)))
        assertEquals(listOf("a", "b"), runner.continueWaiting())
        assertEquals(listOf("a", "b"), chain)
        assertEquals(listOf(AiJobState.QUEUED, AiJobState.QUEUED, AiJobState.PAUSED, AiJobState.FAILED, AiJobState.CANCELLED),
            listOf("a", "b", "c", "d", "e").map { store.load(it)!!.state })
        assertEquals(listOf("l1", "l2"), store.load("a")!!.items, "it continues with the items left")
        assertEquals(emptyList<String>(), runner.continueWaiting(), "queued jobs are not added again")
    }
}
