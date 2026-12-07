package io.github.alalkipgen.autoflow.core.io

import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class InMemoryFileSystemThreadsTest {
    @Test
    fun listingWhileAnotherThreadWritesNeverThrows() {
        val fs = InMemoryFileSystem()
        fs.createDirectories("/jobs")
        val failure = AtomicReference<Throwable?>(null)
        val writer = thread {
            try {
                repeat(5_000) { fs.writeDurably("/jobs/$it.json", byteArrayOf(1)) }
            } catch (t: Throwable) {
                failure.compareAndSet(null, t)
            }
        }
        try {
            while (writer.isAlive) fs.list("/jobs")
        } catch (t: Throwable) {
            failure.compareAndSet(null, t)
        }
        writer.join()
        assertNull(failure.get())
        assertEquals(5_000, fs.list("/jobs").size)
    }
}
