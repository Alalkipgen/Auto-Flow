package io.github.alalkipgen.autoflow.ai.retry

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.usage.UsageCounter
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext

/** Gemini keys over [ModelChain]: order, each key's own limits, the pause when every key is at its daily limit. */
@OptIn(ExperimentalCoroutinesApi::class)
class GeminiKeysTest {
    private val models = listOf("m1", "m2")
    private val day = Attempt.Limited(null, "daily quota", daily = true)
    private val minute = Attempt.Limited(30_000, "per-minute quota")
    private val badKey = Attempt.Fatal("invalid_api_key", "API key not valid")

    /** Plays scripted outcomes per "key/model"; records every request as "key/model". */
    private class Script(vararg plays: Pair<String, List<Attempt<String>>>) {
        private val queues = plays.associate { (k, l) -> k to ArrayDeque(l) }
        val calls = mutableListOf<String>()
        val attempt: suspend (String, String) -> Attempt<String> = { model, key ->
            calls += "$key/$model"
            queues["$key/$model"]?.removeFirstOrNull() ?: Attempt.Success("ok-$key-$model")
        }
    }

    private var now = 20 * 3_600_000L // 1970-01-01 12:00 Pacific
    private fun keys(vararg saved: String?) = GeminiKeys({ saved.toList() }, nowMs = { now })

    @Test
    fun theFirstKeyAnswersAndTheOthersAreNotAsked() = runTest {
        val s = Script()
        val r = assertIs<AiResult.Ok<String>>(ModelChain(keys = keys("k1", "k2")).run(models, "k1", s.attempt))
        assertEquals("ok-k1-m1", r.value)
        assertEquals(listOf("k1/m1"), s.calls)
    }

    @Test
    fun aDailyLimitMovesToTheNextKeyOnTheSameModelAndTheWorkStaysThere() = runTest {
        val ring = keys("k1", "k2", "k3")
        val chain = ModelChain(keys = ring)
        val s = Script("k1/m1" to listOf(day))
        assertEquals("ok-k2-m1", assertIs<AiResult.Ok<String>>(chain.run(models, "k1", s.attempt)).value)
        assertEquals(listOf("k1/m1", "k2/m1"), s.calls, "every key tries the first model before any key falls back")
        assertEquals(0L, currentTime, "a daily limit is not waited for")
        assertEquals(2, ring.current())
        s.calls.clear()
        chain.run(models, "k1", s.attempt)
        assertEquals(listOf("k2/m1"), s.calls, "the next call starts on the key the work moved to")
    }

    @Test
    fun aPerMinuteLimitWaitsOnTheSameKeyThenMovesOnAfterAFullMinute() = runTest {
        val ring = keys("k1", "k2")
        val short = Attempt.Limited(10_000, "per-minute quota")
        val s = Script("k1/m1" to List(7) { short })
        val r = assertIs<AiResult.Ok<String>>(ModelChain(keys = ring).run(models, "k1", s.attempt))
        assertEquals("ok-k2-m1", r.value)
        assertEquals(List(7) { "k1/m1" } + "k2/m1", s.calls)
        assertEquals(60_000L, currentTime, "six waits of the retry delay, a full minute in all, then the next key")
        assertEquals(2, ring.current())
    }

    /** The minute is the whole wait on one key: a 59 s delay after a 59 s wait is not waited for again (was 118 s). */
    @Test
    fun aKeyWaitsAtMostAMinuteInAll() = runTest {
        val long = Attempt.Limited(59_000, "per-minute quota")
        val s = Script("k1/m1" to listOf(long, long))
        assertEquals("ok-k1-m2", assertIs<AiResult.Ok<String>>(ModelChain(keys = keys("k1")).run(models, "k1", s.attempt)).value)
        assertEquals(listOf("k1/m1", "k1/m1", "k1/m2"), s.calls)
        assertEquals(59_000L, currentTime, "one wait, not two")
    }

