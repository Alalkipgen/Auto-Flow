package io.github.alalkipgen.autoflow.core.recap

import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest

/**
 * The job queue and Android job risks: the one job loop of both runners ([AiJobExecutor]) and its store — no processor is
 * a failure, a kill between an item's output and its checkpoint does not redo the item, a Cancel during an item is
 * not overwritten, busy pauses, a damaged job file is reported and kept, a crash mid-save keeps the old state.
 */
class AiJobExecutorTest {
    private val fs = InMemoryFileSystem()
    private val store = AiJobStore(fs, "/jobs")
    private val fast = RpmPacer(1_000)

    private fun job(id: String = "j", items: List<String> = listOf("a", "b", "c"), state: AiJobState = AiJobState.QUEUED) =
        AiJob(id, AiJobKind.TTS_ALL, "/projects/P.autoflow", items = items, state = state)

    /** A processor whose outputs live in [outputs] (like takes in a project) and that knows them ([alreadyDone]). */
    private class Project(val fail: (String) -> Throwable? = { null }) : AiItemProcessor {
        val outputs = linkedSetOf<String>()
        val calls = mutableListOf<String>()
        override suspend fun process(job: AiJob, item: String) {
            calls += item
            fail(item)?.let { throw it }
            outputs += item
        }
        override suspend fun alreadyDone(job: AiJob, item: String) = item in outputs
    }

    private fun executor(p: AiItemProcessor?) = AiJobExecutor(store, p, pacer = { fast })

    @Test fun withoutAProcessorTheJobFailsAndIsNeverDone() = runTest {
        store.save(job())
        val out = executor(null).run("j")
        assertEquals(AiJobExecutor.Outcome.Failed(AiJobExecutor.NO_PROCESSOR), out)
        assertEquals(AiJobState.FAILED, store.load("j")!!.state)
        assertEquals(listOf("a", "b", "c"), store.load("j")!!.items, "nothing is checked off")
    }

    /**
     * A job with a run budget: each answered item counts the tokens it reported (or its high end when it reported none);
     * the item that would pass the cap is not sent, the job pauses with where it stopped, and Resume goes on past the cap.
     */
    @Test fun aJobThatWouldPassItsBudgetPausesBeforeTheItemAndResumeGoesOnPastIt() = runTest {
        // a reports 300 tokens, b is answered without counts (its high end, 400), c would need up to 400 more: 700 + 400 > 1000.
        store.save(job().withBudget(limitTokens = 1_000, highTokens = 1_200))
        assertEquals(400, store.load("j")!!.itemHighTokens)
        val p = object : AiItemProcessor {
            val calls = mutableListOf<String>()
            override suspend fun process(job: AiJob, item: String) {
                calls += item
                val timing = kotlin.coroutines.coroutineContext[AiRunTiming]!!
                if (item == "a") timing.addTokens(AiTokens(1, prompt = 200, output = 100))
                if (item == "b") timing.addTokens(AiTokens(1))
            }
        }
        val out = executor(p).run("j")
        val paused = store.load("j")!!
        assertEquals(AiJobExecutor.Outcome.Paused(AiJobExecutor.budgetPaused(BudgetStop(700, 400, 1_000))), out)
        assertEquals(listOf("a", "b"), p.calls, "c was not sent")
        assertEquals(AiJobState.PAUSED, paused.state)
        assertEquals(listOf("c"), paused.items)
        assertEquals(700, paused.budgetUsedTokens)
        assertEquals(BudgetStop(700, 400, 1_000), paused.budgetStop)
        assertEquals("Paused at this run's budget of 1000 tokens: 700 used, up to 400 more. Nothing was sent; Resume goes on past it.", paused.error)

        // Resume is the go-ahead: the cap is lifted for this run and c is sent.
        assertEquals(AiJobStore.Enqueue("j", true), store.prepareEnqueue(paused))
        val resumed = store.load("j")!!
        assertEquals(null, resumed.limitTokens)
        assertEquals(null, resumed.budgetStop)
        assertEquals(AiJobExecutor.Outcome.Done, executor(p).run("j"))
        assertEquals(listOf("a", "b", "c"), p.calls)
    }

    @Test fun aJobWithoutABudgetOrWithinItNeverPauses() = runTest {
        store.save(job())
        assertEquals(AiJobExecutor.Outcome.Done, executor(Project()).run("j"))
        assertEquals(0, store.load("j")!!.budgetUsedTokens, "no cap, nothing counted")
        store.save(job("k").withBudget(limitTokens = 1_200, highTokens = 1_200))
        val answered = object : AiItemProcessor {
            override suspend fun process(job: AiJob, item: String) { kotlin.coroutines.coroutineContext[AiRunTiming]!!.addTokens(AiTokens(1)) }
        }
        assertEquals(AiJobExecutor.Outcome.Done, executor(answered).run("k"))
        assertEquals(1_200, store.load("k")!!.budgetUsedTokens, "three items at their high end, exactly the cap")
        store.save(job("n").withBudget(limitTokens = 100, highTokens = 300))
        assertEquals(AiJobExecutor.Outcome.Done, executor(Project()).run("n"), "items that send no request cost nothing")
        assertEquals(0, store.load("n")!!.budgetUsedTokens)
        assertEquals(job("x"), job("x").withBudget(limitTokens = null, highTokens = 5_000), "no cap set: the job is unchanged")
    }

