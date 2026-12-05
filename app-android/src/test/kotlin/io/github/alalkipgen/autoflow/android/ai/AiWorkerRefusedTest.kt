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
}
