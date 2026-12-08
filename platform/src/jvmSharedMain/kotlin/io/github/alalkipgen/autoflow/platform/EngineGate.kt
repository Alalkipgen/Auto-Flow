package io.github.alalkipgen.autoflow.platform

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * One call at a time on a native engine, and a [close] that never waits: a call that is running keeps the engine, and
 * whoever finds the gate free after [close] — [close] itself, or the running call as it ends — runs [release], never
 * during a call, and only once. A call after [close] fails at once without loading anything.
 */
internal class EngineGate(private val closedMessage: String, private val release: () -> Unit) {
    private val lock = Mutex()

    @Volatile private var closed = false

    /** Guarded by [lock]. */
    private var freed = false

    suspend fun <T> run(block: suspend () -> T): T = try {
        lock.withLock {
            check(!closed) { closedMessage }
            block()
        }
    } finally {
        if (closed) releaseIfFree()
    }

    /** Returns at once; the engine is freed now when no call runs, else when the running call ends. */
    fun close() {
        closed = true
        releaseIfFree()
    }

    private fun releaseIfFree() {
        if (!lock.tryLock()) return
        try {
            if (!freed) {
                freed = true
                release()
            }
        } finally {
            lock.unlock()
        }
    }
}
