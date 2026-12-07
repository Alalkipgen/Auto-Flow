package io.github.alalkipgen.autoflow.core.io

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/** Writers share a project folder; a deletion holds it alone, and a waiting writer goes on once the deletion ends. */
class ProjectWritesTest {
    @Test fun writersShareADeletionIsAloneAndAWaitingWriterResumesAfterIt() = runTest {
        val path = "/p/writes-${kotlin.random.Random.nextLong()}"
        val first = assertNotNull(ProjectWrites.writer(path))
        val second = assertNotNull(ProjectWrites.writer(path), "two writers at once")
        assertNull(ProjectWrites.deletion(path), "no deletion while a writer works")
        first(); second()

        val deletion = assertNotNull(ProjectWrites.deletion(path))
        assertNull(ProjectWrites.writer(path), "no writer while the folder is being deleted")
        val waiting = async { ProjectWrites.awaitWriter(path) }
        runCurrent()
        assertFalse(waiting.isCompleted, "the writer waits for the deletion")
        deletion()
        runCurrent()
        assertTrue(waiting.isCompleted, "and goes on once it ends")
        assertNull(ProjectWrites.deletion(path), "the resumed writer holds the folder")
        waiting.await()()
        assertNotNull(ProjectWrites.deletion(path), "free again after the writer")()
    }
}
