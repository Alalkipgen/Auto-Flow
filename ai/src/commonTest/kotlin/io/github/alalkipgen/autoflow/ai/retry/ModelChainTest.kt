package io.github.alalkipgen.autoflow.ai.retry

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.usage.UsageCounter
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class ModelChainTest {
    private val models = listOf("m1", "m2")

    /** Plays scripted outcomes per model; records the call order. */
    private class Script(vararg perModel: Pair<String, List<Attempt<String>>>) {
        private val queues = perModel.associate { (m, l) -> m to ArrayDeque(l) }
        val calls = mutableListOf<String>()
        val attempt: suspend (String) -> Attempt<String> = { m ->
            calls += m
            queues[m]?.removeFirstOrNull() ?: Attempt.Success("ok-$m")
        }
    }

    private val e503 = Attempt.Transient("http_503", "overloaded")

    /** Named like the platform's own exceptions: [NetworkFailure] goes by the name. */
    private class ConnectException : Exception("Connection refused")
    private class UnknownHostException : Exception("generativelanguage.googleapis.com")

    private suspend fun run(s: Script, chain: ModelChain = ModelChain()) = chain.run(models, s.attempt)

    /** Every answered request adds what it reported, the cached part too, to the run's log. */
    @Test
    fun answeredRequestsAddTheirTokensToTheRunsLog() = runTest {
        val s = Script("m1" to listOf(e503, Attempt.Success("a", promptTokens = 3_000, outputTokens = 40, thoughtTokens = 10, cachedTokens = 2_048)))
        val trace = io.github.alalkipgen.autoflow.core.recap.AiRunTiming(previousTokens = io.github.alalkipgen.autoflow.core.recap.AiTokens(1, 500, 0, 20, 0))
        val r = assertIs<AiResult.Ok<String>>(kotlinx.coroutines.withContext(trace) { run(s) })
        assertEquals(2_048, r.usage?.cachedTokens)
        assertEquals(io.github.alalkipgen.autoflow.core.recap.AiTokens(2, 3_500, 2_048, 60, 10), trace.tokens, "the failed try adds nothing")
        assertEquals(3_570, trace.tokens!!.total)
        assertIs<AiResult.Ok<String>>(run(Script())) // outside a run: nothing to log, nothing breaks
    }

    @Test
    fun transientErrorsBackOffExponentiallyOnTheSameModel() = runTest {
        val s = Script("m1" to listOf(e503, e503))
        val r = assertIs<AiResult.Ok<String>>(run(s))
        assertEquals("ok-m1", r.value)
        assertEquals(3, r.usage!!.attempts)
        assertEquals(1_000L + 2_000L, currentTime)
    }

    @Test
    fun fiveTransientFailuresMoveToTheNextCandidate() = runTest {
        // maxTries=3: three transient failures on m1 → move to m2
        val s = Script("m1" to List(3) { e503 })
        val r = assertIs<AiResult.Ok<String>>(run(s))
        assertEquals("m2", r.usage!!.model)
        assertEquals(listOf("m1", "m1", "m1", "m2"), s.calls)
        assertEquals(1_000L + 2_000, currentTime) // no wait after the last try
    }

    @Test
    fun short429IsWaitedForLong429SkipsToNextModel() = runTest {
        val short = Script("m1" to listOf(Attempt.Limited(30_000, "slow down")))
        assertEquals("ok-m1", assertIs<AiResult.Ok<String>>(run(short)).value)
        assertEquals(30_000, currentTime)

        val long = Script("m1" to listOf(Attempt.Limited(3_600_000, "daily quota")))
        assertEquals("ok-m2", assertIs<AiResult.Ok<String>>(run(long)).value)
        assertEquals(30_000, currentTime) // no extra wait
    }

    @Test
    fun allModelsLimitedReturnsRateLimitedWithTheSoonestRetry() = runTest {
        val s = Script(
            "m1" to listOf(Attempt.Limited(7_200_000, "m1 quota")),
            "m2" to listOf(Attempt.Limited(null, "m2 quota")),
        )
        assertEquals(AiResult.RateLimited(7_200_000, "m1 quota"), run(s))
    }

    @Test
    fun unavailableSkipsAtOnceAndFatalStopsTheChain() = runTest {
        val gone = Script("m1" to listOf(Attempt.Unavailable("http_404", "retired")))
        assertEquals("ok-m2", assertIs<AiResult.Ok<String>>(run(gone)).value)
        assertEquals(0, currentTime)

        val fatal = Script("m1" to listOf(Attempt.Fatal("invalid_api_key", "bad key")))
        assertEquals(AiResult.Failed("invalid_api_key", "bad key"), run(fatal))
        assertEquals(listOf("m1"), fatal.calls)
    }

    @Test
    fun attemptTimeoutEndsTheCallWithoutAskingTheNextCandidate() = runTest {
        val chain = ModelChain()
        val calls = mutableListOf<String>()
        val r = chain.run(models) { m -> calls += m; delay(300_000).let { Attempt.Success("late") } }
        assertEquals("timeout", assertIs<AiResult.Failed>(r).code)
        assertTrue(r.isBusy(), "a timeout pauses the job")
        assertEquals(180_000, currentTime)
        assertEquals(listOf("m1"), calls, "the timed-out request may be billed: no other model does the same work again")
        val http = Script("m1" to listOf(Attempt.Unavailable("timeout", "m1 timed out")))
        assertEquals(AiResult.Failed("timeout", "m1 timed out"), run(http))
        assertEquals(listOf("m1"), http.calls)
    }

    @Test
    fun aRequestThatNeverLeftAsksTheSameModelAgainThenEndsAsNetwork() = runTest {
        val down = Attempt.Fatal(NetworkFailure.NOT_CONNECTED, "Cannot reach the Gemini API: Connection refused")
        val back = Script("m1" to listOf(down, down))
        assertEquals("ok-m1", assertIs<AiResult.Ok<String>>(run(back)).value)
        assertEquals(listOf("m1", "m1", "m1"), back.calls)
        assertEquals(3_000, currentTime, "backoff 1 s, 2 s")

        val gone = Script("m1" to List(5) { down })
        val r = assertIs<AiResult.Failed>(run(gone))
        assertEquals(AiResult.Failed("network", down.msg), r)
        assertTrue(r.isBusy(), "no connection pauses the job")
        assertEquals(listOf("m1", "m1", "m1"), gone.calls, "never another model")
    }

    @Test
    fun aConnectionLostHalfWayIsNotAskedAgain() = runTest {
        val lost = Script("m1" to listOf(Attempt.Fatal("network", "Cannot reach the Gemini API: Connection reset")))
        val r = assertIs<AiResult.Failed>(run(lost))
        assertEquals("network", r.code)
        assertTrue(r.isBusy())
        assertEquals(listOf("m1"), lost.calls)
        assertEquals(0, currentTime)
    }

    @Test
    fun networkFailuresAreSortedByWhetherTheRequestLeft() {
        assertEquals(NetworkFailure.NOT_CONNECTED, NetworkFailure.attempt("the Gemini API", ConnectException()).code)
        assertEquals(NetworkFailure.NOT_CONNECTED, NetworkFailure.attempt("x", IllegalStateException("wrapped", UnknownHostException())).code)
        assertEquals("network", NetworkFailure.attempt("x", IllegalStateException("Connection reset")).code)
        assertEquals("Cannot reach Chatbox AI: Connection refused", NetworkFailure.attempt("Chatbox AI", ConnectException()).msg)
        assertTrue(AiResult.Failed("network", "x").isBusy())
    }

    @Test
    fun exhaustedChainReportsTheLastError() = runTest {
        val chain = ModelChain(RetryPolicy(maxTries = 2))
        val r = chain.run(models) { Attempt.Transient("http_500", "boom") }
        assertEquals(AiResult.Failed("http_500", "boom"), r)
        assertEquals("no_model", assertIs<AiResult.Failed>(chain.run(emptyList()) { Attempt.Success(1) }).code)
    }

    @Test
    fun cancellationDuringBackoffStopsWithoutFurtherAttempts() = runTest {
        val s = Script("m1" to List(5) { e503 })
        var result: AiResult<String>? = null
        val job = launch { result = ModelChain().run(models, s.attempt) }
        advanceTimeBy(500)
        runCurrent()
        job.cancel()
        advanceTimeBy(60_000)
        assertTrue(job.isCancelled)
        assertEquals(null, result)
        assertEquals(listOf("m1"), s.calls)
    }

    @Test
    fun everyAttemptIsCounted() = runTest {
        val usage = UsageCounter(InMemoryFileSystem(), "/home/.autoflow/usage.json", nowMs = { 0 })
        run(Script("m1" to listOf(e503, Attempt.Unavailable("http_404", "gone"))), ModelChain(usage = usage))
        assertEquals(mapOf("m1" to 2, "m2" to 1), usage.today())
    }

    /** A request that never left the device is not counted; one that timed out or was stopped half-way is (it may be billed). */
    @Test
    fun onlyRequestsThatLeftTheDeviceAreCounted() = runTest {
        val usage = UsageCounter(InMemoryFileSystem(), "/home/.autoflow/usage.json", nowMs = { 0 })
        val down = Attempt.Fatal(NetworkFailure.NOT_CONNECTED, "Cannot reach the Gemini API: Connection refused")
        run(Script("m1" to listOf(down, down)), ModelChain(usage = usage))
        assertEquals(mapOf("m1" to 1), usage.today(), "two tries never left, the third answered")
        ModelChain(usage = usage).run(models) { delay(300_000); Attempt.Success("late") }
        assertEquals(mapOf("m1" to 2), usage.today(), "a timed-out request counts")
        val job = launch { ModelChain(usage = usage).run(models) { delay(10_000); Attempt.Success("stopped") } }
        advanceTimeBy(1_000)
        job.cancel()
        job.join()
        assertEquals(mapOf("m1" to 3), usage.today(), "a request stopped half-way counts")
    }
    /** A retired text model costs one request per session; the next candidate answers at once. */
    @Test
    fun aRetiredModelGoesLastUntilItAnswersAgain() = runTest {
        val retired = RetiredModels()
        val chain = ModelChain(retired = retired)
        val gone = Attempt.Unavailable(RetiredModels.MODEL_UNAVAILABLE, "models/m1 is not found")
        val first = Script("m1" to listOf(gone))
        assertEquals("ok-m2", assertIs<AiResult.Ok<String>>(run(first, chain)).value)
        assertEquals(listOf("m1", "m2"), first.calls)
        assertEquals(setOf("m1"), retired.ids.value)

        val next = Script()
        assertEquals("ok-m2", assertIs<AiResult.Ok<String>>(run(next, chain)).value)
        assertEquals(listOf("m2"), next.calls, "the retired model is not asked first again")

        val allDown = Script("m2" to listOf(Attempt.Unavailable(RetiredModels.MODEL_UNAVAILABLE, "gone too")))
        assertEquals("ok-m1", assertIs<AiResult.Ok<String>>(run(allDown, chain)).value, "all retired = all still tried")
        assertEquals(listOf("m2", "m1"), allDown.calls)
        assertEquals(setOf("m2"), retired.ids.value, "m1 answered, so it is back")
    }

    @Test
    fun timeoutsAndMissingFreeQuotaDoNotRetireAModel() = runTest {
        val retired = RetiredModels()
        val s = Script("m1" to listOf(Attempt.Unavailable("timeout", "slow"), Attempt.Unavailable("no_free_quota", "no quota")))
        run(s, ModelChain(retired = retired))
        run(s, ModelChain(retired = retired))
        assertEquals(emptySet(), retired.ids.value)
        assertEquals(listOf("m1", "m1", "m2"), s.calls)
    }
}