    /** An item that pauses or fails after some of its requests were answered still counts them, so a Resume under the cap does not pass it. */
    @Test fun anItemThatStopsAfterAnAnswerStillCountsItsTokens() = runTest {
        store.save(job().withBudget(limitTokens = 1_000, highTokens = 900)) // 300 an item
        var busy = true
        val p = object : AiItemProcessor {
            val calls = mutableListOf<String>()
            override suspend fun process(job: AiJob, item: String) {
                calls += item
                kotlin.coroutines.coroutineContext[AiRunTiming]!!.addTokens(AiTokens(1, prompt = 250, output = 100))
                if (item == "b" && busy) { busy = false; throw AiItemPaused("Gemini is busy") }
            }
        }
        assertEquals(AiJobExecutor.Outcome.Paused("Gemini is busy"), executor(p).run("j"))
        assertEquals(700, store.load("j")!!.budgetUsedTokens, "a's 350 and the 350 b used before it paused")
        store.prepareEnqueue(store.load("j")!!)
        // b again: 700 + 300 fits the cap; c would then need 300 more on top of 1050.
        assertEquals(AiJobExecutor.Outcome.Paused(AiJobExecutor.budgetPaused(BudgetStop(1_050, 300, 1_000))), executor(p).run("j"))
        assertEquals(listOf("a", "b", "b"), p.calls)

        store.save(job("f").withBudget(limitTokens = 1_000, highTokens = 900))
        val failing = object : AiItemProcessor {
            override suspend fun process(job: AiJob, item: String) {
                kotlin.coroutines.coroutineContext[AiRunTiming]!!.addTokens(AiTokens(1, prompt = 100, output = 20))
                error("bad answer")
            }
        }
        assertEquals(AiJobExecutor.Outcome.Failed("bad answer"), executor(failing).run("f"))
        assertEquals(120, store.load("f")!!.budgetUsedTokens, "a failed item's answered request counts too")
    }

    @Test fun everyItemIsCheckpointedThenTheJobIsDone() = runTest {
        store.save(job())
        val p = Project()
        val seen = mutableListOf<List<String>>()
        val out = AiJobExecutor(store, p, pacer = { fast }, onChange = { seen += it.items }).run("j")
        assertEquals(AiJobExecutor.Outcome.Done, out)
        assertEquals(listOf("a", "b", "c"), p.calls)
        assertEquals(listOf(listOf("a", "b", "c"), listOf("b", "c"), listOf("c"), emptyList(), emptyList()), seen)
        assertEquals(AiJobState.DONE, store.load("j")!!.state)
    }

    /** The tokens a run's requests report are kept with the job, and a resumed run adds to them. */
    @Test fun theRunsTokensAreKeptWithTheJob() = runTest {
        store.save(job().copy(tokens = AiTokens(1, 100, 0, 10, 0)))
        val p = object : AiItemProcessor {
            override suspend fun process(job: AiJob, item: String) {
                kotlin.coroutines.coroutineContext[AiRunTiming]!!.addTokens(AiTokens.of(1_000, 600, 50, null))
            }
            override suspend fun alreadyDone(job: AiJob, item: String) = false
        }
        assertEquals(AiJobExecutor.Outcome.Done, executor(p).run("j"))
        val done = store.load("j")!!
        assertEquals(AiTokens(4, 3_100, 1_800, 160, 0), done.tokens)
        assertEquals(done.tokens, AiTokens.last(listOf(done, job("k").copy(tokens = AiTokens(9, 9, 9, 9, 9))), AiJobKind.TTS_ALL), "not done = not a last run")
        assertEquals(null, AiTokens.last(listOf(done), AiJobKind.SCRIPT))
    }

    /** The process dies after item b's output is saved but before the checkpoint: the next run does not redo b. */
    @Test fun aKillBetweenOutputAndCheckpointDoesNotRedoTheItem() = runTest {
        store.save(job())
        val p = Project()
        val dying = object : AiItemProcessor by p {
            override suspend fun process(job: AiJob, item: String) {
                p.process(job, item)
                if (item == "b") throw CancellationException("process killed")
            }
        }
        assertFailsWith<CancellationException> { executor(dying).run("j") }
        assertEquals(AiJobState.RUNNING, store.load("j")!!.state, "left RUNNING: a restart resumes it")
        assertEquals(listOf("b", "c"), store.load("j")!!.items, "b's checkpoint was lost")

        assertEquals(AiJobExecutor.Outcome.Done, executor(p).run("j"))
        assertEquals(listOf("a", "b", "c"), p.calls, "b is found in the project, not made again")
        assertEquals(setOf("a", "b", "c"), p.outputs)
    }