    /**
     * A per-minute wait over 10 s goes to a later key that is still free for the model at once (a 429 is not billed);
     * the last free key, a pinned key or a short wait waits as before.
     */
    @Test
    fun aLongPerMinuteWaitGoesToTheNextFreeKeyAtOnce() = runTest {
        val long = Attempt.Limited(59_000, "per-minute quota")
        val ring = keys("k1", "k2")
        val s = Script("k1/m1" to listOf(long))
        assertEquals("ok-k2-m1", assertIs<AiResult.Ok<String>>(ModelChain(keys = ring).run(models, "k1", s.attempt)).value)
        assertEquals(listOf("k1/m1", "k2/m1"), s.calls)
        assertEquals(0L, currentTime, "nothing waited for while key 2 was free")
        assertEquals(2, ring.current(), "the work stays on key 2")

        val both = Script("k1/m1" to listOf(long), "k2/m1" to listOf(long))
        assertEquals("ok-k2-m1", assertIs<AiResult.Ok<String>>(ModelChain(keys = keys("k1", "k2")).run(models, "k1", both.attempt)).value)
        assertEquals(listOf("k1/m1", "k2/m1", "k2/m1"), both.calls, "the last free key waits")
        assertEquals(59_000L, currentTime)

        val spent = keys("k1", "k2").also { it.dailyLimit(KeySlot(2, "k2"), "m1", emptyList()) }
        val alone = Script("k1/m1" to listOf(long))
        assertEquals("ok-k1-m1", assertIs<AiResult.Ok<String>>(ModelChain(keys = spent).run(models, "k1", alone.attempt)).value)
        assertEquals(listOf("k1/m1", "k1/m1"), alone.calls, "key 2 is at its daily limit for m1: key 1 waits")

        val pinned = Script("k1/m1" to listOf(long))
        assertEquals("ok-k1-m1", assertIs<AiResult.Ok<String>>(withContext(PinnedKey(1)) {
            ModelChain(keys = keys("k1", "k2")).run(models, "k1", pinned.attempt) }).value)
        assertEquals(listOf("k1/m1", "k1/m1"), pinned.calls, "a pinned key has no other to hand the work to")
    }

    @Test
    fun aShortPerMinuteWaitAnswersOnTheSameKey() = runTest {
        val s = Script("k1/m1" to listOf(Attempt.Limited(5_000, "per-minute quota")))
        assertEquals("ok-k1-m1", assertIs<AiResult.Ok<String>>(ModelChain(keys = keys("k1", "k2")).run(models, "k1", s.attempt)).value)
        assertEquals(5_000L, currentTime)
    }

    /** The key test's chain: a per-minute 429 ends the call at once (the key was accepted); a daily one still moves on. */
    @Test
    fun aChainThatEndsAtALimitNeverWaits() = runTest {
        val chain = ModelChain(RetryPolicy(limitEndsCall = true), keys = keys("k1", "k2"))
        val s = Script("k1/m1" to listOf(Attempt.Limited(59_000, "per-minute quota")))
        assertEquals(AiResult.RateLimited(59_000, "per-minute quota"), withContext(PinnedKey(1)) { chain.run(models, "k1", s.attempt) })
        assertEquals(listOf("k1/m1"), s.calls, "no other model is asked: the key was accepted")
        assertEquals(0L, currentTime)

        val d = Script("k1/m1" to listOf(day))
        assertEquals("ok-k1-m2", assertIs<AiResult.Ok<String>>(withContext(PinnedKey(1)) {
            ModelChain(RetryPolicy(limitEndsCall = true), keys = keys("k1", "k2")).run(models, "k1", d.attempt) }).value)

        val plain = Script()
        var first = true
        val r = ModelChain(RetryPolicy(limitEndsCall = true)).run(models) { model ->
            plain.calls += model
            if (first) { first = false; Attempt.Limited(30_000, "per-minute quota") } else Attempt.Success("ok")
        }
        assertEquals(AiResult.RateLimited(30_000, "per-minute quota"), r)
        assertEquals(listOf("m1"), plain.calls)
    }

