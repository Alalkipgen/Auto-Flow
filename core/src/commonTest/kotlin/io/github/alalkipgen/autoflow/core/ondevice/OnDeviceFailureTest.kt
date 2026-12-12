package io.github.alalkipgen.autoflow.core.ondevice

import kotlin.coroutines.cancellation.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame

/** A model that cannot load or run says so in one plain error; a cancel stays a cancel. */
class OnDeviceFailureTest {
    @Test fun aFailureBecomesThePlainTextAndACancelPassesThrough() {
        assertEquals(7, OnDeviceFailure.guard { 7 })
        val broken = IllegalArgumentException(" bad model file ")
        val e = assertFailsWith<IllegalStateException> { OnDeviceFailure.guard<Int> { throw broken } }
        assertEquals(OnDeviceFailure.PREFIX + "bad model file", e.message)
        assertSame(broken, e.cause)
        assertEquals(OnDeviceFailure.PREFIX + "IllegalStateException", OnDeviceFailure.text(IllegalStateException()))
        val cancel = CancellationException("stop")
        assertSame(cancel, assertFailsWith<CancellationException> { OnDeviceFailure.guard<Int> { throw cancel } })
    }
}
