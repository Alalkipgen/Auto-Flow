package io.github.alalkipgen.autoflow.platform

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.test.fail

class EngineGateTest {
    @Test
    fun closingDuringACallReturnsAtOnceAndFreesTheEngineWhenTheCallEnds() = runBlocking {
        withTimeout(10_000) {
            var released = 0
            val gate = EngineGate("closed") { released++ }
            val started = CompletableDeferred<Unit>()
            val finish = CompletableDeferred<Unit>()
            val running = async(Dispatchers.Default) { gate.run { started.complete(Unit); finish.await(); "read" } }
            val waiting = async(Dispatchers.Default) { started.await(); runCatching { gate.run { "second" } } }
            started.await()
            gate.close()
            assertEquals(0, released, "nothing is freed under a running call")
            finish.complete(Unit)
            assertEquals("read", running.await(), "the running call keeps its engine to the end")
            assertTrue(waiting.await().exceptionOrNull() is IllegalStateException, "a call waiting behind close fails")
            assertEquals(1, released, "freed once, after the call")
            assertFailsWith<IllegalStateException> { gate.run { fail("nothing runs after close") } }
            assertEquals(1, released)
        }
    }

    @Test
    fun closingAnIdleEngineFreesItAtOnce() = runBlocking {
        var released = 0
        val gate = EngineGate("closed") { released++ }
        assertEquals(2, gate.run { 2 })
        assertEquals(0, released)
        gate.close()
        assertEquals(1, released)
        gate.close()
        assertEquals(1, released)
    }
}