    @Test
    fun aMissingModelGoesToTheNextModelAtOnceAndNoFreeQuotaSkipsOnlyThatKey() = runTest {
        val ring = keys("k1", "k2")
        val chain = ModelChain(keys = ring)
        val gone = Script("k1/m1" to listOf(Attempt.Unavailable("model_unavailable", "not found")))
        assertEquals("ok-k1-m2", assertIs<AiResult.Ok<String>>(chain.run(models, "k1", gone.attempt)).value)
        assertEquals(listOf("k1/m1", "k1/m2"), gone.calls, "a 404 does not ask the other keys")

        val noFree = Script("k1/m1" to listOf(Attempt.Unavailable("no_free_quota", "limit: 0")))
        assertEquals("ok-k2-m1", assertIs<AiResult.Ok<String>>(chain.run(models, "k1", noFree.attempt)).value)
        noFree.calls.clear()
        chain.run(models, "k1", noFree.attempt)
        assertEquals(listOf("k2/m1"), noFree.calls, "limit: 0 skips m1 on key 1 without asking it again")
        assertTrue(ring.noFreeQuota(KeySlot(1, "k1"), "m1"))
        assertFalse(ring.noFreeQuota(KeySlot(2, "k2"), "m1"))
    }

    @Test
    fun aRefusedKeyIsMarkedSkippedAndForgottenWhenSavedAgain() = runTest {
        val ring = keys("bad", "k2")
        val chain = ModelChain(keys = ring)
        val s = Script("bad/m1" to listOf(badKey))
        assertEquals("ok-k2-m1", assertIs<AiResult.Ok<String>>(chain.run(models, "bad", s.attempt)).value)
        assertEquals(setOf(1), ring.refusedSlots())
        s.calls.clear()
        chain.run(models, "bad", s.attempt)
        assertEquals(listOf("k2/m1"), s.calls)
        ring.forget(1)
        assertEquals(emptySet(), ring.refusedSlots())
        // Only refused keys: the key's own error, not a pause.
        val alone = keys("bad")
        val r = assertIs<AiResult.Failed>(ModelChain(keys = alone).run(models, "bad", Script("bad/m1" to listOf(badKey)).attempt))
        assertEquals("invalid_api_key", r.code)
    }

    @Test
    fun everyKeyAtItsDailyLimitPausesUntilMidnightPacificAndTheNextDayStartsAgain() = runTest {
        val ring = keys("k1", "k2")
        val chain = ModelChain(keys = ring)
        val s = Script("k1/m1" to listOf(day), "k2/m1" to listOf(day), "k1/m2" to listOf(day), "k2/m2" to listOf(day))
        val r = assertIs<AiResult.RateLimited>(chain.run(models, "k1", s.attempt))
        assertTrue(r.message.startsWith(GeminiKeys.ALL_AT_LIMIT), r.message)
        assertEquals(12 * 3_600_000L, r.retryAfterMs, "noon Pacific: twelve hours to midnight")
        assertTrue("in 12 h 0 min" in r.message, r.message)
        assertTrue(ring.spent(KeySlot(1, "k1")) && ring.spent(KeySlot(2, "k2")))
        s.calls.clear()
        assertIs<AiResult.RateLimited>(chain.run(models, "k1", s.attempt))
        assertEquals(emptyList(), s.calls, "the same day nothing is sent again")
        now += 12 * 3_600_000L
        assertIs<AiResult.Ok<String>>(chain.run(models, "k1", s.attempt))
        assertFalse(ring.spent(KeySlot(1, "k1")))
    }

    @Test
    fun aPinnedCallUsesOnlyItsKey() = runTest {
        val ring = keys("k1", "k2")
        val s = Script("k1/m1" to listOf(day), "k1/m2" to listOf(day))
        val r = withContext(PinnedKey(1)) { ModelChain(keys = ring).run(models, "k1", s.attempt) }
        assertIs<AiResult.RateLimited>(r)
        assertEquals(listOf("k1/m1", "k1/m2"), s.calls, "Watch's video belongs to key 1: key 2 is never asked")
        assertTrue(ring.spent(KeySlot(1, "k1")))
        assertFalse(ring.spent(KeySlot(2, "k2")))
    }

