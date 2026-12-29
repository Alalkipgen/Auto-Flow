package io.github.alalkipgen.autoflow.platform

import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The buffers of a separation call are freed when it returns and when it throws. */
class NativeBuffersTest {
    @Test
    fun everyBufferIsFreedOnTheWayOut() {
        val buffers = NativeBuffers()
        val made = buffers.use { listOf(it.of(16), it.of(1024)).onEach { m -> assertTrue(m.valid()) } }
        made.forEach { assertFalse(it.valid(), "freed") }

        var held: com.sun.jna.Memory? = null
        assertFailsWith<IllegalStateException> { NativeBuffers().use { held = it.of(8); error("the call failed") } }
        assertFalse(held!!.valid(), "freed after a throw too")
    }
}
