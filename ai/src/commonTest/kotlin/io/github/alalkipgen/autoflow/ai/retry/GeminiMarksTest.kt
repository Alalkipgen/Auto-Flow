package io.github.alalkipgen.autoflow.ai.retry

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest

/** Saved Gemini marks: per-minute busy marks for the session, and the day's marks kept across restarts by a key print. */
@OptIn(ExperimentalCoroutinesApi::class)
class GeminiMarksTest {
    private val models = listOf("m1", "m2")
    private val path = "/home/u/.autoflow/gemini-marks.json"
    private val fs = InMemoryFileSystem()
    private var now = 20 * 3_600_000L // 1970-01-01 12:00 Pacific
    private val k1 = KeySlot(1, "k1")
    private val k2 = KeySlot(2, "k2")
    private val k3 = KeySlot(3, "k3")

    /** Records every request as "key/model"; plays the scripted outcomes, else answers. */
    private class Calls(vararg plays: Pair<String, Attempt<String>>) {
        private val queues = plays.groupBy({ it.first }, { it.second }).mapValues { ArrayDeque(it.value) }
        val made = mutableListOf<String>()
        val attempt: suspend (String, String) -> Attempt<String> = { model, key ->
            made += "$key/$model"
            queues["$key/$model"]?.removeFirstOrNull() ?: Attempt.Success("ok-$key-$model")
        }
    }

    private fun saved(vararg keys: String?) = GeminiKeys({ keys.toList() }, nowMs = { now }, store = GeminiMarksStore(fs, path))
    private fun TestScope.timed(vararg keys: String?) = GeminiKeys({ keys.toList() }, nowMs = { now + currentTime })
    private fun file() = fs.read(path).decodeToString()

    @Test
    fun aSecondCallSkipsACoolingKeyWithNoExtraRequest() = runTest {
        val ring = timed("k1")
        val chain = ModelChain(keys = ring)
        val first = Calls("k1/m1" to Attempt.Limited(90_000, "per-minute quota"))
        assertEquals("ok-k1-m2", assertIs<AiResult.Ok<String>>(chain.run(models, "k1", first.attempt)).value)
        assertEquals(listOf("k1/m1", "k1/m2"), first.made)
        val second = Calls()
        assertEquals("ok-k1-m2", assertIs<AiResult.Ok<String>>(chain.run(models, "k1", second.attempt)).value)
        assertEquals(listOf("k1/m2"), second.made, "m1 still cools on key 1: not asked again")
        assertEquals(0L, currentTime)
        delay(90_000)
        val later = Calls()
        chain.run(models, "k1", later.attempt)
        assertEquals(listOf("k1/m1"), later.made, "the retry delay is over")

        val two = timed("k1", "k2").also { it.busy(k1, "m1", 30_000) }
        val other = Calls()
        assertEquals("ok-k2-m1", assertIs<AiResult.Ok<String>>(ModelChain(keys = two).run(models, "k1", other.attempt)).value)
        assertEquals(listOf("k2/m1"), other.made, "a cooling key is passed over while another key may ask the model")
        assertEquals(90_000L, currentTime, "nothing waited for")
    }

    @Test
    fun whenEveryKeyIsCoolingTheCallWaitsForTheFirstOneFree() = runTest {
        val ring = timed("k1", "k2").also { it.busy(k1, "m1", 40_000); it.busy(k2, "m1", 20_000) }
        val calls = Calls()
        assertEquals("ok-k2-m1", assertIs<AiResult.Ok<String>>(ModelChain(keys = ring).run(models, "k1", calls.attempt)).value)
        assertEquals(listOf("k2/m1"), calls.made)
        assertEquals(20_000L, currentTime, "the earliest key, once its delay is over")

        val long = timed("k1").also { it.busy(k1, "m1", 120_000) }
        val next = Calls()
        assertEquals("ok-k1-m2", assertIs<AiResult.Ok<String>>(ModelChain(keys = long).run(models, "k1", next.attempt)).value)
        assertEquals(listOf("k1/m2"), next.made, "a wait over a minute goes to the next model, as the 429 itself would")
        assertEquals(20_000L, currentTime)

        val all = timed("k1").also { it.busy(k1, "m1", 120_000); it.busy(k1, "m2", 90_000) }
        val none = Calls()
        val r = assertIs<AiResult.RateLimited>(ModelChain(keys = all).run(models, "k1", none.attempt))
        assertEquals(90_000L, r.retryAfterMs)
        assertEquals(emptyList(), none.made)
    }