    /** A Cancel saved while an item runs (Android: only the flag) is not overwritten by the item's checkpoint. */
    @Test fun aCancelDuringAnItemIsNotOverwritten() = runTest {
        store.save(job())
        val p = Project()
        val cancelling = object : AiItemProcessor by p {
            override suspend fun process(job: AiJob, item: String) {
                p.process(job, item)
                if (item == "a") store.update("j") { it.copy(state = AiJobState.CANCELLED) }
            }
        }
        assertEquals(AiJobExecutor.Outcome.Cancelled, executor(cancelling).run("j"))
        val saved = store.load("j")!!
        assertEquals(AiJobState.CANCELLED, saved.state)
        assertEquals(listOf("b", "c"), saved.items, "a was made, b and c were not")
        assertEquals(listOf("a"), p.calls)
        assertEquals(AiJobExecutor.Outcome.Cancelled, executor(p).run("j"), "a cancelled job never runs again")
    }

    /** A Cancel that lands after the last checkpoint but before the job is ended keeps the items it still lists. */
    @Test fun aCancelRightBeforeTheEndKeepsItsItems() = runTest {
        store.save(job())
        var cancelled = false
        val out = AiJobExecutor(store, Project(), pacer = { fast }, onChange = {
            if (!cancelled && it.state == AiJobState.RUNNING && it.items.isEmpty()) {
                cancelled = true
                store.update("j") { j -> j.copy(state = AiJobState.CANCELLED, items = listOf("d")) }
            }
        }).run("j")
        assertEquals(AiJobExecutor.Outcome.Cancelled, out)
        val saved = store.load("j")!!
        assertEquals(AiJobState.CANCELLED, saved.state)
        assertEquals(listOf("d"), saved.items, "not cleared as if it were done")
    }

    @Test fun busyPausesAndOtherErrorsFailKeepingTheRemainingItems() = runTest {
        store.save(job("busy"))
        val busy = Project { if (it == "b") AiItemPaused("model is busy · Resume") else null }
        assertEquals(AiJobExecutor.Outcome.Paused("model is busy · Resume"), executor(busy).run("busy"))
        assertEquals(AiJobState.PAUSED, store.load("busy")!!.state)
        assertEquals(listOf("b", "c"), store.load("busy")!!.items)

        store.save(job("bad"))
        val bad = Project { if (it == "a") IllegalStateException("Model unavailable") else null }
        assertEquals(AiJobExecutor.Outcome.Failed("Model unavailable"), executor(bad).run("bad"))
        assertEquals(listOf("a", "b", "c"), store.load("bad")!!.items)

        store.save(job("kind").copy(kind = AiJobKind.PUBLISH_KIT))
        val unsupported = AiItemProcessor { j, _ -> throw UnsupportedAiJob(j.kind) }
        assertIs<AiJobExecutor.Outcome.Failed>(executor(unsupported).run("kind"))
        assertEquals(AiJobState.FAILED, store.load("kind")!!.state, "an unsupported kind is never Done")
    }

    @Test fun aDamagedJobFileIsReportedAndKept() = runTest {
        store.save(job("ok"))
        fs.writeDurably("/jobs/bad.json", "{\"id\":\"bad\",\"kind\":\"TTS_".encodeToByteArray())
        val out = executor(Project()).run("bad")
        assertIs<AiJobExecutor.Outcome.Damaged>(out)
        assertIs<AiJobStore.Read.Damaged>(store.read("bad"))
        assertEquals(AiJobStore.Read.Missing, store.read("nope"))
        assertContentEquals("{\"id\":\"bad\",\"kind\":\"TTS_".encodeToByteArray(), fs.read("/jobs/bad.json"), "left as it is")
        assertEquals(listOf("bad"), store.damaged())
        assertEquals(listOf("ok"), store.loadAll().map { it.id })
    }

    /** A save that dies half way (power cut) leaves the previous state, not a truncated file. */
    @Test fun aCrashMidSaveKeepsThePreviousState() {
        val crashing = HalfWrite(InMemoryFileSystem())
        val s = AiJobStore(crashing, "/jobs")
        s.save(job(items = listOf("a", "b")))
        crashing.crashNext = true
        runCatching { s.save(job(items = listOf("b"), state = AiJobState.RUNNING)) }
        assertEquals(listOf("a", "b"), s.load("j")!!.items, "the last complete save")
        assertEquals(emptyList(), s.damaged())
    }

    @Test fun jobsOfOneKindAndLimitShareOnePacer() {
        assertSame(RpmPacers.forJob(job("x")), RpmPacers.forJob(job("y")))
        assertNotSame(RpmPacers.forJob(job("x")), RpmPacers.forJob(job("x").copy(kind = AiJobKind.TRANSCRIBE)))
    }

    /** Writes the first half of the bytes, then fails, when [crashNext] is set. */
    private class HalfWrite(val fs: InMemoryFileSystem) : FileSystem by fs {
        var crashNext = false
        override fun writeDurably(path: String, bytes: ByteArray) {
            if (!crashNext) return fs.writeDurably(path, bytes)
            crashNext = false
            fs.writeDurably(path, bytes.copyOf(bytes.size / 2))
            error("power cut")
        }
    }
}