    @Test
    fun requestsAreCountedPerKeyAndModel() = runTest {
        val usage = UsageCounter(InMemoryFileSystem(), "/u/usage.json", nowMs = { now })
        val s = Script("k1/m1" to listOf(day))
        ModelChain(usage = usage, keys = keys("k1", "k2")).run(models, "k1", s.attempt)
        assertEquals(mapOf(1 to 1, 2 to 1), usage.todayByKey())
        assertEquals(mapOf("m1" to 2), usage.today())
    }

    @Test
    fun withoutSavedKeysTheProvidersKeyIsUsedAndWithoutTheRingNothingChanges() = runTest {
        val s = Script()
        ModelChain(keys = keys()).run(models, "given", s.attempt)
        ModelChain().run(models, "plain", s.attempt)
        assertEquals(listOf("given/m1", "plain/m1"), s.calls)
    }

    /** A 403 that is not a key error: this key may not do the work, so the next key asks; a pinned key stops. */
    @Test
    fun aKeyDeniedThisWorkHandsItToTheNextKey() = runTest {
        val denied = Attempt.Fatal("permission_denied", "The caller does not have permission")
        val ring = keys("k1", "k2")
        val chain = ModelChain(keys = ring)
        val s = Script("k1/m1" to listOf(denied))
        assertEquals("ok-k2-m1", assertIs<AiResult.Ok<String>>(chain.run(models, "k1", s.attempt)).value)
        assertEquals(listOf("k1/m1", "k2/m1"), s.calls)
        val next = Script()
        chain.run(models, "k1", next.attempt)
        assertEquals(listOf("k2/m1"), next.calls, "the next call starts on the next key")

        val all = Script("k1/m1" to listOf(denied), "k2/m1" to listOf(denied))
        assertEquals(AiResult.Failed("permission_denied", denied.msg), ModelChain(keys = keys("k1", "k2")).run(models, "k1", all.attempt))
        assertEquals(listOf("k1/m1", "k2/m1"), all.calls, "a denied key is not asked again in the same call")

        val pinned = Script("k1/m1" to listOf(denied))
        val r = withContext(PinnedKey(1)) { ModelChain(keys = keys("k1", "k2")).run(models, "k1", pinned.attempt) }
        assertEquals(AiResult.Failed("permission_denied", denied.msg), r)
        assertEquals(listOf("k1/m1"), pinned.calls)
    }

    @Test
    fun aTimeoutOrALostConnectionEndsTheCallOnTheSameKey() = runTest {
        val slow = Script("k1/m1" to listOf(Attempt.Unavailable("timeout", "m1 timed out")))
        assertEquals(AiResult.Failed("timeout", "m1 timed out"), ModelChain(keys = keys("k1", "k2")).run(models, "k1", slow.attempt))
        assertEquals(listOf("k1/m1"), slow.calls, "no other key or model does the same work again")

        val down = Attempt.Fatal(NetworkFailure.NOT_CONNECTED, "Cannot reach the Gemini API: Connection refused")
        val offline = Script("k1/m1" to List(5) { down })
        val r = ModelChain(RetryPolicy(baseDelayMs = 1), keys = keys("k1", "k2")).run(models, "k1", offline.attempt)
        assertEquals(AiResult.Failed("network", down.msg), r)
        assertEquals(listOf("k1/m1", "k1/m1", "k1/m1"), offline.calls)
    }

    @Test
    fun keysNeverShowInText() {
        assertEquals("key 2", KeySlot(2, "AIzaSecret").toString())
        assertEquals("5 h 12 min", GeminiKeys.left(5 * 3_600_000L + 12 * 60_000L))
        assertEquals("1 min", GeminiKeys.left(5_000))
    }
}