    @Test
    fun theDaysMarksSurviveARestartButBusyMarksDoNot() = runTest {
        saved("k1", "k2", "k3").apply {
            dailyLimit(k1, "m1", emptyList()); noFree(k1, "m2"); refuse(k2); spend(k3); busy(k3, "m1", 30_000)
        }
        val again = saved("k1", "k2", "k3")
        assertTrue(again.atDailyLimit(k1, "m1"))
        assertFalse(again.atDailyLimit(k1, "m2"))
        assertTrue(again.noFreeQuota(k1, "m2"))
        assertTrue(again.refused(k2))
        assertEquals(setOf(2), again.refusedSlots())
        assertTrue(again.spent(k3))
        assertEquals(0L, again.busyMs(k3, "m1"), "a per-minute wait is for this session only")
        assertEquals(1, again.current(), "the work starts on key 1 again")

        val calls = Calls()
        assertEquals("ok-k3-m1", assertIs<AiResult.Ok<String>>(ModelChain(keys = again).run(models, "k1", calls.attempt)).value)
        assertEquals(listOf("k3/m1"), calls.made, "no request is spent finding out again")
    }

    @Test
    fun dailyAndNoFreeMarksEndAtMidnightPacific() {
        saved("k1", "k2").apply { dailyLimit(k1, "m1", emptyList()); noFree(k1, "m2"); refuse(k2) }
        now += GeminiKeys.msToReset(now) - 1
        assertTrue(saved("k1", "k2").atDailyLimit(k1, "m1"))
        now += 1
        val next = saved("k1", "k2")
        assertFalse(next.atDailyLimit(k1, "m1"))
        assertFalse(next.noFreeQuota(k1, "m2"))
        assertTrue(next.refused(k2), "a refused key stays marked until it is saved again")
        next.forget(2)
        assertFalse("\"1/" in file(), "the old day's marks are not written again")
        assertFalse(saved("k1", "k2").refused(k2))
    }

    @Test
    fun aNewKeyInASlotStartsClean() {
        saved("k1", "k2").apply { dailyLimit(k1, "m1", emptyList()); refuse(k2); spend(k1) }
        val other = saved("new1", "new2")
        val n1 = KeySlot(1, "new1")
        assertFalse(other.atDailyLimit(n1, "m1"))
        assertFalse(other.spent(n1))
        assertFalse(other.refused(KeySlot(2, "new2")))
        other.noFree(n1, "m2")
        val back = saved("k1", "k2")
        assertFalse(back.atDailyLimit(k1, "m1"), "the slot's marks now belong to the new key")
        assertTrue(back.refused(k2), "slot 2 was not touched")
    }

    @Test
    fun aCorruptOrUnknownFileIsIgnored() {
        fs.createDirectories("/home/u/.autoflow")
        fs.writeDurably(path, "{not json".encodeToByteArray())
        assertNull(GeminiMarksStore(fs, path).load())
        val ring = saved("k1")
        assertFalse(ring.atDailyLimit(k1, "m1"))
        ring.dailyLimit(k1, "m1", emptyList())
        assertTrue(saved("k1").atDailyLimit(k1, "m1"), "the broken file was replaced")

        fs.writeDurably(path, file().replace("\"version\": 1", "\"version\": 2").encodeToByteArray())
        assertNull(GeminiMarksStore(fs, path).load(), "a file from another version is not trusted")
        assertFalse(saved("k1").atDailyLimit(k1, "m1"))

        val broken = GeminiKeys({ listOf("k1") }, nowMs = { now }, store = GeminiMarksStore(InMemoryFileSystem(failWhen = { _, _ -> true }), path))
        broken.dailyLimit(k1, "m1", emptyList())
        assertTrue(broken.atDailyLimit(k1, "m1"), "a failed write keeps the mark in memory")
    }

    @Test
    fun theSavedFileNeverHoldsTheKey() {
        val secret = "AIzaSyQ-rT9_mNpLx2KwZ7vYuHs3JdGo8EiBcVn"
        val k = KeySlot(1, secret)
        saved(secret).apply { dailyLimit(k, "m1", emptyList()); noFree(k, "m2"); spend(k); refuse(k) }
        val text = file()
        assertTrue(k.print in text)
        assertEquals(16, k.print.length)
        val parts = secret.windowed(8).filter { it in text }
        assertEquals(emptyList(), parts, "no 8-character part of the key is in the file")
    }
}
